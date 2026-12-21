package io.github.excusemi.pulsesquared.plugin.jsruntime

/**
 * A change waiting for the person's OK, as the approvals page shows it: a readable [summary], the code [diff] and the
 * permissions the new version asks for that the old one did not ([newPermissions]).
 */
data class PluginChange(
    val id: String,
    val name: String,
    val isNew: Boolean,
    val fromVersion: String?,
    val toVersion: String,
    val source: PluginSource,
    val summary: List<String>,
    val newPermissions: List<String>,
    val diff: List<FileDiff>,
    /** The plugin's folder is gone from where it came from: the OK removes it (kept [UserPluginStore.KEEP_REMOVED_MS] to restore). */
    val remove: Boolean = false,
)

/** What [PluginLibrary.offer] did with a version. */
sealed interface Offer {
    /** The same as the current version: nothing to do. */
    data object Same : Offer
    /** Waits for the person's OK ([PluginLibrary.approve]). */
    data object Waiting : Offer
    /** The same version already waits. */
    data object StillWaiting : Offer
    /** The person declined these very files before. */
    data object Declined : Offer
    /** Waits, and may be taken without asking ([PluginLibrary.offer] autoInstall: an update from a repository that asks no new permission). */
    data object Ready : Offer
    data class Refused(val reasons: List<String>) : Offer
}

/**
 * The JS plugins' versions: a new or changed plugin (from a GitHub repository) is
 * [offer]ed, checked, and waits for the person's OK; nothing new runs before [approve]. The version before is kept for
 * [rollback]. The runtime starts and stops plugins after each call; this class only keeps the versions.
 */
class PluginLibrary(private val store: UserPluginStore, private val engine: JsEngine, private val clock: () -> Long) {
    /** The language of its summary lines ([RuntimeTexts]). */
    var words: Words = Words.ENGLISH


    /**
     * Offers [files] for plugin [id] from [source]. Refused when the check finds errors (manifest, code, strings) or when
     * a user copy takes an official plugin's id; with [autoInstall] (a repository) an update that asks no new
     * permission is [Offer.Ready]: the caller [approve]s it at once.
     */
    suspend fun offer(id: String, files: PluginFiles, source: PluginSource, autoInstall: Boolean = false): Offer {
        val report = PluginCheck.check(files, engine)
        if (!report.ok) return Offer.Refused(report.errors.map { it.toString() })
        val current = store.load(id)
        if (current != null && current.source.kind == PluginSource.Kind.CHANNEL && source.kind != PluginSource.Kind.CHANNEL) {
            return Offer.Refused(listOf(words.tr("refused_official_id", "id" to id, "source" to words.source(current.source))))
        }
        // The official repository follows the old official channel: not another channel.
        val sameOfficial = OfficialPlugins.isFrom(current?.source) && OfficialPlugins.isFrom(source)
        if (current != null && !sameOfficial && source.kind == PluginSource.Kind.CHANNEL && current.source.kind == PluginSource.Kind.CHANNEL && current.source.channelUrl != source.channelUrl) {
            return Offer.Refused(listOf(words.tr("refused_other_channel", "id" to id, "source" to words.source(current.source))))
        }
        if (current != null && current.files.files == files.files) {
            if (store.pending(id) != null) store.setPending(id, null)
            // Where it is now: a folder renamed in its repository keeps its plugin (the same channel, checked above).
            if (current.source != source && (source.kind != PluginSource.Kind.CHANNEL || current.source.kind == PluginSource.Kind.CHANNEL)) store.setSource(id, source)
            return Offer.Same
        }
        val hash = UserPluginStore.hash(files.files)
        if (store.declined(id) == hash) return Offer.Declined
        val already = store.pending(id)?.files == files.files
        if (!already) store.setPending(id, PendingVersion(files.files, source, clock()))
        // Also a version that already waits: it may have been offered by an app that counted more as new (one that
        // could not read the current version's permissions), and asks for nothing new now.
        // Only from the kind of source it came from, or the official repository for one of its own: another repository's
        // folder for a plugin of a legacy source (folder, import; example unless official) replaces another's code, so
        // it waits for the OK, its summary naming where it comes from.
        val sameSource = current != null && (current.source.kind == source.kind || sameOfficial)
        if (autoInstall && sameSource && change(id)?.newPermissions?.isEmpty() == true) return Offer.Ready
        return if (already) Offer.StillWaiting else Offer.Waiting
    }

