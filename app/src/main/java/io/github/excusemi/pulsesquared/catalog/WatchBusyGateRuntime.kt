package io.github.excusemi.pulsesquared.catalog

import android.content.Context
import io.github.excusemi.pulsesquared.di.appEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.io.WatchDataTap
import timber.log.Timber

/**
 * Feeds [WatchBusyGate.shared] from the library's copy of each `0x28` ([WatchDataTap.reads]: the one of a LifeLog read,
 * the setups' own reads, an `0x28` setting read, the watch's own notice), tells the library which watch is measuring
 * ([org.avmedia.gshockapi.io.WatchQuiet]), reads a measuring watch's `0x28` at the gate's gaps, sends a watch's waiting
 * changes when its hold ends, and checks the safety bound while a watch is held.
 */
object WatchBusyGateRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var bound: Job? = null

    fun install(context: Context) {
        val app = context.applicationContext
        val gate = WatchBusyGate.shared
        // The 0x28 times and the gate's hold times: monotonic, deep sleep counted (the safety bound is real time).
        org.avmedia.gshockapi.io.WatchQuiet.clock = android.os.SystemClock::elapsedRealtime
        val queue by lazy { app.appEntry().catalog().queue }
        gate.waitingCount = { w -> queue.of(w).size }
        // A change the person made, or the bit just after a message of ours (not in the quiet night): looked at sooner.
        gate.personWaits = { w -> queue.personWaits(w) }
        gate.afterMessage = { w, address ->
            OwnAlerts.shared.messagedLately(address) && io.github.excusemi.pulsesquared.utils.NightGuard.holdsNow(w) == null
        }
        gate.onSoon = { w, address -> scope.launch { soonChecks(gate, w, { linked(address) }) { watch, a -> check(app, watch, a) } } }
        // Bit 04 while the watch shows our own wake-up alert is that alert, no measurement.
        gate.ownAlert = { address -> OwnAlerts.shared.showing(address) }
        // When our alert is gone and no clear 0x28 came, the 0x28 is read again: a measurement started meanwhile holds.
        // A watch away then is read at its next link (the gate's onLink asks again).
        gate.onOwnAlert = { w, address ->
            scope.launch {
                if (afterOwnAlert({ OwnAlerts.shared.showing(address) != null }, { gate.ownPending(w) }) &&
                    whenLinked({ linked(address) }, { gate.ownPending(w) })) check(app, w, address)
            }
        }
        gate.onRelease = { w, address -> scope.launch { send(app, queue, w, address) } }
        gate.onChange = { watchBound(app, gate) }
        // Reads (LifeLog, settings, workouts) wait only for a measuring watch; a reason 4 hold is no measurement.
        org.avmedia.gshockapi.io.WatchQuiet.busy = { address -> gate.measuringAt(address) }
        // Any hold, reason 4 too: the connection setup's writes wait for a clear 0x28 ([org.avmedia.gshockapi.casio.ConnectionSetup]).
        org.avmedia.gshockapi.io.WatchQuiet.setupHeld = { address -> gate.heldAt(address) }
        // The library's own 0x28 (a LifeLog read's): the gate's verdict, its safety bound included.
        org.avmedia.gshockapi.io.WatchQuiet.verdict = { address, frame, at -> verdict(gate, address, frame, at = at) }
        // What the library left out waits in the gate's hold and runs when the watch frees.
        org.avmedia.gshockapi.io.WatchQuiet.left = { address, what -> gate.held(io.github.excusemi.pulsesquared.watch.WatchIds.of(address), what) }
        // Only that watch, and no count: a link is no check of the gaps (a link that comes and goes would reach the 10 min gap at once).
        // The link may not count as connected yet when the gate hears of it (a reason 4 hold whose clear 0x28 came
        // before): the read waits for it, so it does not fall to the next check minutes later.
        gate.onCheckNow = { w, address ->
            scope.launch { if (whenLinked({ linked(address) }, { gate.measuring(w) })) check(app, w, address) }
        }
        // The end of a hold (a clear 0x28, or the safety net): a connection setup the library held for it starts.
        gate.onFree += { _, address, _ -> if (address.isNotBlank()) org.avmedia.gshockapi.io.WatchQuiet.holdEnded(address) }
        // What waited runs now: the alarm check (the LifeLog read registers its own, BackgroundHealthSync).
        gate.onFree += { _, _, waited ->
            if (WatchBusyGate.ALARM_CHECK in waited) scope.launch {
                runCatching { io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.replan(app, "the watch is free again") }
            }
        }
        // The workout read the library left out.
        gate.onFree += { _, address, waited ->
            if (WatchBusyGate.WORKOUTS in waited && address.isNotBlank()) scope.launch {
                runCatching {
                    io.github.excusemi.pulsesquared.data.repository.Watches.of(address)?.let { w ->
                        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.Workouts, "Workout read: the watch is free again, read now")
                        @Suppress("DEPRECATION") w.downloadWorkouts(userAsked = false)
                    }
                }
            }
        }
        scope.launch {
            runCatching { WatchDataTap.reads.collect { onRead(gate, it) } }.onFailure { Timber.w(it, "Watch busy gate: reads stopped") }
        }
    }

    /** The gate's verdict on an `0x28` [frame] of [address] the library read at [at] (null: now): measuring now (a let-go bit is not). */
    fun verdict(
        gate: WatchBusyGate, address: String, frame: ByteArray?,
        keyOf: (String) -> String = io.github.excusemi.pulsesquared.watch.WatchIds::of, at: Long? = null,
    ): Boolean {
        if (address.isBlank()) return false
        frame?.let { if (at == null) gate.onCondition(keyOf(address), address, it) else gate.onCondition(keyOf(address), address, it, at) }
        return gate.measuringAt(address)
    }

    /**
     * Waits until [linked] (looked at every [stepMs], at most [waitMs]) while [measuring] holds. True when both hold
     * then: the `0x28` is read now.
     */
    suspend fun whenLinked(linked: () -> Boolean, measuring: () -> Boolean, waitMs: Long = LINK_WAIT_MS, stepMs: Long = 250L): Boolean {
        var waited = 0L
        while (runCatching(measuring).getOrDefault(false) && !runCatching(linked).getOrDefault(false) && waited < waitMs) {
            delay(stepMs)
            waited += stepMs
        }
        return runCatching(measuring).getOrDefault(false) && runCatching(linked).getOrDefault(false)
    }

    /**
     * Waits while [showing] (looked at every [stepMs]); true when [pending] still holds then: the bit that was our alert
     * has not cleared, so the `0x28` is read again.
     */
    suspend fun afterOwnAlert(showing: () -> Boolean, pending: () -> Boolean, stepMs: Long = OWN_STEP_MS): Boolean {
        while (runCatching(pending).getOrDefault(false) && runCatching(showing).getOrDefault(false)) delay(stepMs)
        return runCatching(pending).getOrDefault(false)
    }

    /**
     * The sooner checks of [watch], each when it is due, until they are over, the watch is free or its link is gone (its
     * next link begins them again, the gate's onLink).
     */
    suspend fun soonChecks(gate: WatchBusyGate, watch: String, linked: () -> Boolean, check: suspend (watch: String, address: String) -> Unit) {
        while (true) {
            delay((gate.soonInMs(watch) ?: return).coerceAtLeast(SOON_STEP_MS))
            if (!runCatching(linked).getOrDefault(false)) return
            gate.dueChecks(connected = { a -> a == gate.state()[watch]?.address }).forEach { (w, a) -> check(w, a) }
        }
    }

    private fun linked(address: String): Boolean = address.isNotBlank() && io.github.excusemi.pulsesquared.data.repository.Watches.connected(address)

    /** The kinds of [WatchDataTap.Read] that are a whole `0x28`. */
    private val CONDITIONS = setOf("condition", "notice", "answer")

    /** One read of the library: a `0x28` answer or notice. */
    fun onRead(gate: WatchBusyGate, read: WatchDataTap.Read, keyOf: (String) -> String = io.github.excusemi.pulsesquared.watch.WatchIds::of) {
        val address = read.watch.takeIf { it.isNotBlank() } ?: return
        val condition = read.kind in CONDITIONS || read.kind == "setting" && read.code == WatchBusyGate.CODE
        if (condition && org.avmedia.gshockapi.io.WatchCondition.timeChanged(read.raw) == true) {
            io.github.excusemi.pulsesquared.watchreset.WatchResets.timeFlagged(keyOf(address))
        }
        when (read.kind) {
            in CONDITIONS -> gate.onCondition(keyOf(address), address, read.raw, read.at)
            "setting" -> if (read.code == WatchBusyGate.CODE) gate.onCondition(keyOf(address), address, read.raw, read.at)
        }
    }

    /** [watch] is free again: its waiting changes, the old settings of a reset, a face it did not take meanwhile, and the time. */
    internal suspend fun send(app: Context, queue: SettingQueue, watch: String, address: String) {
        if (address.isBlank()) return
        runCatching {
            io.github.excusemi.pulsesquared.watch.PerWatch.onWatch(address) {
                queue.sendTo(watch) { io.github.excusemi.pulsesquared.data.repository.Watches.connected(address) }
                io.github.excusemi.pulsesquared.watchreset.WatchResetRunner.resume(address)
                io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.freed(app)
            }
        }.onFailure { Timber.w(it, "Watch busy gate: sending the waiting changes failed") }
        // The time after a change of the phone's clock or of summer time, left out while the watch was busy.
        runCatching { io.github.excusemi.pulsesquared.time.PhoneClock.sendIfPending(app, address) }
            .onFailure { Timber.w(it, "Watch busy gate: the time was not sent") }
        io.github.excusemi.pulsesquared.time.DstFollow.freed(address)
    }

    /** The `0x28` of a measuring watch, on its link (nothing else is read): its answer goes to the gate through the tap. */
    private suspend fun check(app: Context, watch: String, address: String) {
        if (address.isBlank() || !io.github.excusemi.pulsesquared.data.repository.Watches.connected(address)) return
        runCatching {
            val repository = app.appEntry().repository()
            repository.onWatch(address) { repository.watchCondition(CHECK_MS) }
        }.onFailure { Timber.w(it, "Watch busy gate: the 0x28 check of $watch failed") }
    }

    @Synchronized
    private fun watchBound(app: Context, gate: WatchBusyGate) {
        if (bound?.isActive == true || !gate.anyHeld()) return
        bound = scope.launch {
            while (gate.anyHeld()) {
                delay(60_000L)
                gate.state().keys.forEach(gate::checkBound)
                gate.dueChecks(connected = ::linked).forEach { (w, a) -> check(app, w, a) }
            }
        }
    }

    private const val CHECK_MS = 5_000L
    private const val SOON_STEP_MS = 100L
    private const val OWN_STEP_MS = 15_000L

    /** How long a read at a new link waits for the link to count as connected. */
    const val LINK_WAIT_MS = 30_000L
}
