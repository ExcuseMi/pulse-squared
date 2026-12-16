package io.github.excusemi.pulsesquared.sleepleft

import android.content.Context
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.providers.core.LiveTriggers
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Fires "Sleep left drops below…" ([SleepLeftTrigger]) for the routines that have it: looked at again when the next
 * threshold could be crossed (at most every 5 minutes) and at each sleep state change. Fired once per evening per
 * threshold (kept over a restart), only inside the window, so never once the person is asleep.
 */
object SleepLeftRunner {
    private const val FIRED_KEY = "sleep_left_fired"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    @Volatile private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val c = context.applicationContext
        scope.launch {
            while (true) {
                val wait = runCatching { check(c) }.getOrDefault(SleepLeftTrigger.CHECK_MS)
                delay(wait)
            }
        }
        scope.launch {
            Events.live.collect { e ->
                if (e.kind == EventKind.SLEEP_STARTED || e.kind == EventKind.SLEEP_STOPPED) {
                    SleepLeftLive.forget()
                    runCatching { check(c) }
                }
            }
        }
    }

    /** The thresholds of the routines that are on with this trigger. */
    private fun thresholds(c: Context): List<Int> = runCatching {
        val b = io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
        io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(c).all.value.filter { it.on && it.trigger.key == b.SLEEP_LEFT }
            .flatMap { io.github.excusemi.pulsesquared.routine.model.Params.minutes(it.trigger.arg(b.MINUTES)) }.distinct()
    }.getOrDefault(emptyList())

    /** Fires what is due; the time until the next look. */
    private suspend fun check(c: Context): Long = lock.withLock {
        val ts = thresholds(c)
        if (ts.isEmpty()) return SleepLeftTrigger.CHECK_MS
        val now = SleepLeftLive.now(c)
        val fired = LocalDataStorage.get(c, FIRED_KEY)?.split(',')?.filter { it.isNotBlank() }?.toSet().orEmpty()
        val due = SleepLeftTrigger.due(ts, now, fired)
        if (now != null && due.isNotEmpty()) {
            val kept = SleepLeftTrigger.keep(fired, now, due)
            LocalDataStorage.put(c, FIRED_KEY, kept.joinToString(","))
            val values = mapOf(
                SleepLeftTrigger.F_SLEEP_LEFT to duration(c, now.minutes),
                SleepLeftTrigger.F_WAKE to WakeUpRuntime.clock(c, now.wake.toInstant()),
            )
            due.forEach { t ->
                AppLog.log(LogSource.App, "Sleep left: ${now.minutes} min until ${now.wake.toLocalTime()} (${if (now.fromAlarm) "alarm" else "usual wake time"}), under ${t} min: fired")
                LiveTriggers.fire(SleepLeftTrigger.key(t), null, values, Actor.app("Sleep left"), "Sleep left")
            }
            return SleepLeftTrigger.nextCheckMs(ts, now, kept)
        }
        return SleepLeftTrigger.nextCheckMs(ts, now, fired)
    }

    /** "6 h", "6 h 30 min", "45 min" in the app's language. */
    fun duration(c: Context, minutes: Int): String = when {
        minutes < 60 -> c.getString(R.string.when_v_minutes, minutes)
        minutes % 60 == 0 -> c.getString(R.string.rules_v_hours, minutes / 60)
        else -> c.getString(R.string.rules_v_hours_minutes, minutes / 60, minutes % 60)
    }
}
