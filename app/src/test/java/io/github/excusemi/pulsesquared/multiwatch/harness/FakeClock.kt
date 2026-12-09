package io.github.excusemi.pulsesquared.multiwatch.harness

import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.session.LinkKeeper
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler

/**
 * One clock for a test: [now] is [startMs] plus the virtual time of [scheduler], so a coroutine's delay and the wall
 * clock the code reads move together. [install] puts it behind the clocks the app reads by a seam (the link keeper's
 * let-go window, the App log's time); a pure function that takes `now` gets [now] itself (SyncVisits.run, the rules'
 * dwell). [uninstall] gives the real clocks back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FakeClock(val startMs: Long = 1_795_551_600_000L, val scheduler: TestCoroutineScheduler = TestCoroutineScheduler()) {
    /** Extra wall-clock time on top of the scheduler's (a jump the coroutines do not see, as after a phone's sleep). */
    @Volatile private var jumpMs = 0L

    val dispatcher = StandardTestDispatcher(scheduler)

    fun now(): Long = startMs + scheduler.currentTime + jumpMs

    /** Moves the time by [ms]: the delays that end meanwhile run. */
    fun advance(ms: Long) {
        scheduler.advanceTimeBy(ms)
        scheduler.runCurrent()
    }

    /** Moves only the wall clock (no delay runs). */
    fun jump(ms: Long) { jumpMs += ms }

    fun install(): FakeClock = apply {
        LinkKeeper.clock = ::now
        AppLog.clock = ::now
        io.github.excusemi.pulsesquared.sync.HeldVisits.clock = ::now
    }

    fun uninstall() {
        LinkKeeper.clock = System::currentTimeMillis
        AppLog.clock = System::currentTimeMillis
        io.github.excusemi.pulsesquared.sync.HeldVisits.clock = System::currentTimeMillis
    }
}
