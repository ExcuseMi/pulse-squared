package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import java.util.concurrent.ConcurrentHashMap

/**
 * The ids Home Assistant knows a watch by: the prefix of its unique ids and device identifier, and its node id (topics,
 * discovery). Decided once per watch and kept in the watch's storage, so they never change after, also not when the
 * watch is paired again (its [WatchId] stays), except once: ids with an old prefix ([ExternalIds.OLD_ID_PREFIXES])
 * move to [ExternalIds.ID_PREFIX] with the same node ([Bridge] empties the old configs first, then [decide]). A watch
 * this install already published before these ids were kept (its topics are stored) has the oldest prefix and its
 * node; any other watch gets [ExternalIds.ID_PREFIX] and a node from its WatchId, unless it takes over a device Home
 * Assistant already has ([Adoption]). While a watch is [held] (its device is still being looked for), nothing is
 * stored for it and nothing may be published under its ids.
 */
class HaIds(private val host: PluginHost) {
    data class Ids(val prefix: String, val node: String)

    private val known = ConcurrentHashMap<WatchId, Ids>()
    private val holding = ConcurrentHashMap.newKeySet<WatchId>()

    /**
     * On while the plugin looks for the device of a watch without ids ([Adoption]): [of] then holds such a watch
     * instead of deciding its ids, wherever it is asked first (a command, a sync, the statistics).
     */
    @Volatile var adopting = false

    /** [w]'s ids; while [held], the ids it would get, stored nowhere. */
    fun of(w: WatchId): Ids = known[w] ?: if (w in holding) fresh(w) else synchronized(this) {
        known[w] ?: if (adopting && undecided(w)) { holding.add(w); fresh(w) } else known.getOrPut(w) { load(w) }
    }

    /** [w] was removed: its ids go with its storage, a watch added again later is a new one. */
    fun forget(w: WatchId) { known.remove(w); holding.remove(w) }

    /** No ids are decided for [w] yet: neither kept with the watch nor published by this install. */
    fun undecided(w: WatchId): Boolean {
        if (known.containsKey(w)) return false
        val s = runCatching { host.storage(w) }.getOrNull()
        if (!s?.get(KEY_PREFIX).isNullOrBlank() && !s?.get(KEY_NODE).isNullOrBlank()) return false
        return !published(Topics.safe(w.key))
    }

    /** While [w]'s device is looked for: [of] stores nothing, the plugin publishes nothing for it. */
    fun hold(w: WatchId) { holding.add(w) }

    fun held(w: WatchId): Boolean = w in holding

    /** [w] decided: [ids] (an existing device's) or, null, its own new ones; kept with the watch from now on. */
    fun decide(w: WatchId, ids: Ids?) = synchronized(this) {
        holding.remove(w)
        if (ids == null) { known.getOrPut(w) { load(w) }; return@synchronized }
        runCatching { host.storage(w).putAll(mapOf(KEY_PREFIX to ids.prefix, KEY_NODE to ids.node)) }
        known[w] = ids
    }

    private fun published(node: String): Boolean {
        val plugin = runCatching { host.storage() }.getOrNull() ?: return false
        return plugin.get(Bridge.TOPICS_KEY + node) != null || plugin.get(Bridge.HISTORY_KEY + node) != null
    }

    private fun load(w: WatchId): Ids {
        val s = runCatching { host.storage(w) }.getOrNull()
        val prefix = s?.get(KEY_PREFIX)
        val node = s?.get(KEY_NODE)
        if (!prefix.isNullOrBlank() && !node.isNullOrBlank()) return Ids(prefix, node)
        val own = Topics.safe(w.key)
        val ids = Ids(if (published(own)) ExternalIds.OLD_ID_PREFIXES.first() else ExternalIds.ID_PREFIX, own)
        runCatching { s?.putAll(mapOf(KEY_PREFIX to ids.prefix, KEY_NODE to ids.node)) }
        return ids
    }

    companion object {
        const val KEY_PREFIX = "ha.id_prefix"
        const val KEY_NODE = "ha.node"

        /** The ids of a watch nobody published yet, without storage (topics built outside a plugin, tests). */
        fun fresh(w: WatchId) = Ids(ExternalIds.ID_PREFIX, Topics.safe(w.key))
    }
}
