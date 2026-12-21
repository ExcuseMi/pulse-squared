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

/**
 * Runs the automatic night window ([AutoNightWindow]) for each connected watch that has it on: in the afternoon, once a
 * day, never in the quiet night. Every decision is one App log line.
 */
object AutoNightWindowRunner {
    const val REASON = "automatic night window"
    val ACTOR = Actor.app("Automatic night window")

    @Volatile var log: (String) -> Unit = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }

    private val quietSaid = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The writes tried today per watch (day, count): a link that keeps failing is not tried every 2 minutes all day. */
    private val writeTries = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Int>>()

    /** The writes a day at most, the first one included. */
    const val WRITE_TRIES = 3

    /** Only for tests. */
    internal fun resetForTest() { writeTries.clear(); quietSaid.clear() }

    /** What one run needs; the app's by default, a test's own. */
    interface Io {
        fun watchNights(): List<io.github.excusemi.pulsesquared.history.NightRow>
        fun phoneChanges(): List<Pair<Long, Boolean>>
        /** The wake-up alarms, one-off days, Free days and appointments, for tonight's kind and alarm. */
        fun wake(): io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.Inputs
        suspend fun read(): Map<String, Any?>
        /** Writes [values] together (night start and end share 0x13: one write of it); the outcome by id. */
        suspend fun write(values: Map<String, String>): Map<String, WriteOutcome>
    }

    /**
     * One run for [watch] at [now]: the plan, then the writes of what moved [AutoNightWindow.CHANGE_MIN] minutes or more.
     * True when it ran (today is done); false when it is not due or the quiet night holds.
     */
    suspend fun run(store: AutoNightWindow.Store, watch: String, now: LocalDateTime, io: Io, quiet: String?): Boolean {
        if (!store.on(watch) || !AutoNightWindow.due(now, store.day(watch))) return false
        if (quiet != null) {
            if (quietSaid.put(watch, now.toLocalDate().toString()) != now.toLocalDate().toString())
                log("Automatic night window: not checked now, the quiet night holds; tried again later [$watch]")
            return false
        }
        val dayBefore = store.day(watch)
        store.setDay(watch, now.toLocalDate().toString())
        val today = now.toLocalDate()
        val w = io.wake()
        val days = AutoNightWindow.Days(w.free, w.alarms, w.oneOffs, w.appts, today)
        val tonight = days.tonight()
        fun planOf(nights: List<AutoNightWindow.Night>, source: AutoNightWindow.Source) = AutoNightWindow.plan(nights, source, today, tonight, days::kindOf)
        val fromWatch = AutoNightWindow.watchNights(io.watchNights(), today, AutoNightWindow.LOOK_BACK)
        val plan = planOf(fromWatch, AutoNightWindow.Source.WATCH)
            ?: planOf(AutoNightWindow.phoneNights(io.phoneChanges(), now, days = AutoNightWindow.LOOK_BACK), AutoNightWindow.Source.PHONE)
        if (plan == null) {
            log("Automatic night window: not set, fewer than ${AutoNightWindow.MIN_NIGHTS} nights known (watch ${fromWatch.size}); " +
                "tonight is before a ${if (tonight.kind == AutoNightWindow.Kind.WORK) "workday" else "free day"} (${tonight.why.log}) [$watch]")
            return true
        }
        store.setPlan(watch, plan)
        val why = plan.explain()
        val changes = AutoNightWindow.changes(io.read(), plan)
        if (changes.isEmpty()) {
            log("Automatic night window: kept, the watch is within ${AutoNightWindow.CHANGE_MIN} min; $why [$watch]")
            return true
        }
        val done = ArrayList<String>()
        val failed = ArrayList<String>()
        val outs = io.write(changes)
        for ((id, v) in changes) when (val out = outs[id] ?: WriteOutcome.Failed(StepReasons.NOT_WRITTEN)) {
            WriteOutcome.Done, WriteOutcome.Waiting -> done += "$id $v"
            is WriteOutcome.Failed -> failed += "$id $v (${out.reason})"
        }
        if (done.isNotEmpty()) log("Automatic night window: set ${done.joinToString()}; $why [$watch]")
        // A write the link let down is not today's run: the next check (2 min) tries again, at most [WRITE_TRIES] times a day.
        val onLink = changes.keys.any { (outs[it] as? WriteOutcome.Failed)?.reason?.let(SettingReasons::onLink) == true }
        val day = now.toLocalDate().toString()
        val tried = writeTries[watch]?.takeIf { it.first == day }?.second ?: 0
        val again = onLink && tried + 1 < WRITE_TRIES
        writeTries[watch] = day to tried + 1
        if (again) store.restoreDay(watch, dayBefore)
        if (failed.isNotEmpty()) log("Automatic night window: not written ${failed.joinToString()}" + when {
            again -> "; tried again at the next check"
            onLink -> "; $WRITE_TRIES tries today, tried again tomorrow"
            else -> ""
        } + " [$watch]")
        return !again
    }

    /** Every 2 minutes ([io.github.excusemi.pulsesquared.catalog.NightRefusals]' loop): each connected watch with it on. */
    suspend fun tick(context: Context) {
        val app = context.applicationContext
        val store = AutoNightWindow.Store.of(app)
        io.github.excusemi.pulsesquared.watch.PerWatch.live().forEach { address ->
            val key = io.github.excusemi.pulsesquared.watch.WatchIds.of(address)
            if (!store.on(key) || !AutoNightWindow.due(LocalDateTime.now(), store.day(key))) return@forEach
            io.github.excusemi.pulsesquared.watch.PerWatch.onWatch(address) {
                val catalog = app.appEntry().catalog()
                val settings = AutoNightWindow.IDS.mapNotNull { SettingsCatalog.find(it) }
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
            }
        }
    }
}
