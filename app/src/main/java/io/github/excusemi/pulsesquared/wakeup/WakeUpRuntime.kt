package io.github.excusemi.pulsesquared.wakeup

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.format.DateFormat
import androidx.core.content.ContextCompat
import dagger.hilt.android.EntryPointAccessors
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugins.PluginAlarmReceiver
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.launch
import timber.log.Timber

/** The Android side of the wake-up alarm: the one [WakeUpController] of the process and the alarms it sets. */
object WakeUpRuntime {
    const val ACTION_FIRE = "io.github.excusemi.pulsesquared.WAKE_UP_FIRE"
    const val ACTION_WINDOW = "io.github.excusemi.pulsesquared.WAKE_UP_WINDOW"
    const val ACTION_TICK = "io.github.excusemi.pulsesquared.WAKE_UP_TICK"
    /** The watch's alarms are due to change ([WatchAlarmMapper]'s next change). */
    const val ACTION_WATCH = "io.github.excusemi.pulsesquared.WAKE_UP_WATCH"
    /** The look shortly before an alarm ([look]): proven up already, the watch's smart alarm goes. */
    const val ACTION_LOOK = "io.github.excusemi.pulsesquared.WAKE_UP_LOOK"
    /** "I'm up, skip" on the notification before the alarm's time ([skip]). */
    const val ACTION_SKIP = "io.github.excusemi.pulsesquared.WAKE_UP_SKIP"
    const val EXTRA_ALARM = "alarm"
    /** The alarm is "Watch, then phone". */
    const val EXTRA_PHONE = "phone"

    @Volatile private var shared: WakeUpController? = null
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** The controller's state in the app's store; a question that is open is kept for a restart while locked too. */
    internal class StoreMemory(private val context: Context) : WakeUpController.Memory {
        private val store = WakeUpStore(context)
        override fun load() = store.wake()
        override fun save(w: Wake) {
            store.saveWake(w)
            val asking = w.state as? WakeState.Asking
            LockedWakeUp.saveAsking(context, asking, asking?.let { store.load().lockedSound })
            // Nothing rings or asks any more: the notification that stood in for a refused service goes, it repeats its sound.
            if (w.state !is WakeState.Ringing && asking == null && (w.state as? WakeState.AwakeCheck)?.asked == null) {
                WakeUpNotifications.cancelFallback(context)
                // The service takes its own summary away.
                if (!WakeUpService.running) WakeUpNotifications.cancelAlertSummary(context)
            }
        }
    }

    fun controller(context: Context): WakeUpController = shared ?: synchronized(this) {
        shared ?: run {
            val app = context.applicationContext
            WakeUpController(AndroidPort(app), StoreMemory(app), machine = { machine(app) }).also {
                shared = it
                // A new process: no service of this process rang this state, so one older than its alarm by hours is left over.
                expireStale(app, it)
            }
        }
    }

    /**
     * A state kept from a process that died (a check or a ringing of a morning long past) goes idle, with its record,
     * and Heart rate sensor looks again. Never a Tick: that could ring a left-over check at night.
     */
    private fun expireStale(app: Context, c: WakeUpController) {
        val old = c.state.value
        if (old is WakeState.Idle || WakeUpMachine.expire(Wake(old), Instant.now()) == null) return
        if (c.handle(WakeEvent.Expire) !is WakeState.Idle) return
        AppLog.log(LogSource.App, "Wake-up: ${old::class.simpleName} of the ${old.alarm?.let { clock(app, it) }} alarm was left over, set to idle")
        io.github.excusemi.pulsesquared.hrsensor.HrSensor.apply(app)
    }

    /** When [resume] last tried to start the service (elapsed realtime): near-simultaneous calls try (and log) once. */
    private const val RESUME_GAP_MS = 10_000L
    private var resumedAt = -RESUME_GAP_MS
    private var resumeNotAllowedLogged = false

    /** Whether [RESUME_GAP_MS] has passed since [last], both elapsed realtime (also right after a boot). Pure. */
    internal fun resumeDue(elapsedNow: Long, last: Long = -RESUME_GAP_MS): Boolean = elapsedNow - last >= RESUME_GAP_MS

