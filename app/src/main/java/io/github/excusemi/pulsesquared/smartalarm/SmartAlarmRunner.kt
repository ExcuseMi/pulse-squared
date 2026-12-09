package io.github.excusemi.pulsesquared.smartalarm

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import io.github.excusemi.pulsesquared.ActionContainer
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.CatalogStore
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.scratchpad.AlarmNameStorage
import io.github.excusemi.pulsesquared.ui.common.IWatchFeatureManager
import io.github.excusemi.pulsesquared.wakeup.Held
import io.github.excusemi.pulsesquared.wakeup.SlotValue
import io.github.excusemi.pulsesquared.wakeup.SmartValue
import io.github.excusemi.pulsesquared.wakeup.WakePlanner
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import io.github.excusemi.pulsesquared.wakeup.WakeUpStore
import io.github.excusemi.pulsesquared.wakeup.WatchAlarmMapper
import io.github.excusemi.pulsesquared.wakeup.WatchSync
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * Writes the wake-up alarms onto the watch ([WatchAlarmMapper]): the next wake-up's window to the smart alarm and a
 * quiet backup to one regular alarm slot, at each connection, after each change and when the plan changes by time
 * (an exact job). Writes go through the settings catalog (smart alarm) and the alarms action (slots). The watch's
 * other alarms stay the person's own.
 */
object SmartAlarmRunner {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface WatchEntry {
        fun catalog(): CatalogStore
        fun repository(): GShockRepository
        fun actions(): ActionContainer
        fun alarms(): io.github.excusemi.pulsesquared.ui.alarms.WatchAlarms
        fun names(): AlarmNameStorage
        fun features(): IWatchFeatureManager
    }

    /**
     * The watch that is connected now (its key), null when none: inside one watch's work, that watch (it runs only
     * while its link is up); else the screens' watch while it has its link (never the last watch whose session became
     * ready).
     */
    val live: String? get() = CurrentWatch.key().ifBlank { null }

    private val lock = Mutex()
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    private fun store(context: Context) = SmartAlarmStore(AppStores.watchStore(context))

    private fun free(context: Context, watch: String, today: LocalDate) =
        FreeDays(AppStores.phoneNotifications(context).weekend(watch), AppStores.holiday(context).current(today))

    /** The weekend and the holiday the planner goes by now, for the pages. */
    fun freeNow(context: Context, today: LocalDate = LocalDate.now()): FreeDays = free(context, watchKey(context), today)

    fun watchKey(context: Context): String = CurrentWatch.keyOrLast(context)

    /** The watch a connection is planned for: the one connected now ([live]), not the one the app showed last. */
    fun connectedKey(live: String?, last: String): String = live?.takeIf { it.isNotBlank() } ?: last

    /** What the app knows of the watch's alarms now (the last write failed), for the pages. */
    fun state(context: Context): WatchAlarmState = runCatching { store(context).load(watchKey(context)) }.getOrDefault(WatchAlarmState())

    /** Writes the watch when it is connected. Safe to call often. [why]: who asked, for the App log. */
    suspend fun replan(context: Context, why: String) = io.github.excusemi.pulsesquared.watch.PerWatch.eachLive {
        // Several watches: each connected always-connected watch, with its own wake-up alarms.
        if (live != null) connected(context, why)
    }

    fun replanAsync(context: Context, why: String) {
        val app = context.applicationContext
        scope.launch { replan(app, why) }
    }

