package io.github.excusemi.pulsesquared.notifications

import android.content.Context
import io.github.excusemi.pulsesquared.watch.KeyValueStore

/**
 * The names recently seen in each chosen app's notifications (senders, and group names), so the per-app filter page
 * can offer them. Per app the latest [max] of each, with when each was last seen, written at most once per name per
 * [writeEveryMs]. On this phone only: its own file ([PREFS]), never in the app's settings, so not in Export data,
 * Remote help or the log, and left out of Android's backup and device transfer (data_extraction_rules.xml).
 */
class RecentNames(
    private val store: KeyValueStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val max: Int = MAX,
    private val writeEveryMs: Long = 10 * 60_000L,
) {
    private val cache = HashMap<String, LinkedHashMap<String, Pair<String, Long>>>()

    /**
     * [who] was posted by [packageName]: that the app posted, whether it names senders, and when it does its sender
     * and its group's name. A title alone is not kept: an app that names no sender gets no people list.
     */
    @Synchronized
    fun seen(packageName: String, who: Who) {
        val was = namesSenders(packageName)
        if (who.named && was != true) flag(packageName, true) else if (was == null) flag(packageName, false)
        if (!who.named) return
        who.sender?.let { put(key(PEOPLE, packageName), it) }
        if (who.group) who.conversation?.let { put(key(GROUPS, packageName), it) }
    }

    /**
     * Whether [packageName]'s notifications name their sender (seen at least once): true, false (it posted, never
     * naming one), null (nothing seen from it yet).
     */
    @Synchronized
    fun namesSenders(packageName: String): Boolean? = flags.getOrPut(packageName) {
        when (store.get(key(NAMES, packageName))) { "yes" -> true; "no" -> false; else -> null }
    }

    private val flags = HashMap<String, Boolean?>()

    /**
     * A notification of [packageName] of the type (Android channel) [id], named [name]: remembered for its page, with
     * whether it was [silent] on the phone (null: not known, what was remembered stays).
     */
    @Synchronized
    fun seenType(packageName: String, id: String, name: String, silent: Boolean? = null) {
        val quiet = silentTypes(packageName)
        if (silent != null && silent != (id in quiet)) store.put(key(SILENT, packageName), (if (silent) quiet + id else quiet - id).joinToString("\n"))
        val k = key(TYPES, packageName)
        val now = types(packageName)
        if (now.any { it.first == id && it.second == name }) return
        val next = (now.filter { it.first != id } + (id to name)).takeLast(max)
        typeCache[packageName] = next
        store.put(k, next.joinToString("\n") { "${it.first.replace('\t', ' ').replace('\n', ' ')}\t${it.second.replace('\t', ' ').replace('\n', ' ')}" })
    }

    /** The notification types seen from [packageName] as id and name, in the order first seen. */
    @Synchronized
    fun types(packageName: String): List<Pair<String, String>> = typeCache.getOrPut(packageName) {
        store.get(key(TYPES, packageName)).orEmpty().lineSequence().mapNotNull { l ->
            l.split('\t', limit = 2).takeIf { it.size == 2 && it[0].isNotBlank() }?.let { it[0] to it[1] }
        }.toList()
    }

    /** The ids of the types of [packageName] that were silent on the phone when last seen. */
    @Synchronized
    fun silentTypes(packageName: String): Set<String> = store.get(key(SILENT, packageName)).orEmpty().lineSequence().filter { it.isNotBlank() }.toSet()

    private val typeCache = HashMap<String, List<Pair<String, String>>>()

    private fun flag(packageName: String, named: Boolean) {
        flags[packageName] = named
        store.put(key(NAMES, packageName), if (named) "yes" else "no")
    }

    /** The senders seen in [packageName], the latest first. */
    @Synchronized
    fun people(packageName: String): List<String> = list(key(PEOPLE, packageName))

    /** The group chats seen in [packageName], the latest first. */
    @Synchronized
    fun groups(packageName: String): List<String> = list(key(GROUPS, packageName))

    private fun list(k: String): List<String> = load(k).values.sortedByDescending { it.second }.map { it.first }

    private fun put(k: String, name: String) {
        val shown = Names.display(name).take(80)
        if (shown.isEmpty()) return
        val m = load(k)
        val now = clock()
        val id = Names.key(shown)
        val last = m[id]?.second
        m[id] = shown to now
        if (last != null && now - last < writeEveryMs) return
        val kept = m.entries.sortedByDescending { it.value.second }.take(max).map { it.key }.toSet()
        m.keys.retainAll(kept)
        store.put(k, m.values.sortedByDescending { it.second }.joinToString("\n") { "${it.second}\t${it.first.replace('\n', ' ').replace('\t', ' ')}" })
    }

    private fun load(k: String): LinkedHashMap<String, Pair<String, Long>> = cache.getOrPut(k) {
        LinkedHashMap<String, Pair<String, Long>>().also { m ->
            store.get(k).orEmpty().lineSequence().forEach { line ->
                val at = line.substringBefore('\t', "").toLongOrNull() ?: return@forEach
                val name = line.substringAfter('\t')
                if (name.isNotBlank()) m[Names.key(name)] = name to at
            }
        }
    }

    private fun key(kind: String, packageName: String) = "$kind@$packageName"

    companion object {
        /** The file of its own (SharedPreferences), left out of every backup. */
        const val PREFS = "notification_names"
        const val MAX = 30
        private const val PEOPLE = "people"
        private const val GROUPS = "groups"
        private const val NAMES = "names"
        private const val TYPES = "types"
        private const val SILENT = "silent"

        /** The store on the phone: its own SharedPreferences file, not the app's settings. */
        fun prefsStore(context: Context): KeyValueStore = object : KeyValueStore {
            private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            override fun get(key: String): String? = prefs.getString(key, null)
            override fun put(key: String, value: String) = prefs.edit().putString(key, value).apply()
            override fun delete(key: String) = prefs.edit().remove(key).apply()
            override fun keys(): Set<String> = prefs.all.keys.toSet()
        }
    }
}
