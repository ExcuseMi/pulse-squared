package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import java.security.MessageDigest

/**
 * Where a JS plugin came from: [Kind.CHANNEL] a GitHub repository ([channel] its name, [channelUrl] `github:owner/name`,
 * [path] its folder there). [Kind.FOLDER], [Kind.IMPORT] and a channel of another [channelUrl] are sources of older
 * versions: their plugins keep running without updates.
 */
data class PluginSource(val kind: Kind, val channel: String? = null, val channelUrl: String? = null, val path: String? = null) {
    enum class Kind { EXAMPLE, FOLDER, IMPORT, CHANNEL }

    /** What its row and the change summary say: "Official", "From <channel>", "User", "Example". */
    val label: String get() = when (kind) {
        Kind.EXAMPLE -> "Example"
        Kind.FOLDER, Kind.IMPORT -> "User"
        Kind.CHANNEL -> if (channelUrl == Channels.OFFICIAL_ID) "Official" else "From ${channel ?: channelUrl}"
    }

    /** From the old official channel (moved to the official repository at start): listed under Official. */
    val official: Boolean get() = kind == Kind.CHANNEL && channelUrl == Channels.OFFICIAL_ID

    companion object {
        val EXAMPLE = PluginSource(Kind.EXAMPLE)
        val IMPORT = PluginSource(Kind.IMPORT)
        fun folder(path: String) = PluginSource(Kind.FOLDER, path = path)
    }
}

/** A JS plugin as stored: its files, whether it is on, the permissions the person approved and where it came from. */
data class StoredPlugin(val id: String, val files: PluginFiles, val on: Boolean, val approved: Set<String>, val source: PluginSource = PluginSource.EXAMPLE)

/** A new version waiting for the person's OK ([files] as found, from [source]); [remove]: its folder is gone, the removal waits. */
data class PendingVersion(val files: Map<String, String>, val source: PluginSource, val at: Long, val remove: Boolean = false)

/** A removed plugin, kept until [at] + [UserPluginStore.KEEP_REMOVED_MS] so it can be restored. */
data class RemovedPlugin(val id: String, val name: String, val plugin: StoredPlugin, val previous: PreviousVersion?, val at: Long)

/** The version before the current one, for a one-tap rollback. */
data class PreviousVersion(val files: Map<String, String>, val approved: Set<String>, val on: Boolean)

/** A plugin's switch and approvals as a restored backup had them: taken only for the official repository's code. */
data class RestoredState(val on: Boolean, val approved: Set<String>)

/**
 * The JS plugins in the runtime's own storage. Every call may block on a disk write: never from the main thread. A
 * value over [PART_CHARS] (a plugin's files, a version waiting or kept, a removed plugin) is kept in parts: one value
 * of the host's storage holds at most 64K characters.
 */
