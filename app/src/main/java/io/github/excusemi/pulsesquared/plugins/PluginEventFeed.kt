package io.github.excusemi.pulsesquared.plugins

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.events.ContextState
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.EventQuery
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent

/**
 * The plugins' subscriptions to the activity log: each live event that a plugin's [EventQuery] matches and it may see
 * ([PluginActivityLog]) goes to its queue as [WatchEvent.Logged]; a subscription, and the person's yes, send the
 * context it may see first ([WatchEvent.ContextSnapshot]). One subscription per plugin. Android-free.
 */
class PluginEventFeed(
    scope: CoroutineScope,
    live: Flow<Event>,
    /** The kept events, newest first. */
    private val events: () -> List<Event>,
    /** Who [pluginId] is as a reader; null for a plugin that is not there. */
    private val reader: (pluginId: String) -> LogReader?,
    private val uses: ValueUses,
    /** The context now, and at an earlier version (null when it is not kept). */
    private val contextNow: () -> ContextState,
    private val contextAt: (Long) -> ContextState?,
    /** What the plugins follow changed ([wants]). */
    private val changed: () -> Unit = {},
    /** Puts an event in the plugin's own queue. */
    private val deliver: (pluginId: String, event: WatchEvent) -> Unit,
) {
    /**
     * A plugin's query, and the ids of the events kept when it subscribed: those may still be on their way through
     * [live] (the collector takes them later), but they came before the subscription, so they are not sent. The
     * newest [IN_FLIGHT] cover every event the live buffer can still hold.
     */
    private class Sub(val query: EventQuery, val before: Set<String>)

    private val subs = ConcurrentHashMap<String, Sub>()

    init {
        scope.launch { live.collect { onEvent(it) } }
    }

    /** [query] replaces the plugin's subscription (null ends it); the context follows at once. */
    fun subscribe(pluginId: String, query: EventQuery?) {
        if (query == null) return unsubscribe(pluginId)
        val before = subs.put(pluginId, Sub(query, events().take(IN_FLIGHT).mapTo(HashSet()) { it.id }))
        replay(pluginId)
        if (before?.query?.kinds != query.kinds || before.query.families != query.families) changed()
    }

    fun unsubscribe(pluginId: String) { if (subs.remove(pluginId) != null) changed() }

    /** Whether a plugin follows the events of [kind] now: what makes them is then worked out with no routine on too. */
    fun wants(kind: EventKind): Boolean = subs.values.any { s ->
        (s.query.kinds.isEmpty() || kind in s.query.kinds) && (s.query.families.isEmpty() || kind.family in s.query.families)
    }

    fun subscribed(pluginId: String): Boolean = subs.containsKey(pluginId)

    /** The context the plugin may see, for its subscription (after the person's yes, too). */
    fun replay(pluginId: String) {
        if (!subs.containsKey(pluginId)) return
        val r = reader(pluginId) ?: return
        deliver(pluginId, WatchEvent.ContextSnapshot(PluginActivityLog.context(contextNow(), r, uses)))
    }

    /** The context the plugin may see now ([io.github.excusemi.pulsesquared.plugin.api.PluginHost.context]); empty for a plugin that is not there. */
    fun context(pluginId: String): EventContext {
        val r = reader(pluginId) ?: return EventContext.EMPTY
        return PluginActivityLog.context(contextNow(), r, uses)
    }

    /** The context at [version] as the plugin may see it; null when that version is not kept. */
    fun contextAt(pluginId: String, version: Long): EventContext? {
        val r = reader(pluginId) ?: return null
        return contextAt(version)?.let { PluginActivityLog.context(it, r, uses) }
    }

    /** What a plugin's [PluginActivityLog.query] gives now. */
    fun query(pluginId: String, query: EventQuery): List<EventRecord> {
        val r = reader(pluginId) ?: return emptyList()
        return PluginActivityLog.query(events(), query, r, uses)
    }

    private fun onEvent(e: Event) {
        for ((id, s) in subs) {
            runCatching {
                if (e.id in s.before) return@runCatching
                val r = reader(id) ?: return@runCatching
                if (!PluginActivityLog.matches(e, s.query, r)) return@runCatching
                PluginActivityLog.visible(e, r, uses)?.let { deliver(id, WatchEvent.Logged(PluginActivityLog.record(it))) }
            }
        }
    }

    companion object {
        /** [wants] of the app's plugins; false while they are not there. */
        fun wanted(context: android.content.Context, kind: EventKind): Boolean =
            runCatching { context.applicationContext.appEntry().pluginHub().eventFeed.wants(kind) }.getOrDefault(false)

        /** More than the live events a collector can be behind ([io.github.excusemi.pulsesquared.events.Events.LIVE_BUFFER]) plus the one it is on. */
        private const val IN_FLIGHT = io.github.excusemi.pulsesquared.events.Events.LIVE_BUFFER + 1
    }
}
