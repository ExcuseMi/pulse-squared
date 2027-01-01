package io.github.excusemi.pulsesquared.nightwindow

import io.github.excusemi.pulsesquared.log.StepReasons
import android.content.Context
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.utils.NightGuard
import java.time.LocalDateTime
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/**
 * Runs the automatic sleep hours ([AutoNightWindow]) for each connected watch that has them on: in the afternoon, once a
 * day, and before the night for an alarm set later; never in the quiet night. Every decision is one App log line.
 */
object AutoNightWindowRunner {
    const val REASON = "automatic night window"
    val ACTOR = Actor.app("Automatic night window")

    @Volatile var log: (String) -> Unit = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }

    private val quietSaid = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The writes tried today per watch (day, count): a link that keeps failing is not tried every 2 minutes all day. */
    private val writeTries = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Int>>()
    /** The reads today per watch (day, count) that gave no heart rate or quiet notifications setting, with no block yet. */
    private val readTries = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Int>>()

    /** The writes a day at most, the first one included. */
    const val WRITE_TRIES = 3

    /** How often the coming alarm is looked at after the day's run. */
    const val ALARM_CHECK_MS = 10 * 60_000L
    private val alarmChecked = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Only for tests. */
    internal fun resetForTest() { writeTries.clear(); readTries.clear(); quietSaid.clear(); alarmMoves.clear(); alarmChecked.clear() }

    private val _changed = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** Moves on when a switch, a day or a plan may have changed: the Sleep page reads them again. */
    val changed: kotlinx.coroutines.flow.StateFlow<Int> = _changed

    // One at a time, so two quick taps end as tapped; not the page's scope: a page left meanwhile never cuts a write short.
    private val taps = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1))

    /** One run at a time per watch: the tap's and the 2-minute check's. */
    private val locks = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()

    /** The switch tapped for [watch] (its key): kept, and when on its plan is made at once if it is due and the watch is connected. */
    fun turn(context: Context, watch: String, on: Boolean) {
        val app = context.applicationContext
        taps.launch {
            runCatching { turn(AutoNightWindow.Store.of(app), watch, on) { check(app, watch) } }
                .onFailure { timber.log.Timber.w(it, "Automatic night window: not checked") }
        }
    }

    /** [turn] with its [check] of the watch. */
    internal suspend fun turn(store: AutoNightWindow.Store, watch: String, on: Boolean, check: suspend () -> Unit) {
        store.setOn(watch, on)
        log("Automatic night window: turned ${if (on) "on" else "off"} by hand [$watch]")
        _changed.update { it + 1 }
        if (on) check()
    }

    /** What one run needs; the app's by default, a test's own. */
    interface Io {
        fun watchNights(): List<io.github.excusemi.pulsesquared.history.NightRow>
        fun phoneChanges(): List<Pair<Long, Boolean>>
        /** The wake-up alarms, one-off days, Free days and appointments, for the coming morning's alarm. */
        fun wake(): io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.Inputs
        /** The watch's hours and what decides the block's length ([AutoNightWindow.full]), by setting id. */
        suspend fun read(): Map<String, Any?>
        /** Writes [values] together (night start and end share 0x13: one write of it); the outcome by id. */
        suspend fun write(values: Map<String, String>): Map<String, WriteOutcome>
    }

    /** The times a day the block moves again after the day's run, for an alarm set later that is outside it. */
    const val ALARM_MOVES = 2

    /** The moves for a later alarm today per watch (day, count). */
    private val alarmMoves = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Int>>()

    /**
     * Whether the block of [watch] moves now for an alarm set after the day's run: it has one, the coming morning's
     * [alarm] is outside it, the night has not begun (before the block's start) and [ALARM_MOVES] is not used up.
     */
    internal fun alarmDue(store: AutoNightWindow.Store, watch: String, now: LocalDateTime, alarm: Int?): Boolean {
        val plan = store.plan(watch) ?: return false
        if (!store.on(watch) || !AutoNightWindow.alarmOutside(plan, alarm) || !now.isBefore(AutoNightWindow.startAfter(plan, now))) return false
        // Before noon the afternoon's run comes first; the night that runs is not touched.
        if (now.hour < 12) return false
        return (alarmMoves[watch]?.takeIf { it.first == now.toLocalDate().toString() }?.second ?: 0) < ALARM_MOVES
    }

    /**
     * One run for [watch] at [now]: where the block would go today, then whether it moves ([AutoNightWindow.move]) and
     * the writes of what is [AutoNightWindow.CHANGE_MIN] minutes or more off on the watch. Due once a day from the
     * afternoon, and again before the night for an alarm set later that is outside the block ([alarmDue]). True when
     * it ran (today is done); false when it is not due or the quiet night holds.
     */
    suspend fun run(store: AutoNightWindow.Store, watch: String, now: LocalDateTime, io: Io, quiet: String?): Boolean {
        if (!store.on(watch)) return false
        val daily = AutoNightWindow.due(now, store.day(watch))
        val w = if (daily) io.wake() else if (store.plan(watch) != null && now.hour >= 12) io.wake() else return false
        val today = now.toLocalDate()
        val alarm = AutoNightWindow.alarm(w.alarms, w.oneOffs, w.free, w.appts, today.plusDays(1))
        val forAlarm = !daily && alarmDue(store, watch, now, alarm)
        if (!daily && !forAlarm) return false
        if (quiet != null) {
            if (daily && quietSaid.put(watch, today.toString()) != today.toString())
                log("Automatic night window: not checked now, the quiet night holds; tried again later [$watch]")
            return false
        }
        val dayBefore = store.day(watch)
        if (daily) store.setDay(watch, today.toString())
        else alarmMoves[watch] = today.toString() to ((alarmMoves[watch]?.takeIf { it.first == today.toString() }?.second ?: 0) + 1)
        val onWatch = io.read()
        val before = store.plan(watch)
        val day = today.toString()
        // What decides the length was not read (a read that failed, a busy watch): the block keeps its length; with
        // no block yet this is not today's run, the next check reads again, at most [WRITE_TRIES] times a day.
        val full = AutoNightWindow.full(onWatch) ?: before?.full ?: run {
            val tried = readTries[watch]?.takeIf { it.first == day }?.second ?: 0
            readTries[watch] = day to tried + 1
            if (daily && tried + 1 < WRITE_TRIES) {
                store.restoreDay(watch, dayBefore)
                log("Automatic night window: not placed now, the heart rate or quiet notifications setting was not read; tried again at the next check [$watch]")
                return false
            }
            false
        }
        fun planOf(nights: List<AutoNightWindow.Night>, source: AutoNightWindow.Source) = AutoNightWindow.plan(nights, source, today, alarm, full)
        val fromWatch = AutoNightWindow.watchNights(io.watchNights(), today, AutoNightWindow.LOOK_BACK)
        val next = planOf(fromWatch, AutoNightWindow.Source.WATCH)
            ?: planOf(AutoNightWindow.phoneNights(io.phoneChanges(), now, days = AutoNightWindow.LOOK_BACK), AutoNightWindow.Source.PHONE)
        if (next == null) {
            // Too few nights now: a block in use stays as it is.
            if (before == null) log("Automatic night window: not set, fewer than ${AutoNightWindow.MIN_NIGHTS} nights known (watch ${fromWatch.size}) [$watch]")
            return true
        }
        val moved = AutoNightWindow.move(before, next, alarm)
        val plan = if (moved == null) AutoNightWindow.kept(before!!, next) else next.copy(moved = moved)
        store.setPlan(watch, plan)
        _changed.update { it + 1 }
        val why = plan.explain()
        val changes = AutoNightWindow.changes(onWatch, plan)
        if (changes.isEmpty()) {
            log("Automatic night window: ${if (moved == null) "kept, nothing moved more than ${AutoNightWindow.SHIFT_MIN} min" else "kept, the watch is within ${AutoNightWindow.CHANGE_MIN} min"}; $why [$watch]")
            return true
        }
        val done = ArrayList<String>()
        val failed = ArrayList<String>()
        // Turned off while this ran: nothing goes to the watch any more.
        if (!store.on(watch)) return true
        val outs = io.write(changes)
        for ((id, v) in changes) when (val out = outs[id] ?: WriteOutcome.Failed(StepReasons.NOT_WRITTEN)) {
            WriteOutcome.Done, WriteOutcome.Waiting -> done += "$id $v"
            is WriteOutcome.Failed -> failed += "$id $v (${out.reason})"
        }
        if (done.isNotEmpty()) log("Automatic night window: ${if (moved == null) "the block stays, set" else "set"} ${done.joinToString()}; $why [$watch]")
        // A write the link let down is not today's run: the next check (2 min) tries again, at most [WRITE_TRIES] times a day.
        val onLink = changes.keys.any { (outs[it] as? WriteOutcome.Failed)?.reason?.let(SettingReasons::onLink) == true }
        val tried = writeTries[watch]?.takeIf { it.first == day }?.second ?: 0
        val again = daily && onLink && tried + 1 < WRITE_TRIES
        writeTries[watch] = day to tried + 1
        if (again) store.restoreDay(watch, dayBefore)
        if (failed.isNotEmpty()) log("Automatic night window: not written ${failed.joinToString()}" + when {
            again -> "; tried again at the next check"
            onLink && daily -> "; $WRITE_TRIES tries today, tried again tomorrow"
            else -> ""
        } + " [$watch]")
        return !again
    }

    /** Every 2 minutes ([io.github.excusemi.pulsesquared.catalog.NightRefusals]' loop): each connected watch with it on. */
    suspend fun tick(context: Context) {
        val app = context.applicationContext
        io.github.excusemi.pulsesquared.watch.PerWatch.live().map(io.github.excusemi.pulsesquared.watch.WatchIds::of).forEach { check(app, it) }
    }

    /** The run of the watch [key], when it is on, due and connected. */
    private suspend fun check(app: Context, key: String) {
        val store = AutoNightWindow.Store.of(app)
        val address = io.github.excusemi.pulsesquared.watch.PerWatch.live().firstOrNull { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) == key } ?: return
        if (!store.on(key)) return
        if (!AutoNightWindow.due(LocalDateTime.now(), store.day(key))) {
            // After the day's run: a look at the coming alarm every [ALARM_CHECK_MS], from noon until the block starts.
            val now = LocalDateTime.now()
            val plan = store.plan(key) ?: return
            if (now.hour < 12 || !now.isBefore(AutoNightWindow.startAfter(plan, now))) return
            val at = System.currentTimeMillis()
            if (at - (alarmChecked[key] ?: 0L) < ALARM_CHECK_MS) return
            alarmChecked[key] = at
            val w = runCatching { io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.inputs(app) }.getOrNull() ?: return
            if (!alarmDue(store, key, now, AutoNightWindow.alarm(w.alarms, w.oneOffs, w.free, w.appts, now.toLocalDate().plusDays(1)))) return
        }
        locks.getOrPut(key) { kotlinx.coroutines.sync.Mutex() }.withLock {
            try { io.github.excusemi.pulsesquared.watch.PerWatch.onWatch(address) {
                val catalog = app.appEntry().catalog()
                val settings = (AutoNightWindow.IDS + AutoNightWindow.HEART + AutoNightWindow.QUIET_NOTIFICATIONS).mapNotNull { SettingsCatalog.find(it) }
                run(store, key, LocalDateTime.now(), object : Io {
                    override fun watchNights() = io.github.excusemi.pulsesquared.history.HistoryDb.forWatch(app, key).dao().allNights()
                    override fun wake() = io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.inputs(app).let { i ->
                        // The Free days' weekend of this watch.
                        io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.Inputs(i.alarms, i.oneOffs,
                            i.free.copy(weekend = io.github.excusemi.pulsesquared.watch.AppStores.phoneNotifications(app).weekend(key)), i.appts)
                    }
                    override fun phoneChanges() = io.github.excusemi.pulsesquared.events.Events.events.value
                        .filter { it.kind == EventKind.SLEEP_STARTED || it.kind == EventKind.SLEEP_STOPPED }
                        .map { it.createdAt to (it.kind == EventKind.SLEEP_STARTED) }
                    override suspend fun read() = catalog.read(settings)
                    override suspend fun write(values: Map<String, String>): Map<String, WriteOutcome> {
                        val known = values.mapNotNull { (id, v) -> SettingsCatalog.find(id)?.let { it to (v as Any) } }
                        return values.keys.associateWith { WriteOutcome.Failed(StepReasons.unknownSetting(it)) } + catalog.writeAllForApp(known, ACTOR, REASON)
                    }
                }, NightGuard.holdsNow(key))
            } } finally { _changed.update { it + 1 } }
        }
    }
}