    fun changes(): List<PluginChange> = store.pendingIds().mapNotNull(::change)

    fun change(id: String): PluginChange? {
        val pending = store.pending(id) ?: return null
        if (pending.remove) {
            val current = store.load(id) ?: return null
            val m = current.files.manifestText?.let(::parseManifest)
            val name = m?.name ?: id
            val summary = listOf(
                words.tr("summary_remove", "name" to name, "version" to m?.version.orEmpty()).trimEnd(),
                words.tr("summary_folder_gone", "folder" to pending.source.path.orEmpty().ifEmpty { words.tr("root") }),
                words.tr("summary_kept"),
            )
            return PluginChange(id, name, false, m?.version, m?.version.orEmpty(), pending.source, summary, emptyList(), emptyList(), remove = true)
        }
        val new = parse(pending.files) ?: return null
        val current = store.load(id)
        val old = current?.files?.manifestText?.let(::parseManifest)
        // A current version this app no longer reads (made for an older plugin interface): what the person approved for it.
        val before = old?.permissions?.toSet() ?: current?.approved?.takeIf { current.files.manifestText != null }
        val newPermissions = new.permissions.filter { before == null || it !in before }
        val names = (current?.files?.files?.keys.orEmpty() + pending.files.keys).sorted()
        val diffs = names.mapNotNull { TextDiff.diff(it, current?.files?.files?.get(it), pending.files[it]) }
        val summary = buildList {
            add(if (current == null) words.tr("summary_new", "name" to new.name, "version" to new.version) else words.tr("summary_update", "name" to new.name, "from" to (old?.version ?: "?"), "to" to new.version))
            val from = words.source(pending.source)
            add(pending.source.path?.let { words.tr("summary_from_path", "source" to from, "path" to it) } ?: words.tr("summary_from", "source" to from))
            diffs.forEach { d ->
                add(when {
                    current?.files?.files?.containsKey(d.file) != true -> words.tr("summary_added", "file" to d.file)
                    !pending.files.containsKey(d.file) -> words.tr("summary_removed", "file" to d.file)
                    else -> words.tr("summary_changed", "file" to d.file, "added" to d.added, "removed" to d.removed)
                })
            }
            if (old != null) (old.permissions - new.permissions.toSet()).forEach { add(words.tr("summary_no_longer", "permission" to it)) }
        }
        return PluginChange(id, new.name, current == null, old?.version, new.version, pending.source, summary, newPermissions, diffs)
    }

    /**
     * Takes the waiting version: the current one becomes the previous one ([rollback]). Approved: what was approved
     * and is still asked, plus every new permission (the person saw them listed). A new plugin starts off (nothing
     * new turns itself on, also not from a trusted repository); an update keeps its switch.
     */
    fun approve(id: String): StoredPlugin? {
        val pending = store.pending(id)?.takeIf { !it.remove } ?: return null
        val m = parse(pending.files) ?: return null
        val current = store.load(id)
        val old = current?.files?.manifestText?.let(::parseManifest)
        val asked = m.permissions.toSet()
        val approved = if (current == null) asked else (current.approved intersect asked) + (asked - old?.permissions.orEmpty().toSet())
        if (current != null) store.setPrevious(id, PreviousVersion(current.files.files, current.approved, current.on))
        val next = StoredPlugin(id, PluginFiles(pending.files), on = current?.on ?: false, approved = approved, source = pending.source)
        store.save(next)
        store.setPending(id, null)
        store.setDeclined(id, null)
        store.setUnwanted(id, false)
        return next
    }

    /** The person removes plugin [id] from its page: a removal waits ([offerRemoval]), the caller approves it at once. */
    fun offerRemovalByPerson(id: String): Boolean {
        if (store.load(id) == null) return false
        offerRemoval(id)
        if (!isRemoval(id)) return false
        store.setUnwanted(id, true)
        return true
    }

    /** The person removed [id] themselves: a source that still offers it waits for their OK, also a trusted one. */
    fun removedByPerson(id: String): Boolean = store.unwanted(id)

