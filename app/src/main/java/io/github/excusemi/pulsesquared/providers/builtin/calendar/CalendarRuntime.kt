package io.github.excusemi.pulsesquared.providers.builtin.calendar

import android.content.Context
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.live.LiveRoutines
import io.github.excusemi.pulsesquared.routine.live.RoutineWorker
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
        changed(c)
    }

    /**
     * Phone calendar events added, moved or deleted: the facts and the routines' feed again, so a reminder for an
     * event made a few minutes ahead gets its own minute (else only the 15-minute safety net would see it, too late).
     * Once; tried again on each [changed], as registering may fail before the calendar permission.
     */
    fun observe(context: Context) {
        if (observer != null) return
        val c = context.applicationContext
        val o = object : android.database.ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                pending?.cancel()
                pending = scope.launch { delay(OBSERVE_DEBOUNCE_MS); poke(c) }
            }
        }
        runCatching { c.contentResolver.registerContentObserver(android.provider.CalendarContract.CONTENT_URI, true, o) }
            .onSuccess { observer = o }
    }

    /** Forgets the observer (tests: each has its own app, the object outlives it). */
    internal fun resetObserver(context: Context) {
        observer?.let { o -> runCatching { context.applicationContext.contentResolver.unregisterContentObserver(o) } }
        observer = null
    }

    /** A routine that is on uses the calendars, or a rule uses a calendar's "in an event" fact. */
    fun used(context: Context): Boolean = routinesUse(context) || factsUsed(context)

    /** A routine that is on has the calendar trigger or the "in an event" condition. */
    fun routinesUse(context: Context): Boolean = runCatching {
        RoutineStore.of(context).all.value.any { r ->
            r.on && (r.trigger.key == BuiltinRoutines.CAL_EVENT || r.conditions.any { it.call.key == BuiltinRoutines.IN_EVENT })
        }
    }.getOrDefault(false)

    /** A rule uses a calendar's "in an event" fact. */
    fun factsUsed(context: Context): Boolean = io.github.excusemi.pulsesquared.providers.core.FactUse.usesProvider(context, CalendarProvider.ID)

    /** What uses the calendars changed, or the app started: the links are fetched when needed, the facts and the feed follow. */
    fun changed(context: Context) {
        val c = context.applicationContext
        observe(c)
        RoutineWorker.update(c)
        if (used(c)) JsRuntimePlugin.tickCalendars()
        scope.launch { runCatching { CalendarFacts.refresh(c) } }
        LiveRoutines.calendarsChanged()
    }

    /** The shared calendars changed (or a watch connected): the provider, the facts and the routines' feed again. */
    fun poke(context: Context) {
        val c = context.applicationContext
        ProviderRegistry.app.refresh()
        scope.launch { runCatching { CalendarFacts.refresh(c) } }
        LiveRoutines.calendarsChanged()
    }
}