class UserPluginStore(
    private val storage: PluginStorage,
    private val files: PluginStoreFiles? = null,
    /** The stores of the paired watches: a removed plugin's per-watch keys (its timers' last runs) go with it. */
    private val watchStorages: () -> List<PluginStorage> = { emptyList() },
) {
    private val mapType = object : TypeToken<Map<String, String>>() {}.type

    /** The value of [key], also when it was kept in parts. */
    private fun getBig(key: String): String? {
        val n = storage.get("$key.$PARTS")?.toIntOrNull() ?: return storage.get(key)
        val parts = (0 until n).map { storage.get("$key.$PART$it") ?: return null }
        return parts.joinToString("")
    }

    /** The writes that keep [value] under [key]: one value when it fits, else in parts; null deletes it and its parts. */
    private fun big(key: String, value: String?): Map<String, String?> {
        val before = storage.get("$key.$PARTS")?.toIntOrNull() ?: 0
        val out = linkedMapOf<String, String?>()
        (0 until before).forEach { out["$key.$PART$it"] = null }
        if (value == null || value.length <= PART_CHARS) {
            out[key] = value
            out["$key.$PARTS"] = null
        } else {
            val chunks = value.chunked(PART_CHARS)
            chunks.forEachIndexed { i, c -> out["$key.$PART$i"] = c }
            out[key] = null
            out["$key.$PARTS"] = chunks.size.toString()
        }
        return out
    }

    fun ids(): List<String> = storage.get(IDS)?.split(',')?.filter { it.isNotBlank() }.orEmpty()

    fun load(id: String): StoredPlugin? {
        val files: Map<String, String> = getBig("$id.files")?.let { runCatching { gson.fromJson<Map<String, String>>(it, mapType) }.getOrNull() } ?: return null
        val source = storage.get("$id.source")?.let { runCatching { gson.fromJson(it, PluginSource::class.java) }.getOrNull() } ?: PluginSource.EXAMPLE
        return StoredPlugin(id, PluginFiles(files), storage.get("$id.on") == "yes", storage.get("$id.approved")?.split(' ')?.filter { it.isNotBlank() }?.toSet().orEmpty(), source)
    }

    fun save(p: StoredPlugin) {
        storage.putAll(
            big("${p.id}.files", gson.toJson(p.files.files)) + mapOf(
                "${p.id}.on" to if (p.on) "yes" else null,
                "${p.id}.approved" to p.approved.sorted().joinToString(" ").ifEmpty { null },
                "${p.id}.source" to gson.toJson(p.source),
                IDS to (ids() + p.id).distinct().joinToString(","),
            ),
        )
    }

    fun all(): List<StoredPlugin> = ids().mapNotNull(::load)

    /** The state a restored backup had for [id] ([RESTORED_ON], [RESTORED_APPROVED]); null when there is none. */
    fun restored(id: String): RestoredState? {
        val on = storage.get("$id.$RESTORED_ON")
        val approved = storage.get("$id.$RESTORED_APPROVED")
        if (on == null && approved == null) return null
        return RestoredState(on == "yes", approved?.split(' ')?.filter { it.isNotBlank() }?.toSet().orEmpty())
    }

    fun clearRestored(id: String) = storage.putAll(mapOf("$id.$RESTORED_ON" to null, "$id.$RESTORED_APPROVED" to null))

    fun setSource(id: String, source: PluginSource) = storage.put("$id.source", gson.toJson(source))

    fun pending(id: String): PendingVersion? = getBig("$id.pending")?.let { runCatching { gson.fromJson(it, PendingVersion::class.java) }.getOrNull() }
    /** One at a time: the list of waiting ids is read and written as one (a sync's offer and the person's OK). */
    @Synchronized
    fun setPending(id: String, v: PendingVersion?) {
        val ids = pendingIds().filter { it != id } + listOfNotNull(id.takeIf { v != null })
        storage.putAll(big("$id.pending", v?.let { gson.toJson(it) }) + mapOf(PENDING to ids.joinToString(",").ifEmpty { null }))
    }
    fun pendingIds(): List<String> = storage.get(PENDING)?.split(',')?.filter { it.isNotBlank() }.orEmpty()

    fun previous(id: String): PreviousVersion? = getBig("$id.prev")?.let { runCatching { gson.fromJson(it, PreviousVersion::class.java) }.getOrNull() }
    fun setPrevious(id: String, v: PreviousVersion?) = storage.putAll(big("$id.prev", v?.let { gson.toJson(it) }))

    /**
     * Takes plugin [id] out (its files, switch, approvals, versions) into the removed list, kept there to restore.
     * Null when it is not installed, or when the storage did not take the change (the plugin stays as it was).
     */
    fun remove(id: String, name: String, at: Long): RemovedPlugin? {
        val p = load(id) ?: return null
        val r = RemovedPlugin(id, name, p, previous(id), at)
        storage.putAll(
            big("$id.files", null) + big("$id.prev", null) + big("$id.pending", null) +
                listOf("on", "approved", "source", "declined", RESTORED_ON, RESTORED_APPROVED).associate { "$id.$it" to null } +
                big("$id.removed", gson.toJson(r)) +
                mapOf(
                    IDS to ids().filter { it != id }.joinToString(",").ifEmpty { null },
                    PENDING to pendingIds().filter { it != id }.joinToString(",").ifEmpty { null },
                    REMOVED to (removedIds() + id).distinct().joinToString(","),
                ),
        )
        return r.takeIf { load(id) == null }
    }

    fun removedIds(): List<String> = storage.get(REMOVED)?.split(',')?.filter { it.isNotBlank() }.orEmpty()
    fun removed(id: String): RemovedPlugin? = getBig("$id.removed")?.let { runCatching { gson.fromJson(it, RemovedPlugin::class.java) }.getOrNull() }
    fun setRemoved(r: RemovedPlugin) = storage.putAll(big("${r.id}.removed", gson.toJson(r)))

    /** The person removed plugin [id] themselves: it comes back only with their OK (until they approve or restore it). */
    fun unwanted(id: String): Boolean = storage.get("$id.$UNWANTED") == "yes"
    fun setUnwanted(id: String, on: Boolean) { if (on) storage.put("$id.$UNWANTED", "yes") else storage.delete("$id.$UNWANTED") }

    /**
     * Drops [id] from the removed list; with [data] also what it kept, unless installed again: its stores and blocks,
     * its timers' last runs (also per watch), its settings and secrets, its calendar marks. Only whether the person
     * removed it stays ([unwanted]): a source brings it back only with their OK.
     */
    fun forgetRemoved(id: String, data: Boolean = false) {
        val gone = data && load(id) == null
        val keys = KEPT.map { "$id.$it" }
        val kept = if (gone) keys.associateWith { null } else emptyMap()
        if (gone) {
            runCatching { files?.deleteAll(id) }
            runCatching { watchStorages().forEach { w -> keys.filter { w.get(it) != null }.takeIf { it.isNotEmpty() }?.let { k -> w.putAll(k.associateWith { null }) } } }
        }
        storage.putAll(kept + big("$id.$REMOVED", null) + mapOf(REMOVED to removedIds().filter { it != id }.joinToString(",").ifEmpty { null }))
    }

    /** The hash of files the person declined (or rolled back from): not offered again until they change. */
    fun declined(id: String): String? = storage.get("$id.declined")
    fun setDeclined(id: String, hash: String?) { if (hash == null) storage.delete("$id.declined") else storage.put("$id.declined", hash) }

    companion object {
        const val IDS = "ids"
        const val PENDING = "pending"
        const val REMOVED = "removed"
        private const val UNWANTED = "unwanted"
        /** A restored backup's switch and approvals of a plugin, as `<id>.restored_on` and `<id>.restored_approved` (the import writes them). */
        const val RESTORED_ON = "restored_on"
        const val RESTORED_APPROVED = "restored_approved"

        /** One part of a value kept in parts: under the host's 64K characters a value, with room to spare. */
        const val PART_CHARS = 60_000
        private const val PARTS = "parts"
        private const val PART = "part"

        /** What a plugin keeps besides its versions, as `<id>.<key>`: its stores, blocks, timers, settings, secrets, calendar marks. */
        private val KEPT = listOf(
            JsStorage.SUFFIX, "${JsStorage.SHARED}.${JsStorage.SUFFIX}", "timers", JsUi.SUFFIX,
            "settings", "secret", "watch_settings", "watch_secret", "calendar.sent", "calendar.held",
        )

        /** How long a removed plugin is kept to restore. */
        const val KEEP_REMOVED_MS = 7 * 24 * 3_600_000L

        /** No HTML escaping: `<`, `=` and `&` stay one character, so [encodedSize] stays close to the files' own size. */
        private val gson: Gson = GsonBuilder().disableHtmlEscaping().create()

        /** The bytes [files] take as stored (in parts over [PART_CHARS]); [PluginTree.MAX_PLUGIN_BYTES] bounds them. */
        fun encodedSize(files: Map<String, String>): Int = gson.toJson(files).toByteArray().size

        /** A hash of [files] (names and texts), to tell versions apart. */
        fun hash(files: Map<String, String>): String {
            val md = MessageDigest.getInstance("SHA-256")
            files.toSortedMap().forEach { (k, v) -> md.update(k.toByteArray()); md.update(0); md.update(v.toByteArray()); md.update(0) }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
