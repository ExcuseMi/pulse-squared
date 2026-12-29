package io.github.excusemi.pulsesquared.providers.builtin.calendar

import android.content.Context
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugins.PluginEventFeed
import io.github.excusemi.pulsesquared.providers.core.FactUse
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.live.LiveRoutines
import io.github.excusemi.pulsesquared.routine.live.RoutineWork
import io.github.excusemi.pulsesquared.routine.live.RoutineWorker
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The calendars in the app: the provider of their facts ([CalendarProvider]), the shared calendar links fetched only
 * while something uses them (a routine on the calendar trigger or "in an event", a rule on a calendar's fact), and
 * the routines' calendar feed and the facts refreshed when the calendars change.
 */
object CalendarRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var observer: android.database.ContentObserver? = null
    @Volatile private var pending: Job? = null

    /** A sync writes many rows at once: one refresh after they settle. */
    const val OBSERVE_DEBOUNCE_MS = 2_000L

    fun install(context: Context) {
        val c = context.applicationContext
        CalendarProvider.res = c.resources
        ProviderRegistry.app.register(CalendarProvider)
        // Something uses them: the shared calendar links are fetched (hourly, conditional); else, with no plugin reading them, not at all.
        val before = JsRuntimePlugin.appUsesCalendars
        JsRuntimePlugin.appUsesCalendars = { used(c) || runCatching { before?.invoke() == true }.getOrDefault(false) }
        scope.launch { RoutineWorker.update(c) }
        FactUse.listen { changed(it) }
        changed(c)
    }

    /**
     * Phone calendar events added, moved or deleted: the facts and the routines' feed again, so a reminder for an
     * event made a few minutes ahead gets its own minute (else only the 15-minute safety net would see it, too late).
     * Once; tried again on each [follow], as registering may fail before the calendar permission.
     */
    fun observe(context: Context) {
        if (observer != null) return
        val c = context.applicationContext
        val o = object : android.database.ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                pending?.cancel()
                pending = RoutineWork.track("calendar change", scope.launch { delay(OBSERVE_DEBOUNCE_MS); poke(c) })
            }
        }
        runCatching { c.contentResolver.registerContentObserver(android.provider.CalendarContract.CONTENT_URI, true, o) }
            .onSuccess { observer = o }
    }

    /** Forgets the observer (nothing uses the calendars any more; tests: each has its own app, the object outlives it). */
    internal fun resetObserver(context: Context) {
        observer?.let { o -> runCatching { context.applicationContext.contentResolver.unregisterContentObserver(o) } }
        observer = null
    }

    /** A routine that is on uses the calendars, or a rule uses a calendar's "in an event" fact. */
    fun used(context: Context): Boolean = routinesUse(context) || factsUsed(context)

    /** A routine that is on has the calendar trigger or the "in an event" condition. */
    fun routinesUse(context: Context): Boolean = runCatching {
        RoutineStore.of(context).all.value.any { r ->
            r.on && (r.trigger.key in BuiltinRoutines.CAL_STARTS || r.conditions.any { it.call.key == BuiltinRoutines.IN_EVENT })
        }
    }.getOrDefault(false)

    /** A rule uses a calendar's "in an event" fact. */
    fun factsUsed(context: Context): Boolean = FactUse.usesProvider(context, CalendarProvider.ID)

    /** Something needs the calendars' facts or feed: [used], or a plugin that follows the conditions (Home Assistant). */
    fun wanted(context: Context): Boolean = used(context) || PluginEventFeed.wanted(context, EventKind.CONDITION_CHANGED)

    /** What uses the calendars may have changed, or the app started. */
    fun changed(context: Context) { val c = context.applicationContext; scope.launch { runCatching { follow(c, again = false) } } }

    /** The shared calendars changed: the provider (the calendars' names), and the facts and the routines' feed again. */
    fun poke(context: Context) {
        val c = context.applicationContext
        ProviderRegistry.app.refresh()
        scope.launch { runCatching { follow(c, again = true) } }
    }

    /** A watch connected: the calendars again, when something needs them. */
    fun connected(context: Context) {
        val c = context.applicationContext
        scope.launch { if (wanted(c)) poke(c) }
    }

    /** Set while the phone's calendars are followed; and while a routine or a rule needs the shared links too. */
    private var following = false
    private var links = false

    /** Set once [follow] ran: what is followed from then on starts by a change, not by the app's start. */
    private var started = false

    /** The next facts are the first since something uses them: an event that runs already did not turn them. */
    private var first = false

    /**
     * Follows the calendars while something needs them, and stops when nothing does. From then on, and on each change
     * ([again]): the facts and the routines' feed. Reads the calendars: not on the main thread.
     */
    @Synchronized
    private fun follow(c: Context, again: Boolean) {
        // The links are fetched for a routine or a rule, not for a plugin that only follows the events.
        val use = used(c)
        if (use && !links) JsRuntimePlugin.tickCalendars()
        // A rule or a settings routine alone needs the 15-minute job too.
        if (use != links) { links = use; RoutineWorker.update(c) }
        val start = !started
        started = true
        if (!wanted(c)) {
            following = false
            resetObserver(c)
            CalendarFacts.stop()
            return
        }
        observe(c)
        if (following && !again) return
        if (!following) first = !start
        following = true
        if (CalendarFacts.refresh(c, first = first)) first = false
        LiveRoutines.calendarsChanged()
    }

    /** Tests: nothing runs or is followed any more. */
    @Synchronized
    internal fun resetForTest(context: Context) {
        scope.coroutineContext.cancelChildren()
        following = false
        links = false
        started = false
        first = false
        resetObserver(context)
        CalendarFacts.stop()
    }
}
