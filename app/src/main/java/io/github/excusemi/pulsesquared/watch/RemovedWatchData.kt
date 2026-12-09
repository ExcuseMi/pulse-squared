package io.github.excusemi.pulsesquared.watch

/**
 * The data the app still keeps of watches that are not paired now (Watches > Removed watches), and deleting it. Only
 * the person deletes it ([delete]); nothing goes by itself. Also finds watches removed before 0.1.333, which have data
 * but no removal mark. Android-free: the history files and the pictures are the caller's.
 */
class RemovedWatchData(private val kv: KeyValueStore, private val identity: WatchIdentity = WatchIdentity(kv)) {
    /** A removed watch with data: its [id], its last [name] ("" unknown), when it was removed and when it was last seen. */
    data class Entry(val id: String, val name: String, val address: String?, val removedAtMs: Long?, val lastSeenMs: Long?)

    /** What [delete] deleted, per kind, for the App log. */
    data class Deleted(
        val values: Int = 0,
        val pluginValues: Int = 0,
        val featureValues: Int = 0,
        val addressValues: Int = 0,
        val identity: Int = 0,
    ) {
        val total: Int get() = values + pluginValues + featureValues + addressValues + identity
    }

    private val store = WatchStore(kv)

    /**
     * The watches not paired now ([paired] addresses, also those [busy] on a link) that still have data in the store,
     * a history file among [databases] or an id in [extraIds] (a picture); newest first (removal, else last seen).
     */
    fun list(paired: Collection<String>, databases: Collection<String> = emptyList(), extraIds: Collection<String> = emptyList()): List<Entry> {
        val keys = keys()
        val excluded = excluded(paired)
        val marks = identity.removed(paired.toList()).associateBy { it.id }
        val ids = (keys.mapNotNull(::idOfKey) + databases.mapNotNull(::idOfFile) + extraIds.filter { ID.matches(it) }).toSet() - excluded
        return ids.map { id ->
            val mark = marks[id]
            Entry(id, nameOf(id, mark, keys), mark?.address ?: addresses(id, keys).firstOrNull(), mark?.atMs?.takeIf { it > 0 }, lastSeen(id))
        }.sortedByDescending { it.removedAtMs ?: it.lastSeenMs ?: 0L }
    }

    /** True when [id] belongs to a paired watch (its id, or the id an address of it gives): never listed or deleted. */
    fun isPaired(id: String, paired: Collection<String>): Boolean = id in excluded(paired)

    /** The history file names of [id]: the one its values name and the default one, of [databases] (the app's files). */
    fun historyFiles(id: String, databases: Collection<String>): List<String> {
        if (!ID.matches(id)) return emptyList()
        val named = store.get(id, HISTORY_FILE)?.value
        // A file another watch's values name is that watch's history.
        val others = keys().filter { it.startsWith("$HISTORY_FILE@") && !WatchKeys.belongsTo(it, id) }.mapNotNull { store.get(it.substringAfter('@'), HISTORY_FILE)?.value }.toSet()
        return listOfNotNull(named, "health_history-$id.db").distinct().filter { it in databases && it !in others }
    }

    /**
     * Deletes every value of watch [id] in the store: its values ("name@id": the app's, the plugins' per-watch values,
     * the values kept from its addresses), the features' values ("id/key", "lastTimeSync_id" and the like), the values
     * still kept under an address of it, and its id marks (address to id, removed). Plugin stores for all watches are
     * the plugins' own. Null, deleting nothing, when the watch is paired ([isPaired]).
     */
    fun delete(id: String, paired: Collection<String>): Deleted? {
        if (!ID.matches(id) || isPaired(id, paired)) return null
        val keys = keys()
        val pairedNorm = paired.map(::norm).toSet()
        val addresses = addresses(id, keys).filter { norm(it) !in pairedNorm }
        val gone = LinkedHashMap<String, String?>()
        var values = 0; var plugin = 0; var feature = 0; var address = 0; var marks = 0
        for (k in keys) {
            when {
                WatchKeys.belongsTo(k, id) -> if (k.startsWith("plugin.")) plugin++ else values++
                k.startsWith("$id/") -> feature++
                pluginGlobal(k) -> continue
                k.startsWith(WatchIdentity.KEY) || k.startsWith(WatchIdentity.REMOVED) -> {
                    val n = k.substringAfter(if (k.startsWith(WatchIdentity.KEY)) WatchIdentity.KEY else WatchIdentity.REMOVED)
                    if (n in pairedNorm || n !in addresses.map(::norm)) continue
                    marks++
                }
                endsWithToken(k, id) -> feature++
                addresses.any { a -> endsWithAddress(k, a) } -> address++
                else -> continue
            }
            gone[k] = null
        }
        if (gone.isNotEmpty()) kv.putAll(gone)
        return Deleted(values, plugin, feature, address, marks)
    }