    /**
     * A new process (an update, a crash, a reboot) with a silent wake-up state under way and no service: the service
     * starts again to watch for signs of being up ([WakeUpMachine.resume]). At the app's start and at each planning.
     */
    fun resume(context: Context) {
        val app = context.applicationContext
        val c = controller(app)
        synchronized(this) {
            val now = Instant.now()
            val kept = c.state.value
            if (WakeUpMachine.resume(Wake(kept), WakeUpService.running, now) != Resume.Restart) return
            // It rang from the kept copy and was stopped before the first unlock: done.
            if (kept is WakeState.Asking && LockedWakeUp.wasStopped(app, kept.alarm)) { c.handle(WakeEvent.TurnOff(remote = true)); return }
            // An unanswered question rings: a boot cleared its alarm clock.
            if (kept is WakeState.Asking) setSnoozeAlarm(app, WakeUpMachine.deadline(kept))
            val what = "${kept::class.simpleName} of the ${kept.alarm?.let { clock(app, it) }} alarm"
            // Android 14+: a SYSTEM_EXEMPTED foreground start needs exact alarms; refused, the service would crash-loop.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !canSchedule(app)) {
                if (!resumeNotAllowedLogged) AppLog.log(LogSource.App, "Wake-up: $what goes on without its service: exact alarms not allowed")
                resumeNotAllowedLogged = true
                return
            }
            val elapsed = SystemClock.elapsedRealtime()
            if (!resumeDue(elapsed, resumedAt)) return
            resumedAt = elapsed
            val how = if (WakeUpService.ensure(app)) "its service starts again" else "its service start was refused"
            AppLog.log(LogSource.App, "Wake-up: $what goes on after the app's restart, $how")
        }
    }

    /** The event a broadcast of the alarm stands for; null: not one of the alarm's own. Pure. */
    fun eventOf(action: String?, alarm: Long, phone: Boolean = true): WakeEvent? = when (action) {
        ACTION_FIRE -> if (alarm > 0) WakeEvent.Fire(Instant.ofEpochMilli(alarm), phone) else null
        ACTION_WINDOW -> if (alarm > 0) WakeEvent.Window(Instant.ofEpochMilli(alarm), phone) else null
        ACTION_TICK -> WakeEvent.Tick
        else -> null
    }

    fun hub(context: Context): PluginHub? =
        runCatching { EntryPointAccessors.fromApplication(context.applicationContext, PluginAlarmReceiver.HubEntryPoint::class.java).pluginHub() }.getOrNull()

    fun canCountSteps(context: Context): Boolean =
        context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED)

    /** The wake-up alarms. The watch's regular alarms that are on stay the person's own. */
    fun alarms(context: Context): List<WakeAlarm> = WakeUpStore(context).alarms()

    /** The appointments among [events]: the timed ones, without to-dos and the ones the person declined. Pure. */
    internal fun appointmentsOf(events: List<io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent>): List<Appointment> =
        events.filter { !it.allDay && !it.todo && !it.declined }.map { Appointment(it.calendarId, Instant.ofEpochMilli(it.start)) }

    /** The appointments ([appointmentsOf]) of the calendars shared with plugins, from yesterday on for [days] days; empty without them. */
    fun appointments(now: ZonedDateTime, days: Long = WakePlanner.DAYS + 1L): List<Appointment> = runCatching {
        val cal = io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin.appCalendars ?: return emptyList()
        val from = now.toLocalDate().minusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
        cal.events(from, from + (days + 1) * 86_400_000L).let(::appointmentsOf)
    }.getOrDefault(emptyList())

    /** Everything the planner needs now. */
    class Inputs(val alarms: List<WakeAlarm>, val oneOffs: List<OneOff>, val free: io.github.excusemi.pulsesquared.smartalarm.FreeDays, val appts: List<Appointment>)

    fun inputs(context: Context, now: ZonedDateTime = ZonedDateTime.now()): Inputs {
        val alarms = alarms(context)
        val appts = if (alarms.any { it.on && it.appointment != null }) appointments(now) else emptyList()
        return Inputs(alarms, WakeUpStore(context).oneOffs(now.toLocalDate()), SmartAlarmRunner.freeNow(context, now.toLocalDate()), appts)
    }

    /** What the scheduler plans from at [now], with the wake-up that rang last ([replan] reads the same). */
    fun plan(context: Context, now: ZonedDateTime): NextWakeChange.Plan {
        val i = inputs(context, now)
        val store = WakeUpStore(context)
        return NextWakeChange.Plan(i.alarms, i.oneOffs, i.free, i.appts, store.wake().lastFired)
    }

    /**
     * Whether a watch takes the wake-up now: any connected always-connected watch with its wake-up buzz on (each of
     * them buzzes, [WatchWakeUpBuzz]).
     */
    fun watchReachable(context: Context): Boolean =
        io.github.excusemi.pulsesquared.watch.PerWatch.anyLiveWith(context, "wake_up_buzz")

    private fun machine(context: Context): WakeUpMachine {
        val s = WakeUpStore(context).load()
        val store = WakeUpStore(context)
        val alarm = store.wake().state.alarm
        return WakeUpMachine(s.snoozes, heavySleeper = store.heavyFor(alarm), watchConnected = watchReachable(context),
            awakeCheck = store.awakeCheckFor(alarm), phoneAfter = s.phoneAfter, lateFor = { LockedWakeUp.lateFor(context, it) }, atTime = { a, at -> atTime(context, a, at) }) {
            WakeUpProof.choose(
                s.proof, s.steps, s.watchPresses,
                canSteps = canCountSteps(context),
                canUpright = context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null,
                watchConnected = watchReachable(context),
            )
        }
    }

    /** What [alarm] does at its time [at] ([AlarmTime]), from what is kept now: no read is waited for. Any failure rings. */
    internal fun atTime(context: Context, alarm: Instant, at: Instant, live: Set<String> = liveWatches()): AtTime {
        val d = runCatching {
            decide(context, alarm, at, live)
        }.mapCatching {
            // So late (only an alarm set inexact comes then) it does not ring for one who is up.
            if (it is AtTime.Ask && it.since != null && at > alarm + WakeUpMachine.STALE) AtTime.Up(it.since, "it came late; ${it.why}") else it
        }.mapCatching {
            // The question's end is an alarm clock: without it, it may come far too late in Doze.
            if (it is AtTime.Ask && !canSchedule(context)) AtTime.Ring("exact alarms not allowed, so no question; ${it.why}") else it
        }.getOrElse { AtTime.Ring("the decision failed (${it.javaClass.simpleName})") }
        runCatching {
            AppLog.log(LogSource.App, "Wake-up: the ${clock(context, alarm)} alarm " + when (d) {
                is AtTime.Up -> "stays quiet, the watch's backup is taken back" + (if (smartOff(WakeUpStore(context), alarm)) " (its smart alarm was before)" else ", its smart alarm only now: it may have buzzed")
                is AtTime.Ask -> "asks \"Are you awake?\" first (${WakeUpMachine.ANSWER.toMinutes()} min to answer)"
                is AtTime.Ring -> "rings"
            } + ": ${d.why}" + if (d !is AtTime.Ring && live.isEmpty()) "; the watch's own alarms ring by themselves" else "")
        }
        return d
    }

    /**
     * The phone's loud ring is due after a buzz [s] no service could watch over, so no sign of being up was heard: the
     * alarm's own decision once more. Up: since when, and it stays quiet; null: it rings.
     */
    internal fun upMeanwhile(context: Context, s: WakeState, at: Instant = Instant.now()): Instant? =
        if (s is WakeState.Buzzing && s.phone && at >= s.since + s.phoneAfter) (atTime(context, s.alarm, at) as? AtTime.Up)?.since else null

    private fun decide(context: Context, alarm: Instant, at: Instant, live: Set<String>): AtTime {
        val store = WakeUpStore(context)
        return AlarmTime.decide(alarm, at, store.alsoWhenUpFor(alarm), store.watchSteps(), live, store.skips().firstOrNull { it.alarm == alarm },
            upSince(context, at), phoneSleep().asleep) { clock(context, it) }
    }

    private fun liveWatches(): Set<String> = runCatching {
        io.github.excusemi.pulsesquared.watch.PerWatch.live().map { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) }.toSet()
    }.getOrDefault(emptySet())

    /** What the watch should hold at [now] for the wake-ups [occ] (from [WatchAlarmMapper.BACKUP] before it on). */
    fun watchWant(store: WakeUpStore, now: ZonedDateTime, occ: List<WakeOccurrence>, managed: Boolean): WatchWant {
        val wake = store.wake()
        // Done already: it stayed quiet at its time, or its question was answered.
        val quiet = store.awake?.takeIf { it == wake.lastFired && wake.state.alarm != it }
        return WatchAlarmMapper.want(now.toInstant(), occ, now.zone, managed, store.awake, smartOff = store.skipped() + listOfNotNull(quiet, store.smartOff))
    }

    /** Whether the watch's smart alarm of [alarm] was asked back before its time: by the tap or by the [look]. */
    private fun smartOff(store: WakeUpStore, alarm: Instant): Boolean = alarm in store.skipped() || store.smartOff == alarm

    /** The CPU stays on until the write, in Doze too: else the watch rings by itself, or its smart alarm does not come back. */
    private fun holdForWrite(context: Context) {
        runCatching {
            context.getSystemService(android.os.PowerManager::class.java)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "pulsesquared:wake-up-backup").acquire(WRITE_HOLD_MS)
        }
    }

    /** How long before an alarm the [look] comes: the watch's smart alarm rings at the alarm's time itself. */
    val LOOK_BEFORE: java.time.Duration = java.time.Duration.ofMinutes(2)

    /**
     * [LOOK_BEFORE] the time of [alarm]: proven up already ([AlarmTime]), the watch's smart alarm alone is taken back, as
     * at the time itself that is too late. The alarm still decides at its time; the watch's backup stays until then.
     */
    internal fun look(context: Context, alarm: Instant, now: Instant = Instant.now(), live: Set<String> = liveWatches()) {
        val store = WakeUpStore(context)
        if (now >= alarm || smartOff(store, alarm) || store.planned != alarm) return
        val d = decide(context, alarm, now, live)
        if (d !is AtTime.Up) return
        store.smartOff = alarm
        AppLog.log(LogSource.App, "Wake-up: only the watch's smart alarm of ${clock(context, alarm)} is taken back at ${clock(context, now)}: ${d.why}; the alarm decides at its time")
        holdForWrite(context)
        SmartAlarmRunner.replanAsync(context, "proven up shortly before the alarm, the smart alarm taken back")
    }

    /** [look] for its alarm, off the main thread; [done] after it. */
    fun lookLater(context: Context, alarm: Instant, done: () -> Unit = {}) {
        val app = context.applicationContext
        upScope.launch {
            try { runCatching { look(app, alarm) }.onFailure { Timber.w(it, "Wake-up: look failed") } } finally { done() }
        }
    }

    /** How long the CPU is held for the write that takes the watch's alarms back. */
    private const val WRITE_HOLD_MS = 60_000L
    const val CODE_FIRE = 41

    internal fun broadcast(context: Context, code: Int, action: String, alarm: Instant?, phone: Boolean = true): PendingIntent = PendingIntent.getBroadcast(
        context, code, Intent(context, WakeUpReceiver::class.java).setAction(action).putExtra(EXTRA_ALARM, alarm?.toEpochMilli() ?: 0L).putExtra(EXTRA_PHONE, phone),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** What the status bar's alarm icon opens: the Alarms page of the app. */
    internal fun show(context: Context): PendingIntent = WakeUpOpen.pending(context, 40)

    /**
     * The snooze's end, or the end of the question at the alarm's time ([at]; null: none). The alarm clock, else (exact alarms not allowed: it throws) the inexact
     * alarm, so a snooze always rings again: the backup alarm is off while snoozed.
     */
    internal fun setSnoozeAlarm(context: Context, at: Instant?, manager: AlarmManager? = context.getSystemService(AlarmManager::class.java)) {
        manager ?: return
        val pending = broadcast(context, 43, ACTION_TICK, null)
        if (at == null) { manager.cancel(pending); return }
        runCatching { manager.setAlarmClock(AlarmManager.AlarmClockInfo(at.toEpochMilli(), show(context)), pending) }
            .recoverCatching {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pending)
                AppLog.log(LogSource.App, "Wake-up: the next ring set as an inexact alarm (exact alarms not allowed), it may ring late")
            }
            .onFailure {
                Timber.w(it, "Wake-up: snooze alarm not set")
                AppLog.log(LogSource.App, "Wake-up: the next ring could not be set (${it.javaClass.simpleName})")
            }
    }

    /** The exact alarm for the [look] before [alarm]; null cancels it. */
    private fun lookAlarm(context: Context, alarm: Instant?) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = broadcast(context, 49, ACTION_LOOK, alarm)
        if (alarm == null) { manager.cancel(pending); return }
        val at = (alarm - LOOK_BEFORE).toEpochMilli()
        runCatching {
            setExactOrLate(context, manager, at, pending)
        }.onFailure { Timber.w(it, "Wake-up: look before the alarm not set") }
    }

    /** The exact job that writes the watch's alarms at [at] (null cancels it). */
    fun watchJob(context: Context, at: Instant?) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = broadcast(context, 48, ACTION_WATCH, null)
        if (at == null) { manager.cancel(pending); return }
        runCatching {
            setExactOrLate(context, manager, at.toEpochMilli(), pending)
        }.onFailure { Timber.w(it, "Wake-up: watch job not set") }
    }

    fun canSchedule(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    /**
     * The exact alarm, else the inexact one. [canSchedule] says yes too while the app is on Android's battery exception
     * list, where a paired watch puts it, so the answer can change before the alarm is set: Android then throws.
     * True: set exact.
     */
    internal fun setExactOrLate(context: Context, manager: AlarmManager, at: Long, pending: PendingIntent): Boolean {
        if (canSchedule(context)) try {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            return true
        } catch (e: SecurityException) {
            Timber.w(e, "Exact alarm refused, set inexact")
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        return false
    }

    internal class SchedulerPort(private val context: Context, private val manager: AlarmManager = context.getSystemService(AlarmManager::class.java)) : WakeUpScheduler.Port {
        override fun canSchedule() = canSchedule(context)
        override fun set(alarm: Instant, window: Instant?, phone: Boolean, exact: Boolean): Boolean {
            WakeUpNear.next = alarm
            val fire = broadcast(context, CODE_FIRE, ACTION_FIRE, alarm, phone)
            // Refused although it was allowed a moment ago: the alarm is set late rather than not at all, and never a crash.
            var asAsked = true
            LockedWakeUp.markInexact(context, alarm, false)
            // Without the exact alarm permission: the alarm clock when Android still takes it, else the inexact alarm.
            runCatching { manager.setAlarmClock(AlarmManager.AlarmClockInfo(alarm.toEpochMilli(), show(context)), fire) }
                .recoverCatching {
                    asAsked = false
                    manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarm.toEpochMilli(), fire)
                    LockedWakeUp.markInexact(context, alarm, true)
                    if (exact) AppLog.log(LogSource.App, "Wake-up: Android refused the exact alarm (${it.javaClass.simpleName}), the ${clock(context, alarm)} alarm is set inexact, it may ring late")
                }
                .onFailure {
                    Timber.w(it, "Wake-up: alarm not set")
                    AppLog.log(LogSource.App, "Wake-up: the ${clock(context, alarm)} alarm could not be set (${it.javaClass.simpleName})")
                }
            if (window == null) manager.cancel(broadcast(context, 42, ACTION_WINDOW, null))
            else runCatching { setExactOrLate(context, manager, window.toEpochMilli(), broadcast(context, 42, ACTION_WINDOW, alarm, phone)) }
                .onSuccess {
                    if (!it && exact) {
                        asAsked = false
                        AppLog.log(LogSource.App, "Wake-up: Android refused the exact alarm for the window before ${clock(context, alarm)}, it is set inexact and may open late")
                    }
                }
                .onFailure {
                    asAsked = false
                    Timber.w(it, "Wake-up: window alarm not set")
                    AppLog.log(LogSource.App, "Wake-up: the window before ${clock(context, alarm)} could not be set (${it.javaClass.simpleName})")
                }
            return exact && asAsked
        }
        override fun cancel() {
            WakeUpNear.next = null
            manager.cancel(broadcast(context, 41, ACTION_FIRE, null))
            manager.cancel(broadcast(context, 42, ACTION_WINDOW, null))
        }
    }

    /**
     * Plans the next wake-up on the phone, then the watch (written in the watch sync's own scope when connected). A
     * window that is open already opens now; one open for an alarm the settings no longer plan closes. Quick: preferences, the calendars and the alarm manager. [why]: what changed
     * (a calendar, the settings, the holiday, the start), for the watch's line in the App log; [watch] false: the caller
     * writes the watch itself. The watch check it asks for is left out when one just ran for the same plan.
     */
    fun replan(context: Context, now: ZonedDateTime = ZonedDateTime.now(), why: String = "no cause given", watch: Boolean = true): WakeUpScheduler.Result =
        synchronized(planLock) { replanLocked(context, now, why, watch) }

    /**
     * One planning at a time (main, the receivers and the half-hourly worker): one that read the last rung alarm before
     * it rang cannot set that alarm again after a newer planning set the next one.
     */
    private val planLock = Any()

    private fun replanLocked(context: Context, now: ZonedDateTime, why: String, watch: Boolean): WakeUpScheduler.Result {
        val app = context.applicationContext
        val c = controller(app)
        // While the service runs it owns the state (a heavy sleeper may ring for hours).
        if (!WakeUpService.running) expireStale(app, c)
        resume(app)
        notePassed(app, now.toInstant())
        val i = inputs(app, now)
        val watchKey = SmartAlarmRunner.watchKey(app)
        dropChanged(app, now, i, watchKey)
        ringOverdue(app, now, i, watchKey)
        val result = WakeUpScheduler(SchedulerPort(app)).replan(now, i.alarms, i.oneOffs, i.free, i.appts, WakeUpStore(app).wake().lastFired)
        val next = (result as? WakeUpScheduler.Result.Planned)?.next ?: (result as? WakeUpScheduler.Result.NotAllowed)?.next
        // The open window's alarm was turned off or moved: it closes, else its timer rings at the old time.
        val gone = (c.state.value as? WakeState.Early)?.alarm?.takeIf {
            it > now.toInstant() && WakePlanner.unplanned(it, WakeUpStore(app).plannedFrom(it), now.zone, watchKey, i.alarms, i.oneOffs, i.free, i.appts)
        }
        next?.let { WakeUpStore(app).markPlannedFrom(it.instant, PlannedFrom(now.zone.id, watchKey, it.alarmId)) }
        next?.let { WakeUpStore(app).markHeavy(it.instant, it.heavy); WakeUpStore(app).markAwakeCheck(it.instant, it.awakeCheck) }
        WakeUpStore(app).let { it.planned = WakeResults.keepPlanned(it.planned, next?.instant, it.wake().lastFired, now.toInstant(), late = it.planned?.let { p -> LockedWakeUp.lateFor(app, p) } ?: WakeUpMachine.STALE) }
        lookAlarm(app, next?.takeIf { !it.alsoWhenUp && it.instant - LOOK_BEFORE > now.toInstant() }?.instant)
        // "Up already?" is of the next alarm as it is set now, else it goes.
        if (WakeUpStore(app).skips().none { it.backOnAt == null && it.alarm == next?.instant }) WakeUpNotifications.cancelUpNotice(app)
        // A restart before the first unlock: the alarm is set and rung from this copy ([LockedWakeUp]).
        LockedWakeUp.save(app, bootCopy(result, WakeUpStore(app).load().lockedSound))
        // No exact alarms allowed: set anyway (it may be late), a notification until it is allowed.
        LateAlarmNotice.update(app, result is WakeUpScheduler.Result.NotAllowed)
        // Just after a restart or an update Android may refuse them for a few minutes only.
        if (result is WakeUpScheduler.Result.NotAllowed && ExactAgainWorker.soon(app)) ExactAgainWorker.enqueue(app)
        noteSkipped(app, now, i)
        val open = next?.takeIf { it.windowStart <= now.toInstant() && it.windowStart < it.instant }
            ?.let { WakeEvent.Window(it.instant, it.level == WakeLevel.WATCH_THEN_PHONE) }
        if (gone != null) main.post {
            // Closed without a morning's record, which readiness waits for: it may go now.
            if (c.handle(WakeEvent.Unplanned(gone, open)) is WakeState.Idle) io.github.excusemi.pulsesquared.insights.InsightsRunner.trigger(app)
        }
        else if (open != null) main.post { c.handle(open) }
        if (watch) SmartAlarmRunner.replanAsync(app, "the wake-up plan made again: $why", coalesce = true)
        // The evening before the alarm: is the watch connected ([EveningCheck]).
        io.github.excusemi.pulsesquared.services.EveningCheck.plan(app)
        // "Sleep left drops below": its crossings move with the alarm.
        io.github.excusemi.pulsesquared.sleepleft.SleepLeftRunner.plan(app, why)
        return result
    }

    /**
     * An alarm set inexact whose time passed and that Android still holds back: this planning puts the next alarm in its
     * place, so it rings now. Not one that rang or was stopped while locked, nor one the settings no longer plan.
     */
    private fun ringOverdue(app: Context, now: ZonedDateTime, i: Inputs, watchKey: String) {
        val store = WakeUpStore(app)
        val at = now.toInstant()
        val alarm = store.planned ?: return
        if (alarm > at || !LockedWakeUp.setInexact(app, alarm) || at > alarm + LockedWakeUp.lateFor(app, alarm)) return
        if (store.wake().lastFired.let { it != null && it >= alarm } || LockedWakeUp.rang(app) == alarm || LockedWakeUp.wasStopped(app, alarm)) return
        val from = store.plannedFrom(alarm)
        // Another time zone: the alarm follows the new local time, the old moment does not ring.
        if (from != null && from.zone != now.zone.id) return
        if (WakePlanner.unplanned(alarm, from, now.zone, watchKey, i.alarms, i.oneOffs, i.free, i.appts)) { store.planned = null; return }
        val phone = i.alarms.firstOrNull { it.id == from?.alarmId }?.level != WakeLevel.WATCH
        AppLog.log(LogSource.App, "Wake-up: the ${clock(app, alarm)} alarm was set inexact and is still to come, it goes off now")
        main.post { runCatching { WakeUpReceiver.deliver(app, WakeEvent.Fire(alarm, phone)) }.onFailure { Timber.w(it, "Wake-up: overdue alarm failed") } }
    }

    /**
     * The person changed an alarm that was seen up before, or turned on "Also when you're already up": what was known of
     * it goes, also the tap.
     */
    private fun dropChanged(app: Context, now: ZonedDateTime, i: Inputs, watchKey: String) {
        val store = WakeUpStore(app)
        val dropped = store.skips().filter {
            it.alarm > now.toInstant() && (store.alsoWhenUpFor(it.alarm) ||
                WakePlanner.unplanned(it.alarm, store.plannedFrom(it.alarm), now.zone, watchKey, i.alarms, i.oneOffs, i.free, i.appts))
        }
        if (dropped.isEmpty()) return
        store.changeSkips { it - dropped.toSet() }
    }

    /**
     * When the record of this morning's night was read ([AlarmSkip.nightReadAt]); null: not yet, or the wake-up is
     * known from the phone in use alone ([AlarmSkip.strongWake]), which no record completes. A quiet night that
     * ended by the phone's wake-up or by time alone is no proof of being up.
     */
    private fun nightOverAt(app: Context, now: ZonedDateTime, basis: String?): Instant? = if (!AlarmSkip.strongWake(basis)) null else runCatching {
        val key = nightWatch(app)
        val guard = io.github.excusemi.pulsesquared.utils.NightGuard
        val over = guard.over(key)
        val window = guard.current(watch = key)
        val local = now.toLocalDateTime()
        val start = if (over == null) guard.startOf(local, window) ?: guard.lastNight(local, window)?.first else guard.lastNight(over.end, window)?.first
        AlarmSkip.nightReadAt(over, io.github.excusemi.pulsesquared.hrsensor.HrSensor.nightReadAt(app, key), start, now.toLocalDate())?.atZone(now.zone)?.toInstant()
    }.getOrNull()

    /**
     * The watch whose night decides the morning ([AlarmSkip.nightWatch]): with several always-connected watches the one
     * worn last night, else the one shown.
     */
    private fun nightWatch(app: Context): String? {
        val shown = SmartAlarmRunner.watchKey(app).ifBlank { null }
        val keys = io.github.excusemi.pulsesquared.session.KeepConnected.kept.value.map { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) }
        if (keys.size < 2) return shown
        val reads = keys.associateWith { io.github.excusemi.pulsesquared.hrsensor.HrSensor.nightReadAt(app, it) }
        return AlarmSkip.nightWatch(shown, reads, java.time.LocalDateTime.now())
    }

    /**
     * What the phone says of your sleep: [asleep] since (null: awake or not known), also when the night's logic takes it
     * for the morning after ([io.github.excusemi.pulsesquared.utils.NightGuard.phoneAsleepNotNight]): asleep, for
     * whatever reason, never counts as up. [woke]: when it saw you wake last, by [basis] (null: not known).
     */
    private class PhoneSleep(val asleep: Instant? = null, val woke: Instant? = null, val basis: String? = null)

    private fun phoneSleep(): PhoneSleep = runCatching {
        val sleep = EventKind.SLEEP_STARTED
        val asleep = if (io.github.excusemi.pulsesquared.phoneevents.SleepKeep.asleepNow() == true)
            (io.github.excusemi.pulsesquared.phoneevents.PhoneFacts.latest(sleep)?.takeIf { it.kind == sleep }?.createdAt
                ?: io.github.excusemi.pulsesquared.phoneevents.SleepKeep.saved()?.at)?.let(Instant::ofEpochMilli)
        else null
        val night = io.github.excusemi.pulsesquared.utils.QuietNight
        PhoneSleep(asleep, night.wokeAt()?.let(Instant::ofEpochMilli), night.wokeBasis())
    }.getOrDefault(PhoneSleep())

    /** Whether you are up for the morning now ([AlarmSkip.up], or you said so by the tap): readiness need not wait for a later alarm then. */
    fun upNow(context: Context, now: Instant = Instant.now()): Boolean = upSince(context, now) != null || AlarmSkip.ahead(WakeUpStore(context).skips(), now)

    /** When the phone saw you wake, when you are up for the morning now ([AlarmSkip.up]); null: not up. */
    fun upSince(context: Context, now: Instant = Instant.now()): Instant? {
        val app = context.applicationContext
        val sleep = phoneSleep()
        val zone = ZoneId.systemDefault()
        return sleep.woke.takeIf { AlarmSkip.up(now, nightOverAt(app, now.atZone(zone), sleep.basis), sleep.woke, sleep.asleep, zone, upActiveAt()) }
    }

    /**
     * The morning's alarm when you are up already ([AlarmSkip]): the phone offers to skip it, and seen
     * asleep again you are no longer up for it. Run at each sleep event, after a health read and
     * every 2 minutes while the app runs.
     */
    fun checkUp(context: Context, now: ZonedDateTime = ZonedDateTime.now()) = synchronized(upLock) { checkUpLocked(context, now) }

    /** One [checkUp] or [skip] at a time (the events, the 2 min loop and the tap). */
    private val upLock = Any()

    private fun checkUpLocked(context: Context, now: ZonedDateTime) {
        val app = context.applicationContext
        val store = WakeUpStore(app)
        val i = inputs(app, now)
        if (i.alarms.none { it.on }) return
        val next = WakePlanner.next(now, i.alarms, i.oneOffs, i.free, i.appts, store.wake().lastFired)
        val sleep = phoneSleep()
        val step = AlarmSkip.step(now.toInstant(), next, store.skips(), nightOverAt(app, now, sleep.basis), sleep.woke, sleep.asleep, now.zone, upActiveAt())
        if (step is SkipStep.Likely) likelyUp(app, step.alarm, step.upAt, "the night read or active since", now.toInstant())
        if (step !is SkipStep.BackOn) return
        val tapped = step.alarm in store.skipped()
        store.changeSkips { AlarmSkip.apply(it, step, now.toInstant()) }
        WakeUpNotifications.cancelUpNotice(app)
        AppLog.log(LogSource.App, "Wake-up: no longer up before the ${clock(app, step.alarm)} alarm: asleep again at ${clock(app, step.asleepAt)}" +
            if (tapped) ", the watch's smart alarm comes back" else "")
        if (tapped) {
            holdForWrite(app)
            SmartAlarmRunner.replanAsync(app, "asleep again after the skip")
        }
        // Another alarm of this morning too.
        checkUpLocked(app, now)
    }

    /** Likely up before [alarm] since [up] ([why]): kept for its time, and the phone offers once to skip it. It still rings. */
    internal fun likelyUp(context: Context, alarm: Instant, up: Instant, why: String, now: Instant = Instant.now()) {
        val app = context.applicationContext
        val store = WakeUpStore(app)
        if (now >= alarm || store.alsoWhenUpFor(alarm)) return
        var new = false
        store.changeSkips { old -> AlarmSkip.apply(old, SkipStep.Likely(alarm, up), now).also { l -> new = l.any { it.likely && it.alarm == alarm } && old.none { it.likely && it.alarm == alarm } } }
        if (!new) return
        AppLog.log(LogSource.App, "Wake-up: likely up since ${clock(app, up)} before the ${clock(app, alarm)} alarm ($why): it still rings, the phone offers to skip it")
        WakeUpNotifications.upNotice(app, alarm, java.time.Duration.between(now, alarm).toMillis())
    }

    /** [skip] for the notification's tap, off the main thread; [done] after it. */
    fun skipLater(context: Context, alarm: Instant, done: () -> Unit = {}) {
        val app = context.applicationContext
        upScope.launch {
            try { runCatching { skip(app, alarm) }.onFailure { Timber.w(it, "Wake-up: skip failed") } } finally { done() }
        }
    }

    /**
     * "I'm up, skip": the watch's smart alarm goes, and at its time [alarm] stays quiet when you still walk, else asks
     * once ([AlarmTime]); its backup on the watch stays until then. Only before its time and while it is still marked
     * likely up.
     */
    fun skip(context: Context, alarm: Instant, now: Instant = Instant.now()) = synchronized(upLock) {
        val app = context.applicationContext
        val store = WakeUpStore(app)
        val skipped = now < alarm && alarm in AlarmSkip.skipped(store.changeSkips { AlarmSkip.tap(it, alarm, now) })
        if (!skipped) {
            WakeUpNotifications.cancelUpNotice(app)
            AppLog.log(LogSource.App, "Wake-up: \"I'm up, skip\" for ${clock(app, alarm)} came too late or that alarm changed: nothing skipped")
            return@synchronized
        }
        AppLog.log(LogSource.App, "Wake-up: \"I'm up, skip\" tapped for the ${clock(app, alarm)} alarm at ${clock(app, now)}: only the watch's smart alarm is taken back, " +
            "at its time the alarm stays quiet if you walk around, else it asks")
        // The sleep state agrees, so only a new asleep counts.
        runCatching { io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.awake.proven("tapped \"I'm up, skip\"", now.toEpochMilli()) }
        WakeUpNotifications.upNotice(app, alarm, java.time.Duration.between(now, alarm).toMillis(), tapped = true)
        holdForWrite(app)
        SmartAlarmRunner.replanAsync(app, "the alarm skipped by a tap")
        // You are up: readiness may go now.
        io.github.excusemi.pulsesquared.insights.InsightsRunner.trigger(app)
    }

    /** After a boot, an app update or a new time: the plan, and the offer to skip, which a boot clears. */
    fun restore(context: Context, why: String) {
        replan(context, why = why)
        val now = Instant.now()
        val store = WakeUpStore(context)
        store.skips().firstOrNull { it.likely && it.alarm > now && it.alarm == store.planned }
            ?.let { WakeUpNotifications.upNotice(context, it.alarm, java.time.Duration.between(now, it.alarm).toMillis()) }
    }

    /** The last activity that proves you up ([io.github.excusemi.pulsesquared.phoneevents.AwakeSigns.upActiveMs]). */
    private fun upActiveAt(): Instant? = runCatching { io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.awake.upActiveMs?.let(Instant::ofEpochMilli) }.getOrNull()

    private val upScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    @Volatile private var upStarted = false

    /** At the app's start: [checkUp] at each sleep event and health read, and every 2 minutes. */
    fun installUpCheck(context: Context) {
        val app = context.applicationContext
        if (upStarted) return
        upStarted = true
        upScope.launch {
            Events.live.collect { e ->
                if (e.kind == EventKind.WATCH_HEALTH_READ_DONE) runCatching { keepSteps(app, e) }.onFailure { Timber.w(it, "Wake-up: steps not kept") }
                if (e.kind == EventKind.SLEEP_STARTED || e.kind == EventKind.SLEEP_STOPPED || e.kind == EventKind.WATCH_HEALTH_READ_DONE)
                    runCatching { checkUp(app) }.onFailure { Timber.w(it, "Wake-up: up check failed") }
                // Up after the night: readiness may go now.
                if (e.kind == EventKind.SLEEP_STOPPED) io.github.excusemi.pulsesquared.insights.InsightsRunner.trigger(app)
            }
        }
        upScope.launch {
            while (true) {
                kotlinx.coroutines.delay(2 * 60_000L)
                runCatching { checkUp(app) }.onFailure { Timber.w(it, "Wake-up: up check failed") }
            }
        }
    }

    /** A health read's new steps, for the decision at the alarm's time ([AlarmTime]). */
    private fun keepSteps(app: Context, e: io.github.excusemi.pulsesquared.events.Event) {
        val added = (e.fields[EventText.STEPS_ADDED]?.value as? Number)?.toInt() ?: 0
        WakeUpStore(app).addWatchSteps(WatchSteps(Instant.ofEpochMilli(e.createdAt), added, e.watch ?: return))
    }

    /** What [LockedWakeUp] keeps of a planning: the next wake-up, or nothing. Pure. */
    fun bootCopy(result: WakeUpScheduler.Result, sound: String?): BootCopy? = when (result) {
        is WakeUpScheduler.Result.Planned -> result.next.let { BootCopy(it.instant, it.alarmId, it.level, sound) }
        is WakeUpScheduler.Result.NotAllowed -> result.next.let { BootCopy(it.instant, it.alarmId, it.level, sound) }
        WakeUpScheduler.Result.Off -> null
    }

    /** The calendars opened or changed: plans again, only when an on alarm follows the first appointment. */
    fun replanForCalendars(context: Context) {
        val app = context.applicationContext
        if (WakeUpStore(app).alarms().none { it.on && it.appointment != null }) return
        main.post { runCatching { replan(app, why = "a calendar changed") }.onFailure { Timber.w(it, "Wake-up: planning after the calendars failed") } }
    }

    private class AndroidPort(private val context: Context) : WakeUpController.Port {
        private val manager get() = context.getSystemService(AlarmManager::class.java)
        override fun keepRunning() { WakeUpService.ensure(context) }

        override fun readsOften(on: Boolean) { io.github.excusemi.pulsesquared.ui.health.WakeWindowReads.active = on }

        override fun snoozeAlarm(at: Instant?) = setSnoozeAlarm(context, at)

        override fun backupAlarm(at: Instant?) {
            val pending = broadcast(context, 44, ACTION_TICK, null)
            if (at == null) manager.cancel(pending)
            else runCatching {
                setExactOrLate(context, manager, at.toEpochMilli(), pending)
            }.onFailure { Timber.w(it, "Wake-up: backup alarm not set") }
        }

        override fun record(r: WakeUpRecord) {
            WakeUpStore(context).record(r)
            // The alarm's one result line; the morning's steps are noted before its record.
            val morning = runCatching { WakeUpStore(context).mornings().firstOrNull { it.alarm.toEpochMilli() == r.alarm.toEpochMilli() } }.getOrNull()
            AppLog.log(LogSource.App, "Wake-up result: " + WakeResults.line(clock(context, r.alarm), morning, r.up?.let { clock(context, it) }))
            // The morning's wake-up is done (also turned off without a sign of being up): readiness may go now.
            io.github.excusemi.pulsesquared.insights.InsightsRunner.trigger(context)
            val text = recordLine(context, r)
            // Logged when the morning is done (the check after the alarm ended), not when you were first seen up: a summary.
            val log = "Wake-up: morning summary, " + runCatching { recordLine(io.github.excusemi.pulsesquared.i18n.AppLanguage.english(context), r) }.getOrDefault(text)
                .replaceFirstChar { it.lowercase() }
            Events.emit(EventKind.PLUGIN_STATUS_CHANGED, Actor.app(), mapOf(EventText.MESSAGE to EventField(text), EventText.LOG to EventField(log)))
        }

        override fun morning(alarm: Instant, steps: List<MorningStep>) { note(context, alarm, steps) }

        override fun capped(alarm: Instant) {
            AppLog.log(LogSource.App, "Wake-up: rang for 10 min without proof, stopped")
            WakeUpNotifications.info(context, context.getString(R.string.wakeup_capped_title), context.getString(R.string.wakeup_capped_text, clock(context, alarm)), leftover = true)
        }

        override fun missed(alarm: Instant) {
            AppLog.log(LogSource.App, "Wake-up: alarm came too late, not rung")
            // One result per alarm: found at a start as never gone off, its result line and notice are out already.
            val morning = runCatching { WakeUpStore(context).mornings().firstOrNull { it.alarm.toEpochMilli() == alarm.toEpochMilli() } }.getOrNull()
            if (WakeResults.resultNoted(morning)) return
            AppLog.log(LogSource.App, "Wake-up result: ${clock(context, alarm)} alarm, missed: it came too late (the phone was off or asleep)")
            WakeUpNotifications.info(context, context.getString(R.string.wakeup_missed_title), context.getString(R.string.wakeup_missed_text, clock(context, alarm)), leftover = true)
        }

        override fun replan() {
            // The alarm's time came: too late to skip it.
            WakeUpNotifications.cancelUpNotice(context)
            main.post { runCatching { replan(context, why = "a wake-up went off") }.onFailure { Timber.w(it, "Wake-up: planning failed") } }
        }

        override fun log(line: ((Instant) -> String) -> String?) {
            line { clock(context, it) }?.let { AppLog.log(LogSource.App, it) }
        }

        override fun transition(t: WakeTransition, alarm: Instant, how: String) {
            val kind = when (t) {
                WakeTransition.ALARM_STOPPED -> EventKind.WAKEUP_ALARM_STOPPED
                WakeTransition.AWAKE_CHECK_CONFIRMED -> EventKind.AWAKE_CHECK_CONFIRMED
                WakeTransition.AWAKE_CHECK_MISSED -> EventKind.AWAKE_CHECK_MISSED
            }
            val at = alarm.atZone(ZoneId.systemDefault())
            val fields = buildMap {
                put("alarm", EventField("%02d:%02d".format(java.util.Locale.ROOT, at.hour, at.minute)))
                if (t == WakeTransition.ALARM_STOPPED) put("how", EventField(how))
            }
            AppLog.log(LogSource.App, "Wake-up: ${t.name.lowercase().replace('_', ' ')} for ${clock(context, alarm)} ($how), an event for Automations")
            runCatching { Events.emit(kind, Actor.app(), fields) }
        }

        override fun proven(alarm: Instant, why: String) {
            runCatching { io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.awake.proven(why, System.currentTimeMillis()) }
        }

        override fun likelyUp(alarm: Instant, up: Instant, why: String) {
            runCatching { likelyUp(context, alarm, up, why) }.onFailure { Timber.w(it, "Wake-up: likely up not kept") }
        }

        override fun awake(alarm: Instant) {
            WakeUpStore(context).awake = alarm
            AppLog.log(LogSource.App, "Wake-up: awake for ${clock(context, alarm)}, the watch's backup is taken back")
            // The service may stop now: the CPU stays on until the write, else the watch's backup rings 3 min after the alarm.
            holdForWrite(context)
            SmartAlarmRunner.replanAsync(context, "awake, the backup taken back")
        }
    }

    /** Adds [steps] to the record of the morning of [alarm]; never fails the alarm. */
    fun note(context: Context, alarm: Instant, steps: List<MorningStep>) {
        runCatching { WakeUpStore(context).addMorning(alarm, steps) }.onFailure { Timber.w(it, "Wake-up: morning not recorded") }
    }

    fun note(context: Context, alarm: Instant?, what: MorningWhat) { if (alarm != null) note(context, alarm, listOf(MorningStep(Instant.now(), what))) }

    /**
     * The alarm set last whose time passed without the full alarm firing: rung while the phone was locked, else missed
     * (the phone was off, or the app was stopped). Noted once, with its result line; a missed one is told.
     */
    private fun notePassed(app: Context, now: Instant) = runCatching {
        val store = WakeUpStore(app)
        val alarm = WakeResults.passed(store.planned, store.wake().lastFired, now, late = store.planned?.let { LockedWakeUp.lateFor(app, it) } ?: WakeUpMachine.STALE) ?: return@runCatching
        store.planned = null
        if (LockedWakeUp.rang(app) == alarm) {
            store.addMorning(alarm, listOf(MorningStep(alarm, MorningWhat.RANG)), now)
            AppLog.log(LogSource.App, "Wake-up result: ${clock(app, alarm)} alarm, rang on phone (while locked after a restart)")
            return@runCatching
        }
        // One result per alarm: a late fire that told "came too late" has it already (its lastFired normally keeps
        // [WakeResults.passed] from finding it at all; this holds when that was not kept).
        if (WakeResults.lateNoted(store.mornings(now).firstOrNull { it.alarm.toEpochMilli() == alarm.toEpochMilli() })) return@runCatching
        store.addMorning(alarm, listOf(MorningStep(alarm, MorningWhat.NOT_FIRED)), now)
        AppLog.log(LogSource.App, "Wake-up result: ${clock(app, alarm)} alarm, missed: it never went off (the phone was off or the app was stopped), found at the next start")
        WakeUpNotifications.info(app, app.getString(R.string.wakeup_missed_title), app.getString(R.string.wakeup_missed_text, clock(app, alarm)), leftover = true)
    }.onFailure { Timber.w(it, "Wake-up: passed alarm not checked") }

    /** The mornings of yesterday and today a free day kept quiet, once their time passed ([Mornings.skipped]). */
    private fun noteSkipped(context: Context, now: ZonedDateTime, i: Inputs) = runCatching {
        val store = WakeUpStore(context)
        Mornings.skipped(now, i.alarms, i.free, store.mornings(now.toInstant())).forEach { store.addMorning(it.at, listOf(it), now.toInstant()) }
    }.onFailure { Timber.w(it, "Wake-up: skipped mornings not recorded") }

    fun clock(context: Context, at: Instant, zone: ZoneId = ZoneId.systemDefault()): String {
        val t = at.atZone(zone)
        return ClockText.time(t.hour, t.minute, io.github.excusemi.pulsesquared.utils.AppClock.hour24(context))
    }

    /** "Up at 06:52 (alarm 06:45)" for Recent and the Alarms page. */
    fun recordLine(context: Context, r: WakeUpRecord): String =
        r.up?.let { context.getString(R.string.wakeup_history_line, clock(context, it), clock(context, r.alarm)) }
            ?: context.getString(R.string.wakeup_history_none, clock(context, r.alarm))
}
