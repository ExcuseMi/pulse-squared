package io.github.excusemi.pulsesquared.watch

/**
 * The data the app still keeps of watches that are not paired now (Watches > Removed watches), and deleting it. Only
 * the person deletes it ([delete]); nothing goes by itself. Also finds watches removed before 0.1.333, which have data
 * but no removal mark. Android-free: the history files and the pictures are the caller's.
 */
class RemovedWatchData(private val kv: KeyValueStore, private val identity: WatchIdentity = WatchIdentity(kv)) {
    /**
     * A removed watch with data: its [id], its last [name] ("" unknown), when it was removed and when it was last seen
     * (its last link, sync or stored read; null: the app kept none). [model]: its model when known. [kept]: what
     * deleting its data takes, null until counted (its history files are read off the main thread).
     */
    data class Entry(
        val id: String,
        val name: String,
        val address: String?,
        val removedAtMs: Long?,
        val lastSeenMs: Long?,
        val model: String? = null,
        val kept: Kept? = null,
    )

    /**
     * The health history in a watch's files: days with data (steps, hours or heart rate) with their first and last
     * date ("2026-11-12"), nights, workouts and days with heart rate.
     */
    data class History(
        val days: Int = 0,
        val firstDay: String? = null,
        val lastDay: String? = null,
        val nights: Int = 0,
        val workouts: Int = 0,
        val hrDays: Int = 0,
    ) {
        val isEmpty: Boolean get() = days == 0 && nights == 0 && workouts == 0 && hrDays == 0

        /** Two files of one watch together (rare: an old default file and the one its values name). */
        operator fun plus(o: History) = History(
            days + o.days, listOfNotNull(firstDay, o.firstDay).minOrNull(), listOfNotNull(lastDay, o.lastDay).maxOrNull(),
            nights + o.nights, workouts + o.workouts, hrDays + o.hrDays,
        )
    }

    /**
     * What deleting a watch's data would take: its [history] (only the files [historyFiles] gives: history that joined
     * another watch is in no file of its own any more), its saved settings and values ([keptValues]) and whether Home
     * Assistant has a device of it.
     */
    data class Kept(val history: History = History(), val values: Int = 0, val homeAssistant: Boolean = false) {
        val isEmpty: Boolean get() = history.isEmpty && values == 0 && !homeAssistant
    }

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
     * a history file among [databases] or an id in [extraIds] (a picture); newest first (removal, else last seen). The
     * own id of an address that joined another watch ([joinedAnother]) is one only with a history file of its own.
     */
    fun list(paired: Collection<String>, databases: Collection<String> = emptyList(), extraIds: Collection<String> = emptyList()): List<Entry> {
        val keys = keys()
        val excluded = excluded(paired)
        val marks = identity.removed(paired.toList()).associateBy { it.id }
        val ids = ((keys.mapNotNull(::idOfKey) + databases.mapNotNull(::idOfFile) + extraIds.filter { ID.matches(it) }).toSet() - excluded)
            .filterNot { it !in extraIds && joinedAnother(it) && historyFiles(it, databases).isEmpty() }
        return ids.map { id ->
            val mark = marks[id]
            Entry(id, nameOf(id, mark, keys), mark?.address ?: addresses(id, keys).firstOrNull(), mark?.atMs?.takeIf { it > 0 }, lastSeen(id), modelOf(id, keys))
        }.sortedByDescending { it.removedAtMs ?: it.lastSeenMs ?: 0L }
    }