    private fun keys(): Set<String> = runCatching { kv.keys() }.getOrDefault(emptySet())

    /** The ids of the paired watches: what each address is now, and the id it would have on its own. */
    private fun excluded(paired: Collection<String>): Set<String> =
        paired.filter { it.isNotBlank() }.flatMap { listOf(identity.of(it), WatchKeys.of(it)) }.toSet()

    /** The id a store key is about: "name@id", "id/key", "lastTimeSync_id"; null for none (a plugin's own key). */
    private fun idOfKey(k: String): String? {
        ID_AT_END.find(k)?.let { m -> if (pluginGlobal(k) && k[m.range.first] != '@') return null; return m.value.drop(1) }
        return ID_AT_START.find(k)?.groupValues?.get(1)
    }

    private fun idOfFile(name: String): String? = FILE.matchEntire(name)?.groupValues?.get(1)

    /** The addresses of [id] the app knows: decided ones ([WatchIdentity]), and the one its id was made from. */
    private fun addresses(id: String, keys: Set<String>): List<String> {
        val decided = keys.filter { it.startsWith(WatchIdentity.KEY) && runCatching { kv.get(it) }.getOrNull() == id }
            .map { it.removePrefix(WatchIdentity.KEY).chunked(2).joinToString(":") }
        return (decided + listOfNotNull(WatchKeys.addressOf(id))).distinctBy(::norm)
    }

    private fun nameOf(id: String, mark: WatchIdentity.Removed?, keys: Set<String>): String {
        mark?.name?.takeIf { it.isNotBlank() }?.let { return it }
        for (kind in listOf(AddressValues.Kind.ALIAS, AddressValues.Kind.DEVICE_NAME)) {
            store.get(id, "address." + kind.prefix)?.value?.takeIf { it.isNotBlank() }?.let { return it }
            for (a in addresses(id, keys)) (kv.get(kind.prefix + a.uppercase()) ?: kv.get(kind.prefix + a))?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return store.get(id, WatchModelStore.KEY)?.value?.takeIf { it.isNotBlank() && it != WatchModels.NOT_LISTED }.orEmpty()
    }

    /** Its last connection or sync visit; null when the app never stored one. */
    private fun lastSeen(id: String): Long? = listOfNotNull(
        store.get(id, AppStores.KEY_LAST_SYNC)?.value?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() },
        store.get(id, VISIT)?.value?.toLongOrNull(),
    ).maxOrNull()

    private fun pluginGlobal(k: String) = k.startsWith("plugin.") || k.startsWith("ha.")

    private fun endsWithToken(k: String, id: String) = k.length > id.length && k.endsWith(id) && k[k.length - id.length - 1] in SEPARATORS

    private fun endsWithAddress(k: String, address: String): Boolean =
        listOf(address.uppercase(), address).distinct().any { a -> k.length > a.length && k.endsWith(a) && k[k.length - a.length - 1] in SEPARATORS }

    private fun norm(address: String) = address.filter { it.isLetterOrDigit() }.uppercase()

    companion object {
        /** The form of every watch id ([WatchKeys.of]). */
        val ID = Regex("gshock-[0-9a-f]{12}")
        private val ID_AT_END = Regex("[@_./]gshock-[0-9a-f]{12}$")
        private val ID_AT_START = Regex("^(gshock-[0-9a-f]{12})/")
        private val FILE = Regex("health_history-(gshock-[0-9a-f]{12})\\.db")
        private val SEPARATORS = setOf('@', '_', '.', '/')
        /** [io.github.excusemi.pulsesquared.history.HistoryDb]'s file name, kept per watch. */
        const val HISTORY_FILE = "history.db"
        /** A sync watch's last visit ([io.github.excusemi.pulsesquared.sync.SyncVisitRunner.KEY_LAST_SYNC]). */
        private const val VISIT = "sync_last_visit_ms"
    }
}
