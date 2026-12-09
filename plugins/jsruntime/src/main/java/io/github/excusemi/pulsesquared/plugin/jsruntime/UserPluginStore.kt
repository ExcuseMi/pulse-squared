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

/** The JS plugins in the runtime's own storage. Every call may block on a disk write: never from the main thread. */
class UserPluginStore(private val storage: PluginStorage, private val files: PluginStoreFiles? = null) {
    private val mapType = object : TypeToken<Map<String, String>>() {}.type

    fun ids(): List<String> = storage.get(IDS)?.split(',')?.filter { it.isNotBlank() }.orEmpty()

    fun load(id: String): StoredPlugin? {
        val files: Map<String, String> = storage.get("$id.files")?.let { runCatching { gson.fromJson<Map<String, String>>(it, mapType) }.getOrNull() } ?: return null
        val source = storage.get("$id.source")?.let { runCatching { gson.fromJson(it, PluginSource::class.java) }.getOrNull() } ?: PluginSource.EXAMPLE
        return StoredPlugin(id, PluginFiles(files), storage.get("$id.on") == "yes", storage.get("$id.approved")?.split(' ')?.filter { it.isNotBlank() }?.toSet().orEmpty(), source)
    }

    fun save(p: StoredPlugin) {
        storage.putAll(
            mapOf(
                "${p.id}.files" to gson.toJson(p.files.files),
                "${p.id}.on" to if (p.on) "yes" else null,
                "${p.id}.approved" to p.approved.sorted().joinToString(" ").ifEmpty { null },
                "${p.id}.source" to gson.toJson(p.source),
                IDS to (ids() + p.id).distinct().joinToString(","),
            ),
        )
    }

    fun all(): List<StoredPlugin> = ids().mapNotNull(::load)

    fun setSource(id: String, source: PluginSource) = storage.put("$id.source", gson.toJson(source))

    fun pending(id: String): PendingVersion? = storage.get("$id.pending")?.let { runCatching { gson.fromJson(it, PendingVersion::class.java) }.getOrNull() }
    fun setPending(id: String, v: PendingVersion?) {
        val ids = pendingIds().filter { it != id } + listOfNotNull(id.takeIf { v != null })
        storage.putAll(mapOf("$id.pending" to v?.let { gson.toJson(it) }, PENDING to ids.joinToString(",").ifEmpty { null }))
    }
    fun pendingIds(): List<String> = storage.get(PENDING)?.split(',')?.filter { it.isNotBlank() }.orEmpty()

    fun previous(id: String): PreviousVersion? = storage.get("$id.prev")?.let { runCatching { gson.fromJson(it, PreviousVersion::class.java) }.getOrNull() }
    fun setPrevious(id: String, v: PreviousVersion?) { if (v == null) storage.delete("$id.prev") else storage.put("$id.prev", gson.toJson(v)) }

    /** Takes plugin [id] out (its files, switch, approvals, versions) into the removed list, kept there to restore. */
    fun remove(id: String, name: String, at: Long): RemovedPlugin? {
        val p = load(id) ?: return null
        val r = RemovedPlugin(id, name, p, previous(id), at)
        storage.putAll(
            listOf("files", "on", "approved", "source", "prev", "declined", "pending").associate { "$id.$it" to null } +
                mapOf(
                    IDS to ids().filter { it != id }.joinToString(",").ifEmpty { null },
                    PENDING to pendingIds().filter { it != id }.joinToString(",").ifEmpty { null },
                    "$id.removed" to gson.toJson(r),
                    REMOVED to (removedIds() + id).distinct().joinToString(","),
                ),
        )
        return r
    }

    fun removedIds(): List<String> = storage.get(REMOVED)?.split(',')?.filter { it.isNotBlank() }.orEmpty()
    fun removed(id: String): RemovedPlugin? = storage.get("$id.removed")?.let { runCatching { gson.fromJson(it, RemovedPlugin::class.java) }.getOrNull() }
    fun setRemoved(r: RemovedPlugin) = storage.put("${r.id}.removed", gson.toJson(r))

    /** The person removed plugin [id] themselves: it comes back only with their OK (until they approve or restore it). */
    fun unwanted(id: String): Boolean = storage.get("$id.unwanted") == "yes"
    fun setUnwanted(id: String, on: Boolean) { if (on) storage.put("$id.unwanted", "yes") else storage.delete("$id.unwanted") }
    /** Drops [id] from the removed list; with [data] also what it kept (its store, its timers' last runs) unless installed again. */
    fun forgetRemoved(id: String, data: Boolean = false) {
        val kept = if (data && load(id) == null) listOf(JsStorage.SUFFIX, "timers", JsUi.SUFFIX).associate { "$id.$it" to null } else emptyMap()
        if (kept.isNotEmpty()) runCatching { files?.deleteAll(id) }
        storage.putAll(kept + mapOf("$id.removed" to null, REMOVED to removedIds().filter { it != id }.joinToString(",").ifEmpty { null }))
    }

    /** The hash of files the person declined (or rolled back from): not offered again until they change. */
    fun declined(id: String): String? = storage.get("$id.declined")
    fun setDeclined(id: String, hash: String?) { if (hash == null) storage.delete("$id.declined") else storage.put("$id.declined", hash) }

    companion object {
        const val IDS = "ids"
        const val PENDING = "pending"
        const val REMOVED = "removed"

        /** How long a removed plugin is kept to restore. */
        const val KEEP_REMOVED_MS = 7 * 24 * 3_600_000L

        /** No HTML escaping: `<`, `=` and `&` stay one character, so [encodedSize] stays close to the files' own size. */
        private val gson: Gson = GsonBuilder().disableHtmlEscaping().create()

        /** The bytes [files] take in one storage value (bounded at 64 KiB by the host, [PluginTree.MAX_PLUGIN_BYTES] by us). */
        fun encodedSize(files: Map<String, String>): Int = gson.toJson(files).toByteArray().size

        /** A hash of [files] (names and texts), to tell versions apart. */
        fun hash(files: Map<String, String>): String {
            val md = MessageDigest.getInstance("SHA-256")
            files.toSortedMap().forEach { (k, v) -> md.update(k.toByteArray()); md.update(0); md.update(v.toByteArray()); md.update(0) }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