    /** True when [id] is only the id an address would have had: the watch there is another one, paired again ([WatchIdentity.sameWatch]). */
    fun joinedAnother(id: String): Boolean = WatchKeys.addressOf(id)?.let { identity.of(it) != id } ?: false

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
        val gone = plan(id, paired) ?: return null
        if (gone.isNotEmpty()) kv.putAll(gone.keys.associateWith { null })
        val n = gone.values.groupingBy { it }.eachCount()
        return Deleted(n[Kind.VALUE] ?: 0, n[Kind.PLUGIN] ?: 0, n[Kind.FEATURE] ?: 0, n[Kind.ADDRESS] ?: 0, n[Kind.MARK] ?: 0)
    }

    /**
     * How many saved settings and values [delete] would take of watch [id]: its own, the plugins' and the features'
     * values and those kept from its addresses, without its name, its history file's name, the times it was last
     * seen and its id marks. 0 for a paired watch.
     */
    fun keptValues(id: String, paired: Collection<String>): Int {
        val names = listOf(AddressValues.Kind.ALIAS.prefix, AddressValues.Kind.DEVICE_NAME.prefix)
        val notes = setOf(HISTORY_FILE, AppStores.KEY_LAST_SYNC, VISIT, LastSeenStore.KEY, LAST_READ_AT) + names.map { "address.$it" }
        return plan(id, paired).orEmpty().count { (k, kind) ->
            when (kind) {
                Kind.VALUE -> k.substringBeforeLast('@') !in notes
                Kind.ADDRESS -> names.none { k.startsWith(it) }
                Kind.MARK -> false
                else -> true
            }
        }
    }

    /** Whether Home Assistant made a device of watch [id]: the plugin kept its node with the watch. */
    fun hasHomeAssistantDevice(id: String): Boolean = ID.matches(id) && store.get(id, HA_NODE) != null

    private enum class Kind { VALUE, PLUGIN, FEATURE, ADDRESS, MARK }

    /** The keys [delete] takes of watch [id], each with its kind; null when the watch is paired. */
    private fun plan(id: String, paired: Collection<String>): Map<String, Kind>? {
        if (!ID.matches(id) || isPaired(id, paired)) return null
        val keys = keys()
        val pairedNorm = paired.map(::norm).toSet()
        val addresses = addresses(id, keys).filter { norm(it) !in pairedNorm }
        // What was still written under the own id of an address that joined this watch goes with it.
        val joined = addresses.map(WatchKeys::of).filter { it != id && !isPaired(it, paired) }
        val gone = LinkedHashMap<String, Kind>()
        for (k in keys) {
            gone[k] = when {
                WatchKeys.belongsTo(k, id) -> if (k.startsWith("plugin.")) Kind.PLUGIN else Kind.VALUE
                k.startsWith("$id/") -> Kind.FEATURE
                joined.any { WatchKeys.belongsTo(k, it) } -> if (k.startsWith("$HISTORY_FILE@")) continue else if (k.startsWith("plugin.")) Kind.PLUGIN else Kind.VALUE
                joined.any { k.startsWith("$it/") || WatchKeys.trailedBy(k, it) } -> Kind.FEATURE
                WatchKeys.pluginGlobal(k) -> continue
                k.startsWith(WatchIdentity.KEY) || k.startsWith(WatchIdentity.REMOVED) -> {
                    val n = k.substringAfter(if (k.startsWith(WatchIdentity.KEY)) WatchIdentity.KEY else WatchIdentity.REMOVED)
                    if (n in pairedNorm || n !in addresses.map(::norm)) continue
                    Kind.MARK
                }
                WatchKeys.trailedBy(k, id) -> Kind.FEATURE
                addresses.any { a -> endsWithAddress(k, a) } -> Kind.ADDRESS
                else -> continue
            }
        }
        return gone
    }

    private fun keys(): Set<String> = runCatching { kv.keys() }.getOrDefault(emptySet())

    /** The ids of the paired watches: what each address is now, and the id it would have on its own. */
    private fun excluded(paired: Collection<String>): Set<String> =
        paired.filter { it.isNotBlank() }.flatMap { listOf(identity.of(it), WatchKeys.of(it)) }.toSet()

    /** The id a store key is about: "name@id", "id/key", "lastTimeSync_id"; null for none (a plugin's own key). */
    private fun idOfKey(k: String): String? {
        ID_AT_END.find(k)?.let { m -> if (WatchKeys.pluginGlobal(k) && k[m.range.first] != '@') return null; return m.value.drop(1) }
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

    /** Its last link (connected or dropped), sync, sync visit or stored read; null when the app never stored one. */
    private fun lastSeen(id: String): Long? = listOfNotNull(
        store.get(id, AppStores.KEY_LAST_SYNC)?.value?.let(::instant),
        store.get(id, VISIT)?.value?.toLongOrNull(),
        runCatching { LastSeenStore(store).last(id)?.atMs }.getOrNull(),
        store.get(id, LAST_READ_AT)?.value?.let(::instant),
    ).filter { it > 0 }.maxOrNull()

    private fun instant(text: String): Long? = runCatching { java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()

    /** Its model: the one the person picked, else the family its watch name gives ("GBX-H5600"); null when unknown. */
    private fun modelOf(id: String, keys: Set<String>): String? {
        store.get(id, WatchModelStore.KEY)?.value?.takeIf { it.isNotBlank() && it != WatchModels.NOT_LISTED }?.let { return it }
        val kind = AddressValues.Kind.DEVICE_NAME.prefix
        val name = store.get(id, "address.$kind")?.value?.takeIf { it.isNotBlank() }
            ?: addresses(id, keys).firstNotNullOfOrNull { a -> (kv.get(kind + a.uppercase()) ?: kv.get(kind + a))?.takeIf { it.isNotBlank() } }
            ?: return null
        return WatchModels.familyName(name).takeIf { it.isNotBlank() }
    }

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
        /** When the app last stored a read of the watch ([io.github.excusemi.pulsesquared.history.LastReadStore]). */
        private const val LAST_READ_AT = "health.last_read.read_at"
        /** The Home Assistant plugin's node of a watch, in its per-watch storage (the plugin's HaIds.KEY_NODE). */
        private const val HA_NODE = "plugin.home_assistant_mqtt.ha.node"
    }
}
