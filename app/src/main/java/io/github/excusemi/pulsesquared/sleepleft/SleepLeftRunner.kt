package io.github.excusemi.pulsesquared.sleepleft

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.providers.core.LiveTriggers
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Fires "Sleep left drops below…" ([SleepLeftTrigger]) for the routines that have it, at the moment sleep left reaches
 * each threshold: a phone alarm allowed while idle (exact when allowed) at the next crossing, planned again when the
 * wake-up plan changes ([plan]: an alarm, the holiday, the days off), when a routine changes and at each sleep state
 * change. An in-app timer stood still while the phone slept (Doze), so a crossing was seen only once the phone woke for
 * something else. Fired once per evening per threshold (kept over a restart), at most [SleepLeftTrigger.LATE] late,
 * only inside the window, so never once the person is asleep.
 */
object SleepLeftRunner {
    private const val FIRED_KEY = "sleep_left_fired"
    const val ACTION = "io.github.excusemi.pulsesquared.SLEEP_LEFT_ALARM"
    /** After a fire on the alarm the phone is kept awake this long, for the routine to start its steps. */
    private const val HOLD_MS = 5_000L
    /** How long a fire waits for the routines to listen (a process the alarm started); not fired nor marked without. */
    private const val LISTEN_MS = 20_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    @Volatile private var installed = false
    /** The last look's plan (this process only): a crossing still ahead in it that is due now came from a change. */
    @Volatile private var planned: Map<String, SleepLeftTrigger.Planned> = emptyMap()
    @Volatile private var said: String? = null
    @Volatile private var firedAtMs = 0L
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun install(context: Context) {
        if (installed) return
        installed = true
        val c = context.applicationContext
        // The routines that are on with the trigger: looked at once now, and again when their thresholds change.
        scope.launch {
            io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(c).all.map { thresholds(it) }.distinctUntilChanged().collect {
                runCatching { look(c) }.onFailure { AppLog.failure(LogSource.App, "Sleep left: look (routines) failed", it) }
            }
        }
        // A rule or While routine changed: its sleep left conditions may have other minutes.
        io.github.excusemi.pulsesquared.providers.core.FactUse.listen { plan(it, "a rule changed") }
        scope.launch {
            Events.live.collect { e ->
                if (e.kind == EventKind.SLEEP_STARTED || e.kind == EventKind.SLEEP_STOPPED) {
                    SleepLeftLive.forget()
                    runCatching { look(c) }
                }
            }
        }
    }

    /** The wake-up plan was made again ([why]: an alarm, the holiday, the days off changed): the crossings planned again. */
    fun plan(context: Context, why: String) {
        val c = context.applicationContext
        SleepLeftLive.forget()
        scope.launch { runCatching { look(c) }.onFailure { AppLog.failure(LogSource.App, "Sleep left: look ($why) failed", it) } }
    }

    /** The phone alarm at a crossing ([SleepLeftAlarmReceiver]): held awake, not inside the broadcast ([RoutineHold]). */
    internal fun onAlarm(context: Context) {
        val c = context.applicationContext
        io.github.excusemi.pulsesquared.routine.live.RoutineHold.start(c, "sleep left alarm") {
            val conditions = runCatching { look(c) }.onFailure { AppLog.failure(LogSource.App, "Sleep left: look (alarm) failed", it) }.getOrNull()
            // A sleep left condition may have turned: the automatic settings, the While routines and what waits, now.
            if (conditions == true) {
                SleepLeftLive.forget()
                runCatching { io.github.excusemi.pulsesquared.conditions.WhenRunner.check(c) }
                runCatching { io.github.excusemi.pulsesquared.routines.WhileRunner.check(c) }
                io.github.excusemi.pulsesquared.routine.live.LiveRoutines.poke("sleep left")
            }
            // A fire on this look (or the start's look of the process this alarm started): awake while the routine sends.
            val since = System.currentTimeMillis() - firedAtMs
            if (since in 0 until HOLD_MS) delay(HOLD_MS - since)
        }
    }

    /** The thresholds of the routines that are on with this trigger. */
    private fun thresholds(all: List<Routine>): List<Int> = runCatching {
        val b = io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
        all.filter { it.on && it.trigger.key == b.SLEEP_LEFT }
            .flatMap { io.github.excusemi.pulsesquared.routine.model.Params.minutes(it.trigger.arg(b.MINUTES)) }.distinct().sorted()
    }.getOrDefault(emptyList())