    /**
     * The watch is connected: reads its smart alarm and backup slot, writes what the wake-up alarms need. [why]: who
     * asked. In the quiet night, also at a new link: no read while what the app last saw or wrote is already the plan
     * (nothing would be written; the smart alarm is never held back, so a changed plan still goes out).
     */
    suspend fun connected(context: Context, why: String = "the watch connected"): Unit = lock.withLock {
        runCatching {
            val app = context.applicationContext
            val e = EntryPointAccessors.fromApplication(app, WatchEntry::class.java)
            val watch = connectedKey(live, watchKey(app))
            val now = ZonedDateTime.now()
            val i = WakeUpRuntime.inputs(app, now)
            // From a few minutes back: the backup of a wake-up that just passed still rings until you are up.
            val occ = WakePlanner.occurrences(now.minus(WatchAlarmMapper.BACKUP), i.alarms, i.oneOffs, i.free, i.appts, days = 3)
            val managed = i.alarms.isNotEmpty()
            val want = WatchAlarmMapper.want(now.toInstant(), occ, now.zone, managed, WakeUpStore(app).let { io.github.excusemi.pulsesquared.wakeup.AlarmSkip.handled(it.skips(), it.awake) })
            WakeUpRuntime.watchJob(app, want.nextChange)
            val st = store(app)
            var s = st.load(watch)
            val reads = managed || s.smart.known != null || s.slot != null
            if (WatchAlarmMapper.quietHold(reads, io.github.excusemi.pulsesquared.utils.QuietNight.routinesPaused(watch), want, s.smart, s.backup, s.failed)) {
                AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: not read ($why): the quiet night, and the watch already holds the plan")
                return@runCatching
            }
            if (reads) AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: reading the watch's alarms ($why)")
            var failed = false
            if (io.github.excusemi.pulsesquared.ui.alarms.smartAlarmShownFor(io.github.excusemi.pulsesquared.data.repository.Watches.name()) && (managed || s.smart.known != null)) {
                val (h, ok, read) = smart(app, e.catalog(), want.smart, s.smart, s.seenAt, now)
                s = s.copy(smart = h, seenAt = if (read) now.toInstant().toEpochMilli() else s.seenAt)
                failed = failed || !ok
            }
            if (managed || s.slot != null) {
                val (slot, h, ok) = backup(app, e, want.backup, s.slot, s.backup)
                s = s.copy(slot = slot, backup = h)
                failed = failed || !ok
            }
            pending(app, watch, failed, s.failed, "${want.smart}|${want.backup}")
            // The morning the write was for keeps it, until a later write goes through.
            occ.firstOrNull()?.instant?.let { at ->
                if (failed) io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.note(app, at, io.github.excusemi.pulsesquared.wakeup.MorningWhat.NOT_WRITTEN)
                else io.github.excusemi.pulsesquared.wakeup.WakeUpStore(app).clearMorning(at, io.github.excusemi.pulsesquared.wakeup.MorningWhat.NOT_WRITTEN)
            }
            st.save(watch, s.copy(failed = failed))
        }.onFailure { Timber.w(it, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: writing the watch failed") }
    }

    /** A write the watch did not take, per watch key: its failed attempts, the plan it was for, the timed retry. */
    private class Pending(val attempts: Int, val plan: String, @Volatile var job: kotlinx.coroutines.Job? = null)

    private val pending = java.util.concurrent.ConcurrentHashMap<String, Pending>()

    /**
     * After a write of [watch]'s wake-up alarms ([failed]: not all of it went through; [wasFailed]: the write before
     * failed, also in an earlier process) for the plan [plan]: a failed write stays pending and is tried again while
     * the link stays up ([WakeWriteRetry]) and at the next connection; a write that goes through ends it. One line per
     * attempt, one when it finally lands.
     */
    private fun pending(app: Context, watch: String, failed: Boolean, wasFailed: Boolean, plan: String) {
        val before = pending[watch]
        before?.job?.cancel()
        if (!failed) {
            pending.remove(watch)
            if (before != null || wasFailed) {
                AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: the pending write went through" + (before?.let { " on attempt ${it.attempts + 1}" } ?: ""))
                io.github.excusemi.pulsesquared.services.EveningCheck.written(app)
            }
            return
        }
        val n = WakeWriteRetry.attempts(before?.attempts, before?.plan == plan)
        val wait = WakeWriteRetry.delayAfter(n)
        val address = io.github.excusemi.pulsesquared.watch.PerWatch.acting() ?: io.github.excusemi.pulsesquared.watch.PerWatch.live().singleOrNull()
        val line = "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: the watch's alarms were not written (attempt $n), kept as pending: " +
            (if (address != null) "next try in ${WakeWriteRetry.text(wait)} while the link stays up, else " else "") + "at the next connection"
        if (n == 1) AppLog.failure(LogSource.App, line) else AppLog.log(LogSource.App, line)
        val p = Pending(n, plan)
        pending[watch] = p
        // Not written 30 min before the wake-up: the person is told (the evening check's alarm).
        io.github.excusemi.pulsesquared.services.EveningCheck.plan(app)
        if (address == null) return
        p.job = scope.launch {
            kotlinx.coroutines.delay(wait.toMillis())
            p.job = null
            // The link went down meanwhile: the next connection writes it.
            if (address.uppercase() !in io.github.excusemi.pulsesquared.watch.PerWatch.live() || pending[watch] !== p) return@launch
            io.github.excusemi.pulsesquared.watch.PerWatch.onWatch(address) { connected(app, "retry after a write the watch did not take") }
        }
    }

    /**
     * The smart alarm: what is known of it after, whether a needed write went through, and whether it was read.
     * [seenAt]: when it was read before (ms).
     */
    private suspend fun smart(context: Context, catalog: CatalogStore, want: SmartValue?, s0: Held<SmartValue>, seenAt: Long?, now: ZonedDateTime): Triple<Held<SmartValue>, Boolean, Boolean> {
        val got = catalog.read(listOf("smart_alarm", "smart_alarm_time", "smart_alarm_window_min").mapNotNull(SettingsCatalog::find))
        val on = got["smart_alarm"] as? Boolean
        val time = (got["smart_alarm_time"] as? String)?.let(::minutesOf)
        if (on == null || time == null) {
            if (want?.on == true) AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: the smart alarm could not be read, not written")
            return Triple(s0, writtenWithout(want?.on), false)
        }
        val held = SmartValue(on, time, (got["smart_alarm_window_min"] as? Number)?.toInt() ?: 30)
        // Off after its ring (a snooze stopped on the watch): not the person's change, so the next wake-up sets it again.
        val rang = WatchAlarmMapper.rangOff(held, s0.known, seenAt?.let(java.time.Instant::ofEpochMilli), now.toInstant(), now.zone)
        if (rang) AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: the smart alarm went off after ringing (snooze stopped on the watch), not a change by hand")
        val s = if (rang) Held(held) else s0
        // No wake-up alarms any more: what the app set is turned off once, then the smart alarm is the person's again.
        val w = want ?: SmartValue(false, held.minutes, held.window)
        val step = WatchSync.step(w, held, s, SmartValue::same)
        if (step.edited) edited(context, R.string.wakeup_watch_edited_smart)
        val write = step.write ?: return Triple(if (want == null) Held<SmartValue>() else step.state, true, true)
        val ok = writeSmart(catalog, write, held)
        AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: smart alarm " + (if (write.on) "%02d:%02d, window %d min".format(write.minutes / 60, write.minutes % 60, write.window) else "off") +
            if (ok) "" else ", not written")
        return Triple(when {
            !ok -> step.state
            want == null -> Held()
            else -> WatchSync.written(step.state)
        }, ok, true)
    }

    /**
     * Whether nothing needed writing when the watch could not be written at all (its smart alarm not read, no free alarm
     * for the backup): only when it was not wanted on ([wantOn]). Else the morning shows it as not written. Pure.
     */
    fun writtenWithout(wantOn: Boolean?): Boolean = wantOn != true

    /** Written, or waiting while the watch asks not to be changed ([io.github.excusemi.pulsesquared.catalog.WatchBusyGate]): it goes out then. */
    private fun sent(out: WriteOutcome): Boolean = out == WriteOutcome.Done || out == WriteOutcome.Waiting

    private suspend fun writeSmart(catalog: CatalogStore, v: SmartValue, held: SmartValue): Boolean {
        val time = SettingsCatalog.find("smart_alarm_time") ?: return false
        val on = SettingsCatalog.find("smart_alarm") ?: return false
        val window = SettingsCatalog.find("smart_alarm_window_min") ?: return false
        if (v.on) {
            if (held.window != v.window && !sent(catalog.write(window, v.window))) return false
            if (held.minutes != v.minutes && !sent(catalog.write(time, "%02d:%02d".format(v.minutes / 60, v.minutes % 60)))) return false
            if (!held.on && !sent(catalog.write(on, true))) return false
        } else if (held.on) {
            if (!sent(catalog.write(on, false))) return false
        }
        return true
    }

    /** The backup slot: its index (claimed when first needed: an alarm that is off), what is known of it, and whether a write went through. */
    private suspend fun backup(context: Context, e: WatchEntry, want: SlotValue?, slot0: Int?, s: Held<SlotValue>): Triple<Int?, Held<SlotValue>, Boolean> {
        val api = e.repository()
        val names = e.names()
        names.load()
        val alarms = api.getAlarms().take(e.features().getAlarmCount()).mapIndexed { i, a -> a.copy(name = names.get(i)) }
        val slot = slot0?.takeIf { it in alarms.indices }
            ?: if (want?.on == true) alarms.indices.lastOrNull { !alarms[it].enabled } else null
        if (slot == null) {
            if (want?.on == true) AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: no free alarm on the watch for the backup")
            return Triple(null, Held(), writtenWithout(want?.on))
        }
        val a = alarms[slot]
        val held = SlotValue(a.enabled, a.hour * 60 + a.minute)
        val w = want ?: SlotValue(false, held.minutes)
        val step = WatchSync.step(w, held, s, SlotValue::same)
        if (step.edited) edited(context, R.string.wakeup_watch_edited_slot)
        val write = step.write ?: return Triple(slot.takeIf { want != null }, if (want == null) Held() else step.state, true)
        val list = alarms.toMutableList()
        list[slot] = if (write.on) a.copy(hour = write.minutes / 60, minute = write.minutes % 60, enabled = true) else a.copy(enabled = false)
        val named = list.map { if (it.name == null) it.copy(name = "") else it }
        // Watch content of provider app:wakeup (alarm slot + 1): only while it fills that slot (Watch tab > On the watch).
        val value = if (write.on) "%02d:%02d".format(write.minutes / 60, write.minutes % 60) else "off"
        val content = io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent.write(
            io.github.excusemi.pulsesquared.providers.core.ContentRequest(
                connectedKey(live, watchKey(context)), io.github.excusemi.pulsesquared.providers.core.ContentSlot(io.github.excusemi.pulsesquared.providers.core.SlotKind.ALARM, slot + 1),
                io.github.excusemi.pulsesquared.providers.builtin.content.BuiltinContent.WAKEUP, "Wake-up alarms", value, "backup of the next wake-up"),
        ) {
            // A watch with a driver: the slot's checked write, read back (ok only when the watch kept it).
            val written = if (e.alarms().byDriver()) runCatching { e.alarms().write(named) }
                    .onFailure { AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: writing the watch failed: ${it.message ?: it.javaClass.simpleName}") }
                    .getOrDefault(false)
                else e.actions().getAction(ActionContainer.SetAlarmAction::class.java).runWithAlarms(context, named)
            if (written) WriteOutcome.Done else WriteOutcome.Failed("not written")
        }
        // Another provider (or nobody) fills this alarm: left as it is, nothing to write.
        if (content is io.github.excusemi.pulsesquared.providers.core.ContentResult.Skipped) return Triple(slot, step.state, true)
        val ok = content.done
        AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: backup alarm ${slot + 1} " + (if (write.on) "%02d:%02d".format(write.minutes / 60, write.minutes % 60) else "off") +
            when {
                !ok -> ", not written"
                // Only queued (the watch asks not to be changed): the setting queue logs the real write.
                content is io.github.excusemi.pulsesquared.providers.core.ContentResult.Waiting -> ", ${content.detail}"
                else -> ""
            })
        return when {
            !ok -> Triple(slot, step.state, false)
            want == null -> Triple(null, Held(), true)
            else -> Triple(slot, WatchSync.written(step.state), true)
        }
    }

    /** Changed on the watch (or its settings page): kept until the next planned change, said once in Recent. */
    private fun edited(context: Context, text: Int) {
        val line = context.getString(text)
        AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: changed on the watch, kept until the next planned change")
        Events.emit(EventKind.PLUGIN_STATUS_CHANGED, Actor.app(), mapOf(EventText.MESSAGE to EventField(line), EventText.LOG to EventField("")))
    }

    fun minutesOf(t: String): Int? = Regex("""(\d{1,2}):(\d{2})""").matchEntire(t.trim())?.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }
}
