package io.github.excusemi.pulsesquared.ui.health

import io.github.excusemi.pulsesquared.watchvalues.HealthReadReasons
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.Outcome
import io.github.excusemi.pulsesquared.events.OutcomeStatus
import io.github.excusemi.pulsesquared.log.EventText
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.zones.WorkoutReads
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import org.avmedia.gshockapi.model.StepCounterData
import org.avmedia.gshockapi.io.WatchExchange
import io.github.excusemi.pulsesquared.ui.actions.WatchActions
import timber.log.Timber
import io.github.excusemi.pulsesquared.watch.CurrentWatch

/**
 * Reads the DW-H5600 LifeLog by itself when the watch connects and then every period of the setting while it stays
 * connected (no Health screen needed).
 * The result goes to [H5600Session], which starts the Home Assistant push.
 * Failures are only logged.
 */
@Singleton
class BackgroundHealthSync @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val api: GShockRepository,
    private val pluginHub: io.github.excusemi.pulsesquared.plugins.PluginHub,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + io.github.excusemi.pulsesquared.log.WorkTime("health reads"))

    // The last read and the failure back-off are each watch's own: another watch's failure never delays it.
    private val watches by lazy { AppStores.watchStore(context) }

    /** The last read and back-off of the watch with key [key]: taken when its read starts, never from the focus at its end. */
    private fun storeOf(key: String) = object : HealthReadStore {
        override var lastSuccessMs: Long
            get() = watches.get(key, KEY_OK)?.value?.toLongOrNull() ?: 0L
            set(v) = watches.put(key, KEY_OK, v.toString())
        override var lastFailureMs: Long
            get() = watches.get(key, KEY_FAIL)?.value?.toLongOrNull() ?: 0L
            // Every good read says 0 again: written only when that is new.
            set(v) { if (v != lastFailureMs) watches.put(key, KEY_FAIL, v.toString()) }
    }

    private fun schedulerOf(key: String) = HealthReadScheduler(
        // Its own transfer flag: another watch's read never makes it busy.
        storeOf(key), System::currentTimeMillis, H5600Session.inFlightOf(key),
        // One read for everything: every minute in an app workout, every 4 min in a wake-up window, else the setting's
        // period. A watch in a measurement screen is not read at all ([measuring]): never faster for it.
        intervalMs = { WorkoutReads.interval(WakeWindowReads.interval(intervalMinutes(context) * 60_000L, WakeWindowReads.active)) },
        // While the wake-up alarm rings or asks, and just before it asks, no read starts ([WakeWindowReads.paused]).
        busy = { WakeWindowReads.paused() || WatchExchange.mutex.isLocked || io.github.excusemi.pulsesquared.data.repository.Watches.anyTransfer() || WatchActions.isRunning },
    )

    /** The newest trusted heart rate in the last read of the watch [key] (epoch ms); null without one. */
    private fun heartRateAt(key: String): Long? = H5600Session.dataOf(key)?.h5600?.heartRateSlots.orEmpty()
        .filter { it.bpm > 0 && io.github.excusemi.pulsesquared.history.HrTrust.trusted(it.reliability) }
        .maxOfOrNull { it.time }?.atZone(java.time.ZoneId.systemDefault())?.toInstant()?.toEpochMilli()

    private val questionRead = QuestionRead(
        watches = { QuestionRead.wornFirst(io.github.excusemi.pulsesquared.watch.PerWatch.linked(), System.currentTimeMillis()) { heartRateAt(keyOf(it)) } },
        connected = { it in io.github.excusemi.pulsesquared.watch.PerWatch.live() },
        readSince = { watch, since -> storeOf(keyOf(watch)).lastSuccessMs >= since },
        // In its own work: the question moving on (the steps it finds) never cuts a read off.
        read = { watch ->
            // Left for the watch's next link: that link reads at once ([readIfLeft]).
            if (waitsForNextLink(keyOf(watch))) HealthReadScheduler.Outcome.BUSY
            else scope.async { runCatching { run(watch, now = true) }.getOrNull() }.await()
        },
    )

    init {
        // A watch that was in a measurement or exercise screen is free again: the read that waited runs now.
        io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.onFree += { _, address, waited ->
            if (io.github.excusemi.pulsesquared.catalog.WatchBusyGate.LIFELOG in waited && address.isNotBlank()) readSoon(address)
        }
        // The watch's own 0x28 with LifeLog data waiting (b9 bit 01): read it now ([LifeLogTriggers]).
        scope.launch {
            runCatching {
                org.avmedia.gshockapi.io.WatchDataTap.reads.collect { r -> LifeLogTriggers.onRead(r) { address -> readSoon(address) } }
            }.onFailure { Timber.w(it, "LifeLog triggers: reads stopped") }
        }
        // Before the awake check asks "Are you awake?" the watch is read once more ([QuestionRead]); nothing runs without a
        // question ahead. A sign moves or ends the question: the wait for the old one stops, a read that runs goes on.
        scope.launch { WakeWindowReads.asks.collectLatest { askAt -> if (askAt != 0L) aroundQuestion { before(askAt) } } }
        // And once while the question is open, before the buzz that follows it.
        scope.launch { WakeWindowReads.asked.collectLatest { asked -> if (asked != 0L) aroundQuestion { during(asked) } } }
        // An always-connected watch stays connected, so connections alone are rare: check every minute whether a read is due.
        // In Doze this delay stretches; [HealthReadWorker] is the job that still runs then.
        scope.launch {
            while (isActive) {
                delay(TICK_MS)
                // Each connected always-connected watch, its own read and its own back-off.
                io.github.excusemi.pulsesquared.watch.PerWatch.live().forEach { runIfDue(it) }
            }
        }
    }

    /** A wait of [QuestionRead], never thrown out of its collector (that would end the process): an App log failure instead. */
    private suspend fun aroundQuestion(work: suspend QuestionRead.() -> Unit) {
        try {
            questionRead.work()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            io.github.excusemi.pulsesquared.log.AppLog.failure(io.github.excusemi.pulsesquared.log.LogSource.App, "Health read: the read around \"Are you awake?\" failed", e)
        }
    }

    /** Called when the session of [watch] is Ready and when it asks for its actions. */
    fun onConnection(watch: String) {
        if (!readIfLeft(watch)) scope.launch { runIfDue(watch) }
    }

    /**
     * A new link of [watch]: a read left for it (the watch was busy, or the link dropped while it waited) runs now, due
     * or not. While the link's setup or another exchange holds the watch it is tried again ([leftRead]); a read that
     * never ran keeps the mark for the link after.
     */
    fun readIfLeft(watch: String): Boolean {
        val key = keyOf(watch)
        if (!nextLink.remove(key)) return false
        scope.launch {
            val ran = leftRead({ runCatching { run(watch, now = true) }.getOrNull() }, { delay(ASKED_RETRY_MS) }, readAlready = { readOnThisLink(watch, key) })
            if (!ran) nextLink += key
        }
        return true
    }

    /** A LifeLog of [key] stored on [watch]'s current link minutes ago (by any read): said once, the left read is that one. */
    private fun readOnThisLink(watch: String, key: String): Boolean {
        val at = H5600Session.storedAtOf(key)
        val now = System.currentTimeMillis()
        if (!readOnLink(at, io.github.excusemi.pulsesquared.session.LinkKeeper.upSince(watch), now)) return false
        val ago = (now - (at ?: now)) / 1000
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.Health, "Health read left for this link: not read again, ${nameOf(watch) ?: key} was read on it $ago s ago")
        return true
    }


    /**
     * The read of [watch] when one is due, started here and not in the caller: a caller that stops waiting
     * ([HealthReadWorker] after its 8 minutes) does not end a read that may take [HEALTH_READ_LIMIT_MS].
     */
    fun startIfDue(watch: String): kotlinx.coroutines.Job = scope.launch { runIfDue(watch) }

    /**
     * The read of a connection of [watch] (its address), when due, waited for (the first read after a connection fills the watch's card). It runs as that watch's work, and
     * its data, back-off and last line are stored under the watch taken here, whichever watch is focused meanwhile.
     */
    suspend fun runIfDue(watch: String) {
        // Never thrown out of a launch (that ends the minute tick and the process): an App log failure instead.
        try {
            run(watch, now = false)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            io.github.excusemi.pulsesquared.log.AppLog.failure(io.github.excusemi.pulsesquared.log.LogSource.App, "Health read: the check of a watch failed", e)
        }
    }

    /** One read of [watch] (its address); [now]: whether or not it is due. Null when the watch has no link. */
    private suspend fun run(watch: String, now: Boolean): HealthReadScheduler.Outcome? {
        if (measuring(keyOf(watch))) return HealthReadScheduler.Outcome.NOT_DUE
        return api.onWatch(watch) { runIfDueOn(watch, keyOf(watch), nameOf(watch), now) }
    }

    /**
     * The watch with key [key] is in a measurement or exercise screen (0x28 b8 bit 04): no read starts, the gate notes
     * that it waits (one line) and runs it when the watch is free again ([io.github.excusemi.pulsesquared.catalog.WatchBusyGate.onFree]).
     */
    private fun measuring(key: String): Boolean = skipsWhileMeasuring(io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared, key)

    /** The morning read of [address] ([io.github.excusemi.pulsesquared.utils.QuietNight]): now, due or not. */
    fun readNow(address: String) {
        scope.launch { runCatching { run(address, now = true) } }
    }

    /**
     * A read of [address] now, due or not ([LifeLogTriggers]: the watch asked for it, or the second read after a long
     * gap), as its own work (the caller does not wait). While another read or exchange runs it is tried again every
     * [ASKED_RETRY_MS], at most [ASKED_TRIES] times. One such read waits per watch; a trigger that comes while it reads
     * is a read after it.
     */
    private fun readSoon(address: String) {
        if (!pending.add(address)) return
        scope.launch {
            for (i in 1..ASKED_TRIES) {
                // No longer pending once it starts: a trigger during this read is one more read after it.
                pending.remove(address)
                val out = runCatching { run(address, now = true) }.getOrNull()
                if (out != HealthReadScheduler.Outcome.BUSY || i == ASKED_TRIES) return@launch
                // Another trigger waits already: that one reads.
                if (!pending.add(address)) return@launch
                if (i == 1) LifeLogTriggers.waits(keyOf(address))
                delay(ASKED_RETRY_MS)
            }
        }
    }

    /** Watches with a read of [readSoon] that waits to start. */
    private val pending: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private fun keyOf(watch: String): String = if (watch.isBlank()) CurrentWatch.key() else io.github.excusemi.pulsesquared.watch.WatchIds.of(watch)

    private fun nameOf(watch: String): String? = io.github.excusemi.pulsesquared.session.WatchLabel.of(watch)

    private suspend fun runIfDueOn(address: String, key: String, name: String?, now: Boolean): HealthReadScheduler.Outcome {
        val before = H5600Session.lastReadOf(key)
        var request: Event? = null
        var startedAt: Long? = null
        val previousOk = storeOf(key).lastSuccessMs
        val outcome = schedulerOf(key).onConnection(io.github.excusemi.pulsesquared.watchvalues.WatchCaps.has(org.avmedia.gshockapi.driver.Keys.LIFELOG), now) {
            request = Events.request(EventKind.WATCH_HEALTH_READ_REQUESTED, ACTOR, watch = key.ifBlank { null })
            startedAt = Events.clock()
            read(before, key, address)
        }
        if (outcome == HealthReadScheduler.Outcome.NOT_DUE || outcome == HealthReadScheduler.Outcome.OFF) return outcome
        val req = request
        val failure = failures[key]
        // The first read that ran after a stall's follow-up was planned is that follow-up (a new link may have run it).
        val afterStall = outcome != HealthReadScheduler.Outcome.BUSY && afterStallRead.remove(key)
        if (afterStall) nextLink.remove(key)
        if (afterStall && outcome == HealthReadScheduler.Outcome.FAILED && failure != HealthReadReasons.NEXT_LINK) {
            // What the stalled read kept is stored; the rest is the next read's. No failed sync, no warning.
            Timber.i("Background health read of ${name ?: key}: follow-up after a stall without data ($failure)")
            LifeLogTriggers.afterStallFailed(key, failure)
            if (req != null) Events.result(req, Outcome(OutcomeStatus.SKIPPED, null, failure), startedAt = startedAt)
            stoppedEarly.remove(key)
            return outcome
        }
        if (failure == HealthReadReasons.NEXT_LINK) {
            // Expected (the watch's busy state, a link that ended first): no failure in Recent or the sync counts.
            Timber.i("Background health read of ${name ?: key}: left for the next link")
            if (req != null) Events.result(req, Outcome(OutcomeStatus.SKIPPED, null, failure), startedAt = startedAt)
            return outcome
        }
        Timber.i("Background health read of ${name ?: key}: $outcome")
        val result = healthResult(outcome, before, H5600Session.dataOf(key), failure)
        if (req != null && result != null) {
            Events.result(req, result.first, result.second, startedAt = startedAt, executedAt = Events.clock().takeIf { outcome == HealthReadScheduler.Outcome.OK })
        }
        if (outcome == HealthReadScheduler.Outcome.OK || outcome == HealthReadScheduler.Outcome.FAILED) {
            // One sync attempt: its App log line and the Device tab's count.
            io.github.excusemi.pulsesquared.session.Syncs.record(
                io.github.excusemi.pulsesquared.session.SyncKind.HEALTH, outcome == HealthReadScheduler.Outcome.OK,
                startedAt?.let { Events.clock() - it } ?: 0L, failure, watch = name,
                partial = PARTIAL.takeIf { outcome == HealthReadScheduler.Outcome.OK && key in stoppedEarly },
            )
            watches.put(key, KEY_LINE, "${LocalTime.now().withNano(0)} $outcome")
            // Reads the watch's notices start that bring nothing new make its notices wait (LifeLogTriggers).
            LifeLogTriggers.readDone(key, newData = outcome == HealthReadScheduler.Outcome.OK && result?.second.orEmpty().isNotEmpty())
        }
        // The success before this one long ago and the 0x28 read after it still has LifeLog waiting: one more read, as its
        // own work (the watch's rest, the night). The 0x28 is read only after such a gap. After a read that stopped early
        // it waits ([readAfterStall]); at most one such read per watch in 5 min ([LifeLogTriggers.skipAfterEarlyStop]).
        val early = stoppedEarly.remove(key)
        if (outcome == HealthReadScheduler.Outcome.OK && LifeLogTriggers.gapOver(previousOk) && !LifeLogTriggers.skipAfterEarlyStop(key, early)) {
            val condition = runCatching { api.watchCondition(CONDITION_MS) }.getOrNull()
            if (LifeLogTriggers.followUp(key, previousOk, condition)) {
                if (early) readAfterStall(address, key) else readSoon(address)
            }
        }
        return outcome
    }

    /** Watches (by key) whose next read is the follow-up after a stall ([readAfterStall]). */
    private val afterStallRead: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * The follow-up read after a stall: [LifeLogTriggers.AFTER_STALL_WAIT_MS] later, or at the next link when the watch
     * ends this one first (it does about a minute after a transfer). Not at once: the watch then answered every poll "in
     * preparation".
     */
    private fun readAfterStall(address: String, key: String) {
        afterStallRead += key
        nextLink += key
        scope.launch {
            delay(LifeLogTriggers.AFTER_STALL_WAIT_MS)
            // Taken by a new link's read already.
            if (!nextLink.remove(key)) return@launch
            val ran = leftRead({ runCatching { run(address, now = true) }.getOrNull() }, { delay(ASKED_RETRY_MS) })
            if (!ran) nextLink += key
        }
    }

    /** Why each watch's last read failed, in a few words (the Recent line), by its key: one watch's read never clears another's. */
    private val failures = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Watches whose last read stopped early (only the blocks the watch confirmed), by key. */
    private val stoppedEarly: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private suspend fun read(before: StepCounterData?, key: String, address: String): Boolean {
        failures.remove(key)
        stoppedEarly.remove(key)
        val data = try {
            awaitHealthRead { api.getStepCount() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            failures[key] = HealthReadReasons.ERROR
            throw e
        }
        if (data == null) { failures[key] = HealthReadReasons.NO_ANSWER; return false }
        if (data.atNextLink == StepCounterData.NEXT_LINK_MEASURING) {
            // Ended before START: read when the watch is free again, not at the next link. The gate holds already: it
            // gave the library its verdict ([org.avmedia.gshockapi.io.WatchQuiet]); no made-up frame, so a reason 4
            // hold never turns into a measurement here.
            failures[key] = HealthReadReasons.NEXT_LINK
            io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.held(key, io.github.excusemi.pulsesquared.catalog.WatchBusyGate.LIFELOG)
            return false
        }
        data.atNextLink?.let { why ->
            failures[key] = HealthReadReasons.NEXT_LINK
            nextLink += key
            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.Health, "Health read: $why, read at the next link")
            // A busy watch refuses writes until it ends the link: they wait for the next one.
            if (why == StepCounterData.NEXT_LINK_BUSY) io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.busyUntilLink(key, address)
            return false
        }
        if (data.h5600 == null) { failures[key] = HealthReadReasons.NO_DATA; return false }
        // Before the store: storing starts the values read whose line then leaves these steps out.
        io.github.excusemi.pulsesquared.log.RecentStepsMark.set(newSteps(before, data))
        H5600Session.store(data, key)
        if (data.stoppedEarly) stoppedEarly += key
        return true
    }

    companion object {
        /**
         * Watches (by key) whose last read was left for their next link ([StepCounterData.atNextLink]): any caller's
         * read marks it ([leftForNextLink]), not only this one's.
         */
        private val nextLink: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** The LifeLog read of [key] was left for the next link (a busy watch, a dropped link): that link reads at once. */
        fun leftForNextLink(key: String) { if (key.isNotBlank()) nextLink += key }

        /** Whether a read of [key] waits for its next link. */
        fun waitsForNextLink(key: String): Boolean = key in nextLink

        /**
         * Whether a LifeLog read of [key] (any: the interval's, a notice's, one left for the link, the follow-up after a
         * stall) is left out now: the watch is in a measurement screen. It waits in [gate] (one line) and runs when the
         * watch is free; nothing reaches the watch meanwhile, so a retry loop around it costs no traffic.
         */
        fun skipsWhileMeasuring(gate: io.github.excusemi.pulsesquared.catalog.WatchBusyGate, key: String): Boolean {
            if (key.isBlank() || !gate.measuring(key)) return false
            gate.held(key, io.github.excusemi.pulsesquared.catalog.WatchBusyGate.LIFELOG)
            return true
        }

        const val KEY_OK = "health_bg_last_ok_ms"
        const val KEY_FAIL = "health_bg_last_fail_ms"
        const val KEY_LINE = "health_bg_last_line"
        const val KEY_INTERVAL_MIN = "health_bg_interval_min"
        private const val TICK_MS = 60_000L
        private const val ASKED_TRIES = 10
        private const val ASKED_RETRY_MS = 30_000L
        private const val CONDITION_MS = 5_000L

        /** Why a read that stopped early is a partial sync (the App log line). */
        /** A LifeLog read stored on the current link this recently stands for a read left for that link. */
        const val RECENT_ON_LINK_MS = 5 * 60_000L

        /** Whether a LifeLog read stored at [storedAtMs] was on the link up since [linkUpMs] and less than [withinMs] before [now]. */
        fun readOnLink(storedAtMs: Long?, linkUpMs: Long?, now: Long, withinMs: Long = RECENT_ON_LINK_MS): Boolean =
            storedAtMs != null && linkUpMs != null && storedAtMs >= linkUpMs && now - storedAtMs < withinMs

        const val PARTIAL = "stalled: only the blocks the watch confirmed are kept, the rest stays on the watch" // matched, not shown: the App log line's words

        /**
         * A read left for the next link: [attempt] (null without a link) is tried again after [wait] while the watch is
         * busy, at most [tries] times. True when a read ran (whatever its outcome), or [readAlready] says another read of
         * this link did it; false when it never got the watch.
         */
        suspend fun leftRead(
            attempt: suspend () -> HealthReadScheduler.Outcome?, wait: suspend () -> Unit, tries: Int = ASKED_TRIES,
            readAlready: () -> Boolean = { false },
        ): Boolean {
            for (i in 1..tries) {
                // Another read of this link (the screen's) stored the LifeLog meanwhile: that was the read left for it.
                if (readAlready()) return true
                val out = attempt() ?: return false
                if (out != HealthReadScheduler.Outcome.BUSY) return true
                if (i < tries) wait()
            }
            return false
        }

        /** The last background read of the connected (else the last) watch, for the Health screen. */
        fun lastLine(context: Context): String? =
            AppStores.watchStore(context).get(CurrentWatch.keyOrLast(context), KEY_LINE)?.value

        /** The background read period in minutes (Settings), 0 = off; 15 when never set. */
        fun intervalMinutes(context: Context): Int =
            LocalDataStorage.get(context, KEY_INTERVAL_MIN)?.toIntOrNull()?.takeIf { it in HealthReadScheduler.CHOICES_MIN }
                ?: (HealthReadScheduler.DEFAULT_INTERVAL_MS / 60_000L).toInt()

        fun setIntervalMinutes(context: Context, minutes: Int) {
            LocalDataStorage.put(context, KEY_INTERVAL_MIN, minutes.toString())
            // The periodic job follows the setting (off cancels it).
            HealthReadWorker.schedule(context, minutes)
        }

        /** The actor of the background reads: the app's health part. */
        val ACTOR = Actor.app("Health")

        /**
         * A background read's result event: its outcome, and as fields only what is new in [after] against [before]
         * (the new steps, a new night); a failure says [why]. Null for a read that did not run. Pure.
         */
        fun healthResult(
            outcome: HealthReadScheduler.Outcome, before: StepCounterData?, after: StepCounterData?, why: String? = null,
        ): Pair<Outcome, Map<String, EventField>>? = when (outcome) {
            HealthReadScheduler.Outcome.OK -> Outcome(OutcomeStatus.OK) to newFields(before, after)
            HealthReadScheduler.Outcome.FAILED -> Outcome(OutcomeStatus.FAILED, null, why) to emptyMap()
            else -> null
        }

        /**
         * The Recent row of a background read, as rendered from its result event ("Health: +1,240 steps, new night 6 h
         * 28 (score 54)"); null for a read that did not run or brought nothing new.
         */
        fun recentLine(
            outcome: HealthReadScheduler.Outcome, before: StepCounterData?, after: StepCounterData?, why: String? = null,
        ): Pair<io.github.excusemi.pulsesquared.log.RecentKind, String>? {
            val (o, f) = healthResult(outcome, before, after, why) ?: return null
            val kind = if (o.status == OutcomeStatus.FAILED) EventKind.WATCH_HEALTH_READ_FAILED else EventKind.WATCH_HEALTH_READ_DONE
            val e = Event("", kind, ACTOR, 0L, "UTC", outcome = o, fields = f)
            return EventText.line(e)?.let { EventText.look(e) to it }
        }

        /** True when [after] brings new steps: today's first ones, or more than [before] on the same day. */
        fun newSteps(before: StepCounterData?, after: StepCounterData): Boolean {
            val steps = after.currentDaySteps ?: return false
            val old = sameDaySteps(before, after)
            return if (old == null) steps > 0 else steps > old
        }

        /** [before]'s steps when it is of [after]'s day; null on another day or without them. */
        private fun sameDaySteps(before: StepCounterData?, after: StepCounterData): Int? {
            val sameDay = before?.timestamp?.toLocalDate() != null && before.timestamp?.toLocalDate() == after.timestamp?.toLocalDate()
            return before?.currentDaySteps?.takeIf { sameDay }
        }

        /** What is new in [after]: the steps (added, or today's on a new day) and a new night. */
        private fun newFields(before: StepCounterData?, after: StepCounterData?): Map<String, EventField> {
            after ?: return emptyMap()
            val out = LinkedHashMap<String, EventField>()
            if (newSteps(before, after)) {
                val steps = after.currentDaySteps!!
                val old = sameDaySteps(before, after)
                out[EventText.STEPS_TODAY] = EventField(steps.toLong(), unit = "steps")
                if (old != null) out[EventText.STEPS_ADDED] = EventField((steps - old).toLong(), unit = "steps")
            }
            val night = after.h5600?.sleep?.night?.takeIf { !it.isEmpty }
            if (night != null && night.date != before?.h5600?.sleep?.night?.date) {
                out[EventText.NIGHT_DATE] = EventField(night.date.toString())
                night.totalSleepMinutes?.let { out[EventText.NIGHT_MINUTES] = EventField(it.toLong(), unit = "min") }
                night.sleepScore?.let { out[EventText.NIGHT_SCORE] = EventField(it.toLong()) }
            }
            return out
        }
    }
}
