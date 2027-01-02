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
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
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
    suspend fun replan(context: Context, why: String, coalesce: Boolean = false) = io.github.excusemi.pulsesquared.watch.PerWatch.eachLive {
        // Several watches: each connected always-connected watch, with its own wake-up alarms.
        if (live != null) connected(context, why, coalesce)
    }

    /** [coalesce]: a plan made again; no read when a check just went through for the same alarms. */
    fun replanAsync(context: Context, why: String, coalesce: Boolean = false) {
        val app = context.applicationContext
        scope.launch { replan(app, why, coalesce) }
    }

    /** The last check that went through, per watch key: when, and what the plan wanted then. In memory only. */
    private val lastCheck = java.util.concurrent.ConcurrentHashMap<String, Pair<java.time.Instant, io.github.excusemi.pulsesquared.wakeup.WatchWant>>()

    /**
     * The watch is connected: reads its smart alarm and backup slot, writes what the wake-up alarms need. [why]: who
     * asked. In the quiet night, also at a new link: no read while what the app last saw or wrote is already the plan
     * (nothing would be written; the smart alarm is never held back, so a changed plan still goes out). [coalesce]: a
     * plan made again, left out when a check went through moments ago for the same alarms ([WatchAlarmMapper.planCheckCovered]).
     */
    suspend fun connected(context: Context, why: String = "the watch connected", coalesce: Boolean = false) {
        queued.incrementAndGet()
        lock.withLock {
            queued.decrementAndGet()
            connectedLocked(context, why, coalesce)
        }
    }

    /** The checks that wait for [lock]: one of them runs right after the one that holds it. */
    private val queued = java.util.concurrent.atomic.AtomicInteger()

    /** The read of the watch's alarms failed (not a write): its cause is what the watch or its link said. */
    private class ReadFailed(cause: Throwable) : Exception(cause.message, cause)

    /** What a check got to, for the line that ends a check that broke off. */
    private class CheckRun {
        /** Why it ran; set once it reads the watch. */
        @Volatile var reason: String? = null
        @Volatile var key: String? = null
        /** It started writing the watch. */
        @Volatile var writing = false
        /** The smart alarm's read got no answer in time. */
        @Volatile var noAnswer = false
        /** The backup is wanted on and every alarm of the watch is in use. */
        @Volatile var noFreeAlarm = false
        /** An alarm of the watch was at its factory value: the watch was reset. */
        @Volatile var factory = false
        /** A reset of the watch is known: an alarm at its factory value is no edit. */
        @Volatile var reset = false
        /** The smart alarm waits for what the backup tells ([WatchAlarmMapper.unsure]). */
        @Volatile var unsure = false
    }

    /**
     * Runs [block] while the link of [address] stays up in [live] (the always-connected watches whose link is up): when
     * that link goes down first, [block] is cancelled and true is returned. A read on a link that went down waits for
     * the library's limit (minutes), and meanwhile the next link's check waits behind it. Null [address]: [block] as it is.
     */
    internal suspend fun brokenByLinkDrop(live: kotlinx.coroutines.flow.Flow<Set<String>>, address: String?, block: suspend () -> Unit): Boolean {
        if (address.isNullOrBlank()) { block(); return false }
        val up = address.uppercase()
        val lost = java.util.concurrent.atomic.AtomicBoolean(false)
        kotlinx.coroutines.coroutineScope {
            val work = launch { block() }
            val watcher = launch {
                // Only a drop counts: a link not up yet when the check began is waited for first.
                live.dropWhile { up !in it }.first { up !in it }
                if (work.isActive) { lost.set(true); work.cancel(kotlinx.coroutines.CancellationException(WatchAlarmMapper.LINK_LOST)) }
            }
            work.join()
            watcher.cancel()
        }
        return lost.get()
    }

    private suspend fun connectedLocked(context: Context, why: String, coalesce: Boolean) {
        val run = CheckRun()
        val label = { "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: " }
        val lost = brokenByLinkDrop(io.github.excusemi.pulsesquared.watch.PerWatch.liveFlow, io.github.excusemi.pulsesquared.watch.PerWatch.acting()) {
            checkLocked(context, why, coalesce, run)
        }
        if (!lost) return
        // The link went down mid-check: not checked, so the next link reads the watch again.
        Timber.w("Wake-up alarms: the link went down during the check")
        run.key?.let { k -> lastCheck.remove(k) }
        val reason = run.reason ?: return
        AppLog.log(LogSource.App, label() + WatchAlarmMapper.brokenCheckLine(WatchAlarmMapper.brokeOffReading(false, run.writing), reason, WatchAlarmMapper.LINK_LOST))
    }

    private suspend fun checkLocked(context: Context, why: String, coalesce: Boolean, run: CheckRun) {
        runCatching {
            val app = context.applicationContext
            val e = EntryPointAccessors.fromApplication(app, WatchEntry::class.java)
            val watch = connectedKey(live, watchKey(app)).also { run.key = it }
            val now = clock()
            val i = WakeUpRuntime.inputs(app, now)
            // From a few minutes back: the backup of a wake-up that just passed still rings until you are up.
            val occ = WakePlanner.occurrences(now.minus(WatchAlarmMapper.BACKUP), i.alarms, i.oneOffs, i.free, i.appts, days = 3)
            val managed = i.alarms.isNotEmpty()
            val want = WakeUpRuntime.watchWant(WakeUpStore(app), now, occ, managed)
            WakeUpRuntime.watchJob(app, want.nextChange)
            // A watch in a measurement or exercise screen is not read: the check runs when it is free again.
            if (io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.measuring(watch)) {
                AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: " +
                    "not read ($why): ${org.avmedia.gshockapi.io.WatchQuiet.BUSY}, checked when it is free again")
                io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.held(watch, io.github.excusemi.pulsesquared.catalog.WatchBusyGate.ALARM_CHECK)
                return@runCatching
            }
            val st = store(app)
            var s = st.load(watch)
            // A reset was noticed since: an alarm at its factory value, also one "kept" as an edit, is the reset's.
            run.reset = managed && io.github.excusemi.pulsesquared.watchreset.WatchResets.alarmsOutdated(watch, s.checkedAt)
            val reads = managed || s.smart.known != null || s.slot != null
            val left = leftBackups(app, watch)
            // The hourly check: what the app knows may be stale, so the watch is read and compared with the plan, also
            // in the quiet night (the approved exception: a wrong alarm is worse than a read at night).
            // Due too when the watch asked for the time in this link's setup (39 02), as it does after a reset.
            val due = WatchAlarmMapper.checkDue(s.checkedAt?.let(java.time.Instant::ofEpochMilli), now.toInstant()) ||
                io.github.excusemi.pulsesquared.watchreset.WatchResets.askedSince(watch, s.checkedAt) || run.reset
            val quiet = io.github.excusemi.pulsesquared.utils.QuietNight.routinesPaused(watch)
            if (WatchAlarmMapper.quietHold(reads, quiet, want, s.smart, s.backup, s.failed, left.isNotEmpty(), due)) {
                AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: not read ($why): the quiet night, and " +
                    if (s.smart.respect != null || s.backup.respect != null) "the change made on the watch is kept" else "the watch already holds the plan")
                return@runCatching
            }
            // A write the watch did not take waits for its own retry time: a plan made again with the same content (the
            // Alarms page opened, an edit that changes nothing on the watch, the link's own check queued behind) does not
            // write it again at once. A new content or a new link goes now.
            val plan = planOf(want)
            val p = pending[watch]
            WakeWriteRetry.waitLeft(p?.due, plan, linkNow(), monotonicMs())?.let { left ->
                AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: " +
                    WakeWriteRetry.waitLine(why, left, p!!.attempts))
                return@runCatching
            }
            val last = lastCheck[watch]
            if (reads && coalesce && WatchAlarmMapper.planCheckCovered(last?.first, last?.second, now.toInstant(), want, s.failed, left.isNotEmpty())) {
                val ago = java.time.Duration.between(last!!.first, now.toInstant()).seconds.coerceAtLeast(0)
                AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: not read again ($why): checked $ago s ago for the same alarms")
                return@runCatching
            }
            val reason = if (quiet && due) "$why, ${if (io.github.excusemi.pulsesquared.watchreset.WatchResets.askedSince(watch, s.checkedAt)) "the watch asked for the time" else "the hourly check"}" else why
            if (reads) AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: reading the watch's alarms ($reason)")
            run.reason = reason
            var failed = false
            var miss: WakeWriteRetry.Miss? = null
            val diffs = mutableListOf<String>()
            if (io.github.excusemi.pulsesquared.ui.alarms.smartAlarmShownFor(io.github.excusemi.pulsesquared.data.repository.Watches.name()) && (managed || s.smart.known != null)) {
                val (h, ok, read) = smart(app, e.catalog(), want.smart, s.smart, s.seenAt, now, diffs, !quiet, run)
                s = s.copy(smart = h, seenAt = if (read) now.toInstant().toEpochMilli() else s.seenAt)
                failed = failed || !ok
                if (!ok) miss = if (read) WakeWriteRetry.Miss.NOT_WRITTEN else WakeWriteRetry.Miss.NOT_READ
            }
            if (managed || s.slot != null || left.isNotEmpty()) {
                val (slot, h, ok) = backup(app, e, want.backup, s.slot, s.backup, left, WatchAlarmMapper.backupMinutes(i.alarms, occ), diffs, !quiet, run)
                s = s.copy(slot = slot, backup = h)
                failed = failed || !ok
                if (!ok) miss = WakeWriteRetry.withBackup(miss, if (run.noFreeAlarm) WakeWriteRetry.Miss.NO_FREE_ALARM else WakeWriteRetry.Miss.NOT_WRITTEN)
            }
            // The backup told now whether the smart alarm went off by a reset or by hand.
            if (run.unsure) {
                run.reset = run.factory
                // By a reset: kept now, as a check that breaks off here finds the backup in place the next time.
                if (run.reset) { s = s.copy(smart = Held()); st.save(watch, s) }
                val (h, ok, _) = smart(app, e.catalog(), want.smart, s.smart, s.seenAt, now, diffs, !quiet, run)
                s = s.copy(smart = h)
                failed = failed || !ok
                if (!ok) miss = miss ?: WakeWriteRetry.Miss.NOT_WRITTEN
            }
            if (reads) {
                // A check that did not go through in full stays due (and is retried as a failed write).
                if (!failed) s = s.copy(checkedAt = now.toInstant().toEpochMilli())
                // When it ended: a check that took long still covers the plans made again while it ran.
                val ended = WatchAlarmMapper.lastCheckAfter(!failed, java.time.Instant.now(), want)
                if (ended == null) lastCheck.remove(watch) else lastCheck[watch] = ended
                AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: " + WatchAlarmMapper.checkLine(diffs, !failed, s.smart.respect != null || s.backup.respect != null))
            }
            pending(app, watch, miss.takeIf { failed }, s.failed, plan)
            // The morning the write was for keeps it, until a later write goes through.
            occ.firstOrNull()?.instant?.let { at ->
                if (failed) io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.note(app, at, io.github.excusemi.pulsesquared.wakeup.MorningWhat.NOT_WRITTEN)
                else io.github.excusemi.pulsesquared.wakeup.WakeUpStore(app).clearMorning(at, io.github.excusemi.pulsesquared.wakeup.MorningWhat.NOT_WRITTEN)
            }
            st.save(watch, s.copy(failed = failed))
            if (managed) askCallVibration(e.catalog(), watch)
            if (run.factory) io.github.excusemi.pulsesquared.watchreset.WatchResets.alarmsReset(watch)
        }.onFailure {
            val read = WatchAlarmMapper.brokeOffReading(it is ReadFailed, run.writing)
            Timber.w(it, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: " + if (read) "reading the watch failed" else "the check failed")
            // A check that broke off did not go through: the next plan made again reads the watch.
            run.key?.let { k -> lastCheck.remove(k) }
            val reason = run.reason ?: return@onFailure
            // Cancelled: a link that went down says so in connectedLocked; another cancel says nothing.
            if (it is kotlinx.coroutines.CancellationException) return@onFailure
            val cause = (it as? ReadFailed)?.cause ?: it
            // The watch was connected when the check began: no watch to call now means its link went.
            val linkLost = cause is GShockRepository.NoWatch
            AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: " +
                WatchAlarmMapper.brokenCheckLine(read, reason, WatchAlarmMapper.brokenCause(run.noAnswer, linkLost, io.github.excusemi.pulsesquared.session.errorText(cause))))
        }
    }

    /**
     * The wake-up alarm rings like a call only when the watch is known to vibrate for one
     * ([io.github.excusemi.pulsesquared.wakeup.WakeUpRings.shortWhy]). Nobody may ever have opened its alerts in the app
     * (an update from before the rings): asked once then, with a check of the alarms, and kept from there on.
     */
    private suspend fun askCallVibration(catalog: CatalogStore, watch: String) {
        fun known() = io.github.excusemi.pulsesquared.watchreset.WatchResets.callVibration(watch)
        if (known() != null) return
        val setting = io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find("notification_vibration_mode") ?: return
        try { catalog.read(listOf(setting)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Timber.w(e, "Wake-up alarms: Call vibration not read") }
        AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: " +
            "the watch's Call vibration read for the ring: ${when (known()) { true -> "on"; false -> "off"; null -> "no answer, asked again with the next check" }}")
    }

    /**
     * A write the watch did not take, per watch key: its failed attempts, the plan it was for, the timed retry and,
     * for a timed one, when it is due on which link ([due]: nothing of the same plan goes before it on that link).
     */
    private class Pending(val attempts: Int, val plan: String, val miss: WakeWriteRetry.Miss, @Volatile var job: kotlinx.coroutines.Job? = null, val due: WakeWriteRetry.Due? = null)

    /** What a check writes, as compared by [WakeWriteRetry.waitLeft]: the smart alarm and the backup wanted. */
    internal fun planOf(want: io.github.excusemi.pulsesquared.wakeup.WatchWant): String = "${want.smart}|${want.backup}"

    /** The link of the watch this check runs for ([io.github.excusemi.pulsesquared.watch.PerWatch.link]); 0 without one. */
    private fun linkNow(): Int = (io.github.excusemi.pulsesquared.watch.PerWatch.acting() ?: io.github.excusemi.pulsesquared.watch.PerWatch.live().singleOrNull())
        ?.let(io.github.excusemi.pulsesquared.watch.PerWatch::link) ?: 0

    /** The time a check plans by; a test seam. */
    @Volatile internal var clock: () -> ZonedDateTime = { ZonedDateTime.now() }

    /** A monotonic clock for the retry times; a test seam. */
    @Volatile internal var monotonicMs: () -> Long = { System.nanoTime() / 1_000_000 }

    private val pending = java.util.concurrent.ConcurrentHashMap<String, Pending>()

    /**
     * After a write of [watch]'s wake-up alarms ([miss]: why not all of it is on the watch, null when it is; [wasFailed]:
     * the attempt before missed, also in an earlier process) for the plan [plan]: a miss stays pending and is tried again
     * while the link stays up ([WakeWriteRetry]) and at the next connection; an attempt that goes through ends it. One
     * line per attempt, one when it finally lands. A smart alarm that was only not read yet is no failure: no warning.
     */
    private fun pending(app: Context, watch: String, miss: WakeWriteRetry.Miss?, wasFailed: Boolean, plan: String) {
        val before = pending[watch]
        before?.job?.cancel()
        val label = "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: "
        if (miss == null) {
            pending.remove(watch)
            if (before != null || wasFailed) {
                AppLog.log(LogSource.App, label + WakeWriteRetry.doneLine(before?.miss, before?.let { it.attempts + 1 }))
                io.github.excusemi.pulsesquared.services.EveningCheck.written(app)
            }
            return
        }
        val n = WakeWriteRetry.attempts(before?.attempts, before?.plan == plan)
        val wait = WakeWriteRetry.delayAfter(n)
        // No free alarm: a timer cannot change that (it read the watch every 10 min, day and night, for ever).
        val address = if (!WakeWriteRetry.timed(miss)) null
            else io.github.excusemi.pulsesquared.watch.PerWatch.acting() ?: io.github.excusemi.pulsesquared.watch.PerWatch.live().singleOrNull()
        val waits = queued.get() > 0
        // A check that waits runs first only without a timed retry: with one, the same plan waits for it ([WakeWriteRetry.waitLeft]).
        val line = label + WakeWriteRetry.missLine(miss, n, wait, timed = address != null, queued = waits && address == null)
        if (WakeWriteRetry.warns(miss, n)) AppLog.failure(LogSource.App, line) else AppLog.log(LogSource.App, line)
        val p = Pending(n, plan, miss, due = address?.let { WakeWriteRetry.Due(plan, io.github.excusemi.pulsesquared.watch.PerWatch.link(it), monotonicMs() + wait.toMillis()) })
        pending[watch] = p
        // Not on the watch 30 min before the wake-up: the person is told (the evening check's alarm).
        if (WakeWriteRetry.plansEveningCheck(miss, n, retrySoon = waits || address != null)) io.github.excusemi.pulsesquared.services.EveningCheck.plan(app)
        // A check that already waits usually comes first (and ends this timer); the timer is for when it was another watch's.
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
    private suspend fun smart(context: Context, catalog: CatalogStore, want: SmartValue?, s0: Held<SmartValue>, seenAt: Long?, now: ZonedDateTime, diffs: MutableList<String>, edits: Boolean, run: CheckRun): Triple<Held<SmartValue>, Boolean, Boolean> {
        val got = catalog.read(listOf("smart_alarm", "smart_alarm_time", "smart_alarm_window_min").mapNotNull(SettingsCatalog::find))
        val on = got["smart_alarm"] as? Boolean
        val time = (got["smart_alarm_time"] as? String)?.let(::minutesOf)
        if (on == null || time == null) {
            run.noAnswer = true
            if (want?.on == true) AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: the smart alarm was not read (no answer in time), so it is not written yet")
            return Triple(s0, writtenWithout(want?.on), false)
        }
        val held = SmartValue(on, time, (got["smart_alarm_window_min"] as? Number)?.toInt() ?: 30)
        // Off after its ring (a snooze stopped on the watch): not the person's change, so the next wake-up sets it again.
        val reset = WatchAlarmMapper.toFactory(held, s0.known) || (run.reset && held == WatchAlarmMapper.FACTORY_SMART)
        if (reset) factory("smart alarm", run)
        val rang = !reset && WatchAlarmMapper.rangOff(held, s0.known, seenAt?.let(java.time.Instant::ofEpochMilli), now.toInstant(), now.zone)
        if (rang) AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: the smart alarm went off after ringing (snooze stopped on the watch), not a change by hand")
        val s = if (rang || reset) Held(held) else s0
        if (!reset && !rang && !run.unsure && (edits || s0.respect != null) && want?.on == true && WatchAlarmMapper.unsure(held, s0.known)) {
            run.unsure = true
            return Triple(s0, true, true)
        }
        // No wake-up alarms any more: what the app set is turned off once, then the smart alarm is the person's again.
        val w = want ?: SmartValue(false, held.minutes, held.window)
        val step = WatchSync.step(w, held, s, SmartValue::same, edits)
        if (step.edited) edited(context, R.string.wakeup_watch_edited_smart)
        val write = step.write ?: return Triple(if (want == null) Held<SmartValue>() else step.state, true, true)
        diffs += WatchAlarmMapper.difference("smart alarm", WatchAlarmMapper.shown(held.on, held.minutes), WatchAlarmMapper.shown(write.on, write.minutes))
        run.writing = true
        val ok = urgent { writeSmart(catalog, write, held) }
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
            if (held.minutes != v.minutes && !sent(catalog.write(time, "%02d:%02d".format(java.util.Locale.ROOT, v.minutes / 60, v.minutes % 60)))) return false
            if (!held.on && !sent(catalog.write(on, true))) return false
        } else if (held.on) {
            if (!sent(catalog.write(on, false))) return false
        }
        return true
    }

    /** The backups the wake-up alarms wrote under ids [watch] had before (watches not paired now). */
    private fun leftBackups(app: Context, watch: String): List<LeftBackups.Left> = runCatching {
        val paired = io.github.excusemi.pulsesquared.utils.LocalDataStorage.getDeviceAddresses(app) + io.github.excusemi.pulsesquared.watch.PerWatch.live()
        LeftBackups(AppStores.watchStore(app).kv).of(watch, paired)
    }.getOrElse { Timber.w(it, "Wake-up alarms: the backups of earlier ids were not looked up"); emptyList() }

    /** Writes the watch's regular alarms [named]: with a driver its checked write, read back (true only when the watch kept them). */
    private suspend fun writeAlarms(context: Context, e: WatchEntry, named: List<org.avmedia.gshockapi.model.Alarm>): Boolean = urgent {
        if (e.alarms().byDriver()) runCatching { e.alarms().write(named) }
            .onFailure { AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: writing the watch failed: ${it.message ?: it.javaClass.simpleName}") }
            .getOrDefault(false)
        else e.actions().getAction(ActionContainer.SetAlarmAction::class.java).runWithAlarms(context, named)
    }

    /**
     * A write of the watch's wake-up alarms asks for the short connection interval at once, as before single settings
     * reads stopped asking: its reads, writes and reads back are about ten frames. Without a link [block] runs as it is.
     */
    private suspend fun <T> urgent(block: suspend () -> T): T {
        val watch = runCatching { io.github.excusemi.pulsesquared.data.repository.Watches.acting() }.getOrNull() ?: return block()
        return watch.withShortInterval("wake-up alarm write", block)
    }

    /**
     * The backup slot: its index (claimed when first needed: one that already rings at the backup's time, else an alarm
     * that is off), what is known of it, and whether a write went through. [left]: backups written under an earlier id
     * of this watch; those still ringing at their old time are turned off first, and so are backups left with no record
     * of them ([WatchAlarmMapper.strays]; [wakes]: the backups' times of day).
     */
    private suspend fun backup(context: Context, e: WatchEntry, want: SlotValue?, slot0: Int?, s: Held<SlotValue>, left: List<LeftBackups.Left>, wakes: Set<Int>, diffs: MutableList<String>, edits: Boolean, run: CheckRun): Triple<Int?, Held<SlotValue>, Boolean> {
        val api = e.repository()
        val names = e.names()
        // The alarms' names (the scratchpad) are read from the watch too.
        val got = try { names.load(); api.getAlarms() } catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (x: Exception) { throw ReadFailed(x) }
        var alarms = got.take(e.features().getAlarmCount()).mapIndexed { i, a -> a.copy(name = names.get(i)) }
        fun values() = alarms.map { SlotValue(it.enabled, it.hour * 60 + it.minute) }
        val slot = slot0?.takeIf { it in alarms.indices } ?: WatchAlarmMapper.claim(values(), want)
        val watch = connectedKey(live, watchKey(context))
        val stale = if (left.isEmpty()) emptySet() else WatchAlarmMapper.leftBehind(values(), slot, left.map { it.slot to it.value })
        val own = runCatching { OwnAlarms(AppStores.watchStore(context)).load(watch) }.getOrDefault(emptyMap())
        // An alarm whose watch content owner the person picked (a plugin, or Nobody) is theirs to fill.
        val chosen = alarms.indices.filterTo(mutableSetOf()) { i ->
            io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent.choice(watch,
                io.github.excusemi.pulsesquared.providers.core.ContentSlot(io.github.excusemi.pulsesquared.providers.core.SlotKind.ALARM, i + 1)) != null
        }
        val strays = WatchAlarmMapper.strays(values(), alarms.map { it.name }, slot, wakes, own, chosen) - stale
        if (stale.isNotEmpty() || strays.isNotEmpty()) {
            val off = stale + strays
            off.sorted().forEach { i -> diffs += WatchAlarmMapper.difference("alarm ${i + 1}", WatchAlarmMapper.shown(true, alarms[i].hour * 60 + alarms[i].minute), "off") }
            val list = alarms.mapIndexed { i, a -> if (i in off) a.copy(enabled = false) else a }
            run.writing = true
            val ok = writeAlarms(context, e, list.map { if (it.name == null) it.copy(name = "") else it })
            fun named(set: Set<Int>) = set.sorted().joinToString { i -> "alarm ${i + 1} %02d:%02d".format(alarms[i].hour, alarms[i].minute) }
            val parts = listOfNotNull(
                stale.takeIf { it.isNotEmpty() }?.let { named(it) + " off: a backup left from an earlier id of this watch" },
                strays.takeIf { it.isNotEmpty() }?.let { named(it) + " off: a wake-up backup left with no record (on, no name, at a wake-up time + ${WatchAlarmMapper.BACKUP.toMinutes()} min, not set in the app)" },
            )
            AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: " +
                parts.joinToString("; ") + if (ok) "" else ", not written")
            if (!ok) return Triple(slot0, s, false)
            alarms = list
        }
        // Off now, or changed by the person since (theirs then): nothing of it is left to look after.
        if (left.isNotEmpty()) LeftBackups(AppStores.watchStore(context).kv).forget(left.map { it.watch })
        if (slot == null) {
            if (want?.on == true) {
                run.noFreeAlarm = true
                AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: no free alarm on the watch for the backup")
            }
            return Triple(null, Held(), writtenWithout(want?.on))
        }
        val a = alarms[slot]
        val held = SlotValue(a.enabled, a.hour * 60 + a.minute)
        val w = want ?: SlotValue(false, held.minutes)
        val reset = WatchAlarmMapper.toFactory(held, s.known) || ((run.reset || run.factory) && held == WatchAlarmMapper.FACTORY_SLOT)
        if (reset) factory("backup alarm ${slot + 1}", run)
        val step = WatchSync.step(w, held, if (reset) Held(held) else s, SlotValue::same, edits)
        if (step.edited) edited(context, R.string.wakeup_watch_edited_slot)
        val write = step.write ?: return Triple(slot.takeIf { want != null }, if (want == null) Held() else step.state, true)
        diffs += WatchAlarmMapper.difference("alarm ${slot + 1}", WatchAlarmMapper.shown(held.on, held.minutes), WatchAlarmMapper.shown(write.on, write.minutes))
        val list = alarms.toMutableList()
        list[slot] = if (write.on) a.copy(hour = write.minutes / 60, minute = write.minutes % 60, enabled = true) else a.copy(enabled = false)
        val named = list.map { if (it.name == null) it.copy(name = "") else it }
        // Watch content of provider app:wakeup (alarm slot + 1): only while it fills that slot (Watch tab > On the watch).
        val value = if (write.on) "%02d:%02d".format(java.util.Locale.ROOT, write.minutes / 60, write.minutes % 60) else "off"
        val content = io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent.write(
            io.github.excusemi.pulsesquared.providers.core.ContentRequest(
                connectedKey(live, watchKey(context)), io.github.excusemi.pulsesquared.providers.core.ContentSlot(io.github.excusemi.pulsesquared.providers.core.SlotKind.ALARM, slot + 1),
                io.github.excusemi.pulsesquared.providers.builtin.content.BuiltinContent.WAKEUP, "Wake-up alarms", value, "backup of the next wake-up"),
        ) {
            run.writing = true
            val written = writeAlarms(context, e, named)
            if (written) WriteOutcome.Done else WriteOutcome.Failed(io.github.excusemi.pulsesquared.log.StepReasons.NOT_WRITTEN)
        }
        // Another provider (or nobody) fills this alarm: left as it is, nothing to write.
        if (content is io.github.excusemi.pulsesquared.providers.core.ContentResult.Skipped) return Triple(slot, step.state, true)
        val ok = content.done
        AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: backup alarm ${slot + 1} " + (if (write.on) "%02d:%02d".format(java.util.Locale.ROOT, write.minutes / 60, write.minutes % 60) else "off") +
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

    /** [what] is at its factory value: the watch was reset, so the plan goes on it again. */
    private fun factory(what: String, run: CheckRun) {
        run.factory = true
        AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: the $what is at its factory value: the watch was reset, not a change by hand")
    }

    /** Changed on the watch (or its settings page): kept until the next planned change, said once in Recent. */
    private fun edited(context: Context, text: Int) {
        val line = context.getString(text)
        AppLog.log(LogSource.App, "Wake-up alarms${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(io.github.excusemi.pulsesquared.watch.PerWatch.acting())}: changed on the watch, kept until the next planned change")
        Events.emit(EventKind.PLUGIN_STATUS_CHANGED, Actor.app(), mapOf(EventText.MESSAGE to EventField(line), EventText.LOG to EventField("")))
    }

    fun minutesOf(t: String): Int? = Regex("""(\d{1,2}):(\d{2})""").matchEntire(t.trim())?.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }
}