    /**
     * Fires what is due, marks what was missed and sets the alarm at the next crossing (of a trigger or a condition).
     * True when sleep left conditions are in use.
     */
    private suspend fun look(c: Context): Boolean = lock.withLock {
        val ts = thresholds(io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(c).all.value)
        val cs = io.github.excusemi.pulsesquared.providers.core.FactUse.sleepLeftMinutes(c)
        if (ts.isEmpty() && cs.isEmpty()) {
            if (said != null) AppLog.log(LogSource.App, "Sleep left: no routine waits on it, nothing planned")
            said = null
            planned = emptyMap()
            schedule(c, null)
            return@withLock false
        }
        val i = SleepLeftLive.inputs(c, ZonedDateTime.now())
        val fired = LocalDataStorage.get(c, FIRED_KEY)?.split(',')?.filter { it.isNotBlank() }?.toSet().orEmpty()
        val last = ts.mapNotNull { t -> LiveTriggers.lastFiredAt(SleepLeftTrigger.key(t))?.let { t to java.time.Instant.ofEpochMilli(it) } }.toMap()
        val l = SleepLeftTrigger.look(i, ts, fired, planned, last, cs)
        // The routines must listen before a fire (a process this alarm started): else it would be lost, yet marked.
        if (l.fire.isNotEmpty() && !io.github.excusemi.pulsesquared.routine.live.LiveRoutines.awaitListening(c, LISTEN_MS)) {
            AppLog.log(LogSource.App, "Sleep left: the routines do not listen yet, under ${l.fire.joinToString()} min not fired, looked at again in a minute")
            schedule(c, ZonedDateTime.now().plusMinutes(1))
            return@withLock cs.isNotEmpty()
        }
        val now = l.now
        l.recent.forEach { t -> AppLog.log(LogSource.App, "Sleep left: under $t min is due again within ${SleepLeftTrigger.ONCE.toHours()} h of its last fire: not fired twice in a night") }
        if (now != null) {
            val wakeWord = "${now.wake.toLocalTime()} (${if (now.fromAlarm) "alarm" else "usual wake time"})"
            l.missed.forEach { (t, at) ->
                AppLog.log(LogSource.App, "Sleep left: ${now.minutes} min until $wakeWord, under $t min since ${at.format(clock)}: " +
                    "missed, ${Duration.between(at, now.at).toMinutes()} min late is over the ${SleepLeftTrigger.LATE.toMinutes()} min late window")
            }
            if (l.fire.isNotEmpty()) {
                val values = mapOf(
                    SleepLeftTrigger.F_SLEEP_LEFT to duration(c, now.minutes),
                    SleepLeftTrigger.F_WAKE to WakeUpRuntime.clock(c, now.wake.toInstant()),
                )
                l.fire.forEach { t ->
                    val at = l.dueAt[t] ?: now.at
                    val late = Duration.between(at, now.at).seconds
                    AppLog.log(LogSource.App, "Sleep left: ${now.minutes} min until $wakeWord, under $t min: fired " +
                        "(planned ${at.format(clock)}" + (if (late >= 60) ", ${late / 60} min late" else "") + ")")
                    LiveTriggers.fire(SleepLeftTrigger.key(t), null, values, Actor.app("Sleep left"), "Sleep left")
                    firedAtMs = System.currentTimeMillis()
                }
            }
        }
        // Marked once the fires went out: a fire lost before it does not leave its mark.
        if (l.kept != fired) LocalDataStorage.put(c, FIRED_KEY, l.kept.joinToString(","))
        planned = l.plan
        val allowed = canExact(c)
        val exact = schedule(c, SleepLeftTrigger.hop(ZonedDateTime.now(), l.next, allowed)) && allowed
        // Allowed, yet refused when it was set: an inexact alarm hops toward the look.
        if (allowed && !exact) schedule(c, SleepLeftTrigger.hop(ZonedDateTime.now(), l.next, false))
        val line = l.plan.entries.joinToString("; ") { (k, p) ->
            "under ${k.substringAfter(':')} min at ${p.at.toLocalDate()} ${p.at.format(clock)} " +
                "(${if (p.fromAlarm) "alarm" else "usual wake time"} ${p.wake.toLocalTime()}, ${p.latencyMin} min to fall asleep)"
        }.ifEmpty { "nothing tonight" } + (if (l.conditionAt.isEmpty()) "" else "; conditions under ${cs.joinToString()} min looked at " +
            l.conditionAt.joinToString { "${it.toLocalDate()} ${it.format(clock)}" }) +
            ", next look ${l.next.toLocalDate()} ${l.next.format(clock)}" + (if (exact) "" else " (inexact alarm: looks hop toward it)")
        if (line != said) AppLog.log(LogSource.App, "Sleep left: planned $line")
        said = line
        cs.isNotEmpty()
    }

    private fun canExact(c: Context) = runCatching { WakeUpRuntime.canSchedule(c) }.getOrDefault(false)

    /** The alarm at [at] (null: none); true when exact. */
    internal fun schedule(c: Context, at: ZonedDateTime?): Boolean {
        val manager = c.getSystemService(AlarmManager::class.java) ?: return false
        val p = PendingIntent.getBroadcast(c, 0x53_4C, Intent(c, SleepLeftAlarmReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (at == null) { manager.cancel(p); return false }
        return runCatching { WakeUpRuntime.setExactOrLate(c, manager, at.toInstant().toEpochMilli(), p) }
            .onFailure { AppLog.log(LogSource.App, "Sleep left: alarm not set (${it.javaClass.simpleName})") }.getOrDefault(false)
    }

    /** "6 h", "6 h 30 min", "45 min" in the app's language. */
    fun duration(c: Context, minutes: Int): String = when {
        minutes < 60 -> c.getString(R.string.when_v_minutes, minutes)
        minutes % 60 == 0 -> c.getString(R.string.rules_v_hours, minutes / 60)
        else -> c.getString(R.string.rules_v_hours_minutes, minutes / 60, minutes % 60)
    }
}

/** The alarm at a crossing of sleep left, and the clock or the time zone changed: look and plan again. */
class SleepLeftAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        SleepLeftRunner.onAlarm(context.applicationContext)
    }
}
