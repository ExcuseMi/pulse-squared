package io.github.excusemi.pulsesquared.watch

import io.github.excusemi.pulsesquared.history.HistorySnapshot

/**
 * What the app keeps of no watch linked now: values and marks of old addresses and old ids (a watch paired again under
 * a new address, a restore from another phone), history files of old ids, the plugins' files of old watches, and
 * entries the watch list holds twice. Never a linked watch's data, an app-wide value, a secret, a place or a routine.
 * Finds only ([find]); the caller deletes, a history file after its rows the linked watch lacks joined its history.
 * Pure: the store, files and histories come from the caller.
 */
object StaleData {
    enum class Category(val label: String) {
        KEYS("old watch values"),
        MARKS("old watch marks"),
        ADDRESS_LIST("watch list entries"),
        HISTORY("old history files"),
        PREFS("old values in preference files"),
        PLUGIN_FILES("old plugin files"),
        LAST_WATCH("last watch naming an old address"),
    }

    /**
     * One thing to delete: a key, a list entry, a file. [file]: the preference file of a [Category.PREFS] key.
     * A history file: its [rows], the [merge] rows the linked watch's history lacks and [into] its file; [kept] says
     * why it stays (nothing is deleted then).
     */
    data class Item(
        val category: Category,
        val name: String,
        val file: String? = null,
        val rows: Int = 0,
        val merge: Int = 0,
        val into: String? = null,
        val kept: String? = null,
    )

    /**
     * [linked]: the addresses of the watches linked now (Android's associations). [databases]: the app's database
     * files; [history] reads one (null: unreadable). [prefs]: per preference file its keys (no secret files).
     * [pluginFiles]: the plugins' store and block files ("plugin_storage/<id>@<watch>.json").
     */
    class Input(
        val kv: KeyValueStore,
        val linked: Collection<String>,
        val databases: Collection<String> = emptyList(),
        val history: (String) -> HistorySnapshot? = { null },
        val prefs: Map<String, Set<String>> = emptyMap(),
        val pluginFiles: Collection<String> = emptyList(),
    )

    /** Everything stale; nothing when no watch is linked (then nothing tells old from current). */
    fun find(input: Input): List<Item> {
        val linkedNorm = input.linked.map(::norm).filter { it.length == 12 }.toSet()
        if (linkedNorm.isEmpty()) return emptyList()
        val kv = input.kv
        val identity = WatchIdentity(kv)
        val linked = input.linked.filter { norm(it).length == 12 }
        val ids = linked.map(identity::of).distinct()
        // The id an address would have on its own counts as current too: some values may still be kept under it.
        val current = (ids + linked.map(WatchKeys::of)).toSet()
        val keys = runCatching { kv.keys() }.getOrDefault(emptySet())
        val out = mutableListOf<Item>()

        // The watch list: another spelling of an entry, and entries of watches no longer linked.
        val raw = runCatching { kv.get(DeviceAddressList.KEY) }.getOrNull()
        DeviceAddressList.duplicates(raw).forEach { out += Item(Category.ADDRESS_LIST, it) }
        DeviceAddressList.parse(raw).filter { norm(it) !in linkedNorm }.forEach { out += Item(Category.ADDRESS_LIST, it) }

        for (k in keys.sorted()) {
            if (k == DeviceAddressList.KEY) continue
            val mark = MARK_PREFIXES.firstOrNull { k.startsWith(it) }
            if (mark != null) {
                if (k.removePrefix(mark) !in linkedNorm) out += Item(Category.MARKS, k)
                continue
            }
            if (staleKey(k, current, linkedNorm)) out += if (secret(kv, k)) Item(Category.KEYS, k, kept = "may hold a secret") else Item(Category.KEYS, k)
        }

        // The last watch names an old address: without a connection the screens would show that address's watch.
        runCatching { kv.get(LAST_ADDRESS) }.getOrNull()?.takeIf { it.isNotBlank() && norm(it) !in linkedNorm }
            ?.let { out += Item(Category.LAST_WATCH, LAST_ADDRESS, into = colon(linked.first())) }

        for ((file, prefKeys) in input.prefs.toSortedMap()) {
            prefKeys.sorted().filter { staleKey(it, current, linkedNorm) }.forEach { out += Item(Category.PREFS, it, file = file) }
        }

        out += history(input, kv, ids)

        val safe = (current + linked.flatMap { listOf(colon(it), norm(it)) }).map(::safe).map { it.lowercase() }.toSet()
        for (path in input.pluginFiles.sorted()) {
            val m = PLUGIN_FILE.matchEntire(path.substringAfterLast('/')) ?: continue
            if (m.groupValues[2].lowercase() !in safe) out += Item(Category.PLUGIN_FILES, path)
        }
        return out
    }