    /**
     * The plugins of channel [from] (installed, waiting, removed and kept to restore) now come from channel [to], named
     * [name]: a repository renamed on GitHub. Only those of [from]: a plugin of another source is not touched.
     */
    fun moveChannel(from: String, to: String, name: String): Int {
        fun PluginSource.moved() = if (kind == PluginSource.Kind.CHANNEL && channelUrl == from) copy(channelUrl = to, channel = name) else null
        var n = 0
        store.ids().forEach { id -> store.load(id)?.source?.moved()?.let { store.setSource(id, it); n++ } }
        store.pendingIds().forEach { id -> store.pending(id)?.let { p -> p.source.moved()?.let { store.setPending(id, p.copy(source = it)) } } }
        store.removedIds().forEach { id -> store.removed(id)?.let { r -> r.plugin.source.moved()?.let { store.setRemoved(r.copy(plugin = r.plugin.copy(source = it))) } } }
        return n
    }

    /**
     * The folder of plugin [id] is gone from its repository: an installed one waits for the person's OK to be removed ([remove]); one that
     * only waited to be installed is dropped. Null when nothing changed.
     */
    fun offerRemoval(id: String): PluginChange? {
        val current = store.load(id)
        if (current == null) { if (store.pending(id) != null) store.setPending(id, null); return null }
        if (store.pending(id)?.remove == true) return null
        store.setPending(id, PendingVersion(emptyMap(), current.source, clock(), remove = true))
        return change(id)
    }

    /** The installed plugins that came from channel [url]: id, name and the folder in it (a repository's plugin folder). */
    fun fromChannel(url: String): List<Triple<String, String, String?>> = store.ids().mapNotNull { id ->
        val p = store.load(id)?.takeIf { it.source.kind == PluginSource.Kind.CHANNEL && it.source.channelUrl == url } ?: return@mapNotNull null
        Triple(id, p.files.manifestText?.let(::parseManifest)?.name ?: id, p.source.path)
    }

    fun isRemoval(id: String): Boolean = store.pending(id)?.remove == true

    /** The person's OK for a waiting removal: the plugin goes to the removed list, kept there to restore. */
    fun remove(id: String): RemovedPlugin? {
        if (!isRemoval(id)) return null
        val name = store.load(id)?.files?.manifestText?.let(::parseManifest)?.name ?: id
        return store.remove(id, name, clock())
    }

    /** The removed plugins still kept; older ones are deleted. */
    fun removed(): List<RemovedPlugin> {
        val now = clock()
        return store.removedIds().mapNotNull { id ->
            val r = store.removed(id)
            if (r == null || now - r.at > UserPluginStore.KEEP_REMOVED_MS) { store.forgetRemoved(id, data = true); null } else r
        }
    }

    /** Back from the removed list (not when a plugin of that id is installed again meanwhile). */
    fun restore(id: String): StoredPlugin? {
        val r = removed().firstOrNull { it.id == id } ?: return null
        if (store.load(id) != null) return null
        store.save(r.plugin)
        store.setPrevious(id, r.previous)
        store.forgetRemoved(id)
        store.setUnwanted(id, false)
        return r.plugin
    }

    /** Declines the waiting version: it is not offered again until its files change. */
    fun decline(id: String) {
        val pending = store.pending(id) ?: return
        // A removal declined: the plugin stays.
        if (pending.remove) { store.setPending(id, null); return }
        store.setDeclined(id, UserPluginStore.hash(pending.files))
        store.setPending(id, null)
    }

    /**
     * Back to the previous version (its files, approvals and switch); the version left becomes the previous one, so a
     * second tap goes forward again. The version left is not offered again from where it came until it changes.
     */
    fun rollback(id: String): StoredPlugin? {
        val prev = store.previous(id) ?: return null
        val current = store.load(id) ?: return null
        store.setPrevious(id, PreviousVersion(current.files.files, current.approved, current.on))
        val back = current.copy(files = PluginFiles(prev.files), approved = prev.approved, on = prev.on)
        store.save(back)
        store.setDeclined(id, UserPluginStore.hash(current.files.files))
        return back
    }

    private fun parseManifest(text: String): Manifest? = (ManifestParser.parse(text) as? ManifestResult.Ok)?.manifest
    private fun parse(files: Map<String, String>): Manifest? = files[Manifest.FILE]?.let(::parseManifest)
}
