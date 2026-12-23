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
    /** A skipped alarm's look whether you are asleep again ([AlarmSkip.recheckAt]): the 2 min loop stops in Doze. */
    const val ACTION_UP_CHECK = "io.github.excusemi.pulsesquared.WAKE_UP_UP_CHECK"
    const val EXTRA_ALARM = "alarm"
    /** The alarm is "Watch, then phone". */
    const val EXTRA_PHONE = "phone"

    @Volatile private var shared: WakeUpController? = null
    private val main by lazy { Handler(Looper.getMainLooper()) }

    fun controller(context: Context): WakeUpController = shared ?: synchronized(this) {
        shared ?: run {
            val app = context.applicationContext
            val store = WakeUpStore(app)
            WakeUpController(AndroidPort(app), object : WakeUpController.Memory {
                override fun load() = store.wake()
                override fun save(w: Wake) = store.saveWake(w)
            }, machine = { machine(app) }).also {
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

    /** The timed events of the calendars shared with plugins, from yesterday on for [days] days; empty without them. */
    fun appointments(now: ZonedDateTime, days: Long = WakePlanner.DAYS + 1L): List<Appointment> = runCatching {
        val cal = io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin.appCalendars ?: return emptyList()
        val from = now.toLocalDate().minusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
        cal.events(from, from + (days + 1) * 86_400_000L).filter { !it.allDay }.map { Appointment(it.calendarId, Instant.ofEpochMilli(it.start)) }
    }.getOrDefault(emptyList())

    /** Everything the planner needs now. */
    class Inputs(val alarms: List<WakeAlarm>, val oneOffs: List<OneOff>, val free: io.github.excusemi.pulsesquared.smartalarm.FreeDays, val appts: List<Appointment>)

    fun inputs(context: Context, now: ZonedDateTime = ZonedDateTime.now()): Inputs {
        val alarms = alarms(context)
        val appts = if (alarms.any { it.on && it.appointment != null }) appointments(now) else emptyList()
        return Inputs(alarms, WakeUpStore(context).oneOffs(now.toLocalDate()), SmartAlarmRunner.freeNow(context, now.toLocalDate()), appts)
    }

    /** What the scheduler plans from at [now], with the wake-up that rang last and the skipped ones ([replan] reads the same). */
    fun plan(context: Context, now: ZonedDateTime): NextWakeChange.Plan {
        val i = inputs(context, now)
        val store = WakeUpStore(context)
        return NextWakeChange.Plan(i.alarms, i.oneOffs, i.free, i.appts, store.wake().lastFired, store.skipped())
    }

    /**
     * Whether a watch takes the wake-up now: any connected always-connected watch with its wake-up buzz on (each of
     * them buzzes, [WatchWakeUpBuzz]).
     */
    fun watchReachable(context: Context): Boolean =
        io.github.excusemi.pulsesquared.watch.PerWatch.anyLiveWith(context, "wake_up_buzz")

    private fun machine(context: Context): WakeUpMachine {
        val s = WakeUpStore(context).load()
        // Every alarm starts on the watch: a sign of waking in its window means you are up.
        val store = WakeUpStore(context)
        val alarm = store.wake().state.alarm
        return WakeUpMachine(s.snoozes, watchFirst = true, heavySleeper = store.heavyFor(alarm), watchConnected = watchReachable(context),
            awakeCheck = store.awakeCheckFor(alarm), phoneAfter = s.phoneAfter) {
            WakeUpProof.choose(
                s.proof, s.steps, s.watchPresses,
                canSteps = canCountSteps(context),
                canUpright = context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null,
                watchConnected = watchReachable(context),
            )
        }
    }

    const val CODE_FIRE = 41

    internal fun broadcast(context: Context, code: Int, action: String, alarm: Instant?, phone: Boolean = true): PendingIntent = PendingIntent.getBroadcast(
        context, code, Intent(context, WakeUpReceiver::class.java).setAction(action).putExtra(EXTRA_ALARM, alarm?.toEpochMilli() ?: 0L).putExtra(EXTRA_PHONE, phone),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** What the status bar's alarm icon opens: the Alarms page of the app. */
    internal fun show(context: Context): PendingIntent = WakeUpOpen.pending(context, 40)

    /**
     * The snooze's end ([at]; null: none). The alarm clock, else (exact alarms not allowed: it throws) the inexact
     * alarm, so a snooze always rings again: the backup alarm is off while snoozed.
     */
    internal fun setSnoozeAlarm(context: Context, at: Instant?, manager: AlarmManager? = context.getSystemService(AlarmManager::class.java)) {
        manager ?: return
        val pending = broadcast(context, 43, ACTION_TICK, null)
        if (at == null) { manager.cancel(pending); return }
        runCatching { manager.setAlarmClock(AlarmManager.AlarmClockInfo(at.toEpochMilli(), show(context)), pending) }
            .recoverCatching {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pending)
                AppLog.log(LogSource.App, "Wake-up: the snooze's end set as an inexact alarm (exact alarms not allowed), it may ring late")
            }
            .onFailure {
                Timber.w(it, "Wake-up: snooze alarm not set")
                AppLog.log(LogSource.App, "Wake-up: the snooze's end could not be set (${it.javaClass.simpleName})")
            }
    }

    /** The alarm that runs [checkUp] at [at] (null cancels it), so a skipped alarm comes back on while the phone sleeps. */
    fun upCheckAlarm(context: Context, at: Instant?) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = broadcast(context, 49, ACTION_UP_CHECK, null)
        if (at == null) { manager.cancel(pending); return }
        runCatching {
            if (canSchedule(context)) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pending)
            else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pending)
        }.onFailure { Timber.w(it, "Wake-up: up check alarm not set") }
    }

    /** The exact job that writes the watch's alarms at [at] (null cancels it). */
    fun watchJob(context: Context, at: Instant?) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = broadcast(context, 48, ACTION_WATCH, null)
        if (at == null) { manager.cancel(pending); return }
        runCatching {
            if (canSchedule(context)) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pending)
            else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pending)
        }.onFailure { Timber.w(it, "Wake-up: watch job not set") }
    }

    fun canSchedule(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private class SchedulerPort(private val context: Context) : WakeUpScheduler.Port {
        private val manager get() = context.getSystemService(AlarmManager::class.java)
        override fun canSchedule() = canSchedule(context)
        override fun set(alarm: Instant, window: Instant?, phone: Boolean, exact: Boolean) {
            val fire = broadcast(context, CODE_FIRE, ACTION_FIRE, alarm, phone)
            // Without the exact alarm permission: the alarm clock when Android still takes it, else the inexact alarm.
            runCatching { manager.setAlarmClock(AlarmManager.AlarmClockInfo(alarm.toEpochMilli(), show(context)), fire) }
                .onFailure {
                    if (exact) throw it
                    manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarm.toEpochMilli(), fire)
                }
            val open = window?.let { broadcast(context, 42, ACTION_WINDOW, alarm, phone) }
            when {
                open == null -> manager.cancel(broadcast(context, 42, ACTION_WINDOW, null))
                exact -> manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, window.toEpochMilli(), open)
                else -> manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, window.toEpochMilli(), open)
            }
        }
        override fun cancel() {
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
        val result = WakeUpScheduler(SchedulerPort(app)).replan(now, i.alarms, i.oneOffs, i.free, i.appts, WakeUpStore(app).wake().lastFired, WakeUpStore(app).skipped())
        val next = (result as? WakeUpScheduler.Result.Planned)?.next ?: (result as? WakeUpScheduler.Result.NotAllowed)?.next
        // The open window's alarm was turned off or moved: it closes, else its timer rings at the old time.
        val watchKey = SmartAlarmRunner.watchKey(app)
        val gone = (c.state.value as? WakeState.Early)?.alarm?.takeIf {
            it > now.toInstant() && WakePlanner.unplanned(it, WakeUpStore(app).plannedFrom(it), now.zone, watchKey, i.alarms, i.oneOffs, i.free, i.appts)
        }
        next?.let { WakeUpStore(app).markPlannedFrom(it.instant, PlannedFrom(now.zone.id, watchKey, it.alarmId)) }
        next?.let { WakeUpStore(app).markHeavy(it.instant, it.heavy); WakeUpStore(app).markAwakeCheck(it.instant, it.awakeCheck) }
        WakeUpStore(app).let { it.planned = WakeResults.keepPlanned(it.planned, next?.instant, it.wake().lastFired, now.toInstant()) }
        // A restart before the first unlock: the alarm is set and rung from this copy ([LockedWakeUp]).
        LockedWakeUp.save(app, bootCopy(result, WakeUpStore(app).load().lockedSound))
        // No exact alarms allowed: set anyway (it may be late), a notification until it is allowed.
        LateAlarmNotice.update(app, result is WakeUpScheduler.Result.NotAllowed)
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

    /** Whether you are up for the morning now ([AlarmSkip.up]): readiness need not wait for a later alarm then. */
    fun upNow(context: Context, now: Instant = Instant.now()): Boolean = upSince(context, now) != null

    /** When the phone saw you wake, when you are up for the morning now ([AlarmSkip.up]); null: not up. */
    fun upSince(context: Context, now: Instant = Instant.now()): Instant? {
        val app = context.applicationContext
        val sleep = phoneSleep()
        val zone = ZoneId.systemDefault()
        return sleep.woke.takeIf { AlarmSkip.up(now, nightOverAt(app, now.atZone(zone), sleep.basis), sleep.woke, sleep.asleep, zone, upActiveAt()) }
    }

    /**
     * [upSince] for the open window of [alarm]. Null for an alarm that came back on since you were asleep again: what
     * proved you up before that asleep is no proof after it, so it rings unless the window sees its own signs.
     */
    fun upInWindow(context: Context, alarm: Instant, now: Instant = Instant.now()): Instant? =
        if (WakeUpStore(context).skips().any { it.alarm == alarm && !it.skipped }) null else upSince(context, now)

    /**
     * The morning's alarm when you are up already ([AlarmSkip]): skipped before its window, or back on when you were
     * asleep again. Plans the phone and the watch again on a change. Run at each sleep event, after a health read and
     * every 2 minutes while the app runs.
     */
    fun checkUp(context: Context, now: ZonedDateTime = ZonedDateTime.now()) = synchronized(upLock) { checkUpLocked(context, now) }

    /** One [checkUp] at a time (the events, the 2 min loop and the alarm): no skip or back on said twice. */
    private val upLock = Any()

    /** [checkUp] for the up check alarm: off the main thread, on the scope of the other callers; [done] after it. */
    fun checkUpLater(context: Context, done: () -> Unit = {}) {
        val app = context.applicationContext
        upScope.launch {
            try { runCatching { checkUp(app) }.onFailure { Timber.w(it, "Wake-up: up check failed") } } finally { done() }
        }
    }

    private fun checkUpLocked(context: Context, now: ZonedDateTime) {
        val app = context.applicationContext
        val store = WakeUpStore(app)
        val i = inputs(app, now)
        if (i.alarms.none { it.on }) return
        val marks = store.skips()
        val next = WakePlanner.next(now, i.alarms, i.oneOffs, i.free, i.appts, store.wake().lastFired, AlarmSkip.skipped(marks))
        val sleep = phoneSleep()
        val step = AlarmSkip.step(now.toInstant(), next, marks, nightOverAt(app, now, sleep.basis), sleep.woke, sleep.asleep, now.zone, activeAt(), upActiveAt())
        val kept = AlarmSkip.apply(marks, step, now.toInstant())
        if (kept != marks) store.saveSkips(kept)
        // A skipped alarm while you lie asleep again: looked at again once asleep long enough, also in Doze.
        upCheckAlarm(app, if (step is SkipStep.None) AlarmSkip.recheckAt(now.toInstant(), kept, sleep.asleep) else null)
        val line = when (step) {
            is SkipStep.Skip -> "Alarm of ${clock(app, step.alarm)} skipped: you were up at ${clock(app, step.upAt)}" to
                app.getString(R.string.wakeup_skip_line, clock(app, step.alarm), clock(app, step.upAt))
            is SkipStep.BackOn -> "Alarm of ${clock(app, step.alarm)} back on: asleep again at ${clock(app, step.asleepAt)}" to
                app.getString(R.string.wakeup_back_on_line, clock(app, step.alarm), clock(app, step.asleepAt))
            SkipStep.None -> return
        }
        AppLog.log(LogSource.App, "Wake-up: ${line.first}; told")
        when (step) {
            is SkipStep.Skip -> WakeUpNotifications.info(app, app.getString(R.string.wakeup_up_in_window_title, clock(app, step.alarm)),
                app.getString(R.string.wakeup_up_in_window_text, clock(app, step.upAt)))
            is SkipStep.BackOn -> WakeUpNotifications.info(app, line.second, app.getString(R.string.wakeup_back_on_text))
            SkipStep.None -> Unit
        }
        runCatching { Events.emit(EventKind.PLUGIN_STATUS_CHANGED, Actor.app(), mapOf(EventText.MESSAGE to EventField(line.second), EventText.LOG to EventField(""))) }
        // The phone's alarm and the watch's backup follow; the night is over by then, so the watch may be written.
        main.post { runCatching { replan(app, why = if (step is SkipStep.Skip) "up before the alarm" else "asleep again") }.onFailure { Timber.w(it, "Wake-up: planning after up or asleep again failed") } }
        // Up: readiness need not wait for this alarm.
        if (step is SkipStep.Skip) io.github.excusemi.pulsesquared.insights.InsightsRunner.trigger(app)
    }

    /** The last activity that proves you up ([io.github.excusemi.pulsesquared.phoneevents.AwakeSigns.upActiveMs]). */
    private fun upActiveAt(): Instant? = runCatching { io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.awake.upActiveMs?.let(Instant::ofEpochMilli) }.getOrNull()

    /** The last activity the phone saw (unlock, phone use, watch steps or button, moving). */
    private fun activeAt(): Instant? = runCatching { io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.awake.lastActiveMs?.let(Instant::ofEpochMilli) }.getOrNull()

    private val upScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    @Volatile private var upStarted = false

    /** At the app's start: [checkUp] at each sleep event and health read, and every 2 minutes. */
    fun installUpCheck(context: Context) {
        val app = context.applicationContext
        if (upStarted) return
        upStarted = true
        upScope.launch {
            Events.live.collect { e ->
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
                if (canSchedule(context)) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pending)
                else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pending)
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

        override fun replan() { main.post { runCatching { replan(context, why = "a wake-up went off") }.onFailure { Timber.w(it, "Wake-up: planning failed") } } }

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

        override fun upInWindow(alarm: Instant, up: Instant, why: String) {
            AppLog.log(LogSource.App, "Wake-up: up at ${clock(context, up)} in the window ($why), the alarm of ${clock(context, alarm)} will not ring; told")
            WakeUpNotifications.info(context, context.getString(R.string.wakeup_up_in_window_title, clock(context, alarm)),
                context.getString(R.string.wakeup_up_in_window_text, clock(context, up)))
        }

        override fun awake(alarm: Instant) {
            WakeUpStore(context).awake = alarm
            AppLog.log(LogSource.App, "Wake-up: awake for ${clock(context, alarm)}, the watch's backup is taken back")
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
        val alarm = WakeResults.passed(store.planned, store.wake().lastFired, now) ?: return@runCatching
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