    /**
     * History files that are no linked watch's: each with its rows and the rows the linked watch's history lacks (to
     * join it before the file goes). With several watches linked, whose an old file was is unclear: one with rows
     * stays.
     */
    private fun history(input: Input, kv: KeyValueStore, ids: List<String>): List<Item> {
        val store = WatchStore(kv)
        val fileOf = { id: String -> store.get(id, HISTORY_KEY)?.value ?: "health_history-$id.db" }
        val currentFiles = ids.map(fileOf).toSet()
        val target = ids.singleOrNull()?.let(fileOf)
        val stale = input.databases.filter { HISTORY_FILE.matches(it) && it !in currentFiles }.sorted()
        if (stale.isEmpty()) return emptyList()
        val into = target?.let { t -> if (t in input.databases) input.history(t) else HistorySnapshot() }
        return stale.map { f ->
            val s = input.history(f) ?: return@map Item(Category.HISTORY, f, kept = "cannot be read")
            val rows = s.rowCount()
            when {
                rows == 0 -> Item(Category.HISTORY, f)
                target == null -> Item(Category.HISTORY, f, rows = rows, kept = "several watches linked: whose history it is is unclear")
                into == null -> Item(Category.HISTORY, f, rows = rows, kept = "the linked watch's history cannot be read")
                else -> Item(Category.HISTORY, f, rows = rows, merge = s.missingFrom(into).rowCount(), into = target)
            }
        }
    }

    /** A key of an old watch: its name ends in (or starts with) an id or address that is no linked watch's. */
    internal fun staleKey(k: String, current: Set<String>, linkedNorm: Set<String>): Boolean {
        val name = k.substringBefore('@')
        if (PROTECTED.any { name.startsWith(it) }) return false
        ID_END.find(k)?.let { m ->
            // A plugin's own key may name an id after a dot: only its per-watch values ("...@id") are the watch's.
            if ((k.startsWith("plugin.") || k.startsWith("ha.")) && m.groupValues[1] != "@") return false
            return m.groupValues[2] !in current
        }
        ID_START.find(k)?.let { return it.groupValues[1] !in current }
        (ADDRESS_END.find(k) ?: ADDRESS_START.find(k))?.let { m -> return norm(m.groupValues[2]) !in linkedNorm }
        return false
    }

    private fun secret(kv: KeyValueStore, k: String): Boolean =
        runCatching { kv.get(k) }.getOrNull()?.let { v -> runCatching { io.github.excusemi.pulsesquared.backup.ExportRules.verdict(k, v) == io.github.excusemi.pulsesquared.backup.ExportRules.Verdict.SECRET }.getOrDefault(true) } == true

    private fun norm(address: String) = address.filter { it.isLetterOrDigit() }.uppercase()

    private fun colon(address: String) = norm(address).chunked(2).joinToString(":")

    /** As the plugins' file names write a watch ([io.github.excusemi.pulsesquared.plugin.jsruntime.PluginStoreFiles]). */
    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9._-]"), "_")

    /** Marks per address: which watch it is, removed, restored. */
    private val MARK_PREFIXES = listOf(WatchIdentity.KEY, WatchIdentity.REMOVED, RestoredWatches.PREFIX)

    /** Routines and places stay whatever watch they name. */
    private val PROTECTED = listOf("while.", "when.", "routine", "place")

    private const val HISTORY_KEY = "history.db"
    const val LAST_ADDRESS = "LastDeviceAddress"
    private val HISTORY_FILE = Regex("health_history.*\\.db")
    private val ID_END = Regex("([@_./])(gshock-[0-9a-f]{12})$")
    private val ID_START = Regex("^(gshock-[0-9a-f]{12})/")
    private const val ADDRESS = "(?:[0-9A-Fa-f]{2}[:_]){5}[0-9A-Fa-f]{2}|[0-9A-F]{12}"
    private val ADDRESS_END = Regex("([@_./])($ADDRESS)$")
    private val ADDRESS_START = Regex("^()((?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2})/")
    private val PLUGIN_FILE = Regex("(.+)@(.+)\\.json")
}
