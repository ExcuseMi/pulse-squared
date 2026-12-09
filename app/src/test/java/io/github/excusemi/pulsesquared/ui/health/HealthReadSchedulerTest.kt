package io.github.excusemi.pulsesquared.ui.health

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.excusemi.pulsesquared.ui.health.HealthReadScheduler.Outcome

class HealthReadSchedulerTest {
    private class Mem : HealthReadStore {
        override var lastSuccessMs = 0L
        override var lastFailureMs = 0L
    }

    private var now = 10_000_000L
    private val store = Mem()
    private val s = HealthReadScheduler(store, { now })
    private var reads = 0

    private suspend fun connect(h5600: Boolean = true, ok: Boolean = true) =
        s.onConnection(h5600) { reads++; ok }

    @Test fun readsWhenDueOnConnection() = runTest {
        assertEquals(Outcome.OK, connect()); assertEquals(1, reads)
    }

    @Test fun defaultPeriodIs15Minutes() = runTest {
        assertEquals(15 * 60_000L, HealthReadScheduler.DEFAULT_INTERVAL_MS)
        connect(); now += 14 * 60_000L
        assertEquals(Outcome.NOT_DUE, connect()); assertEquals(1, reads)
        now += 2 * 60_000L
        assertEquals(Outcome.OK, connect()); assertEquals(2, reads)
    }

    @Test fun periodFollowsTheSettingAndOffReadsNothing() = runTest {
        var minutes = 30L
        val sched = HealthReadScheduler(store, { now }, intervalMs = { minutes * 60_000L })
        sched.onConnection(true) { reads++; true }
        now += 20 * 60_000L
        assertEquals(Outcome.NOT_DUE, sched.onConnection(true) { reads++; true })
        minutes = 0L; now += 60 * 60_000L
        assertEquals(Outcome.OFF, sched.onConnection(true) { reads++; true }); assertEquals(1, reads)
    }

    @Test fun fiveMinutesIsAChoiceAndReadsEveryFiveMinutes() = runTest {
        assertEquals(listOf(5, 15, 30, 60, 0), HealthReadScheduler.CHOICES_MIN)
        val sched = HealthReadScheduler(store, { now }, intervalMs = { 5 * 60_000L })
        sched.onConnection(true) { reads++; true }
        now += 4 * 60_000L
        assertEquals(Outcome.NOT_DUE, sched.onConnection(true) { reads++; true })
        now += 60_000L
        assertEquals(Outcome.OK, sched.onConnection(true) { reads++; true }); assertEquals(2, reads)
    }

    @Test fun aReadAskedForNowIgnoresThePeriodTheSettingAndTheBackOffButNotBusy() = runTest {
        var busy = false
        val sched = HealthReadScheduler(store, { now }, intervalMs = { 0L }, busy = { busy })
        sched.onConnection(true) { reads++; true }
        assertEquals(Outcome.OFF, sched.onConnection(true) { reads++; true })
        assertEquals(Outcome.FAILED, sched.onConnection(true, now = true) { reads++; false })
        assertEquals(Outcome.OK, sched.onConnection(true, now = true) { reads++; true })
        busy = true
        assertEquals(Outcome.BUSY, sched.onConnection(true, now = true) { reads++; true })
        assertEquals(3, reads)
    }

    @Test fun skippedWhileAWatchActionOrExchangeRuns() = runTest {
        var busy = true
        val sched = HealthReadScheduler(store, { now }, busy = { busy })
        assertEquals(Outcome.BUSY, sched.onConnection(true) { reads++; true }); assertEquals(0, reads)
        busy = false
        assertEquals(Outcome.OK, sched.onConnection(true) { reads++; true }); assertEquals(1, reads)
    }

    @Test fun aRunningReadIsNeverJoinedByASecond() = runTest(UnconfinedTestDispatcher()) {
        val shared = AtomicBoolean(false)
        val a = HealthReadScheduler(store, { now }, shared)
        val b = HealthReadScheduler(Mem(), { now }, shared)
        val gate = CompletableDeferred<Unit>()
        val first = launch { a.onConnection(true) { reads++; gate.await(); true } }
        assertEquals(Outcome.BUSY, b.onConnection(true) { reads++; true }); assertEquals(1, reads)
        gate.complete(Unit); first.join()
    }

    @Test fun notTwiceAtOnce() = runTest(UnconfinedTestDispatcher()) {
        val gate = CompletableDeferred<Unit>()
        val first = launch { s.onConnection(true) { reads++; gate.await(); true } }
        assertEquals(Outcome.BUSY, connect()); assertEquals(1, reads)
        gate.complete(Unit); first.join()
    }

    @Test fun failedReadRetriesAfter5Minutes() = runTest {
        assertEquals(Outcome.FAILED, connect(ok = false))
        now += 4 * 60_000L
        assertEquals(Outcome.NOT_DUE, connect()); assertEquals(1, reads)
        now += 2 * 60_000L
        assertEquals(Outcome.OK, connect()); assertEquals(2, reads)
    }

    @Test fun thrownReadCountsAsFailure() = runTest {
        assertEquals(Outcome.FAILED, s.onConnection(true) { error("boom") })
    }

    @Test fun skippedForOtherModels() = runTest {
        assertEquals(Outcome.SKIPPED_MODEL, connect(h5600 = false)); assertEquals(0, reads)
    }

    /**
     * The app's own screens show the read (opening a page reads nothing): a watch without plugins is read too, and a
     * watch never read yet is read at its first connection even with the setting off (its card fills by itself).
     */
    @Test fun aWatchWithoutPluginsIsReadAndTheFirstReadRunsEvenWhenOff() = runTest {
        val off = HealthReadScheduler(store, { now }, intervalMs = { 0L })
        assertEquals(Outcome.OK, off.onConnection(true) { reads++; true }); assertEquals(1, reads)
        now += 60 * 60_000L
        assertEquals(Outcome.OFF, off.onConnection(true) { reads++; true }); assertEquals(1, reads)
    }

    /** A cancelled read (the caller's time was over) counted as failed: the next one waited its 5 minutes. */
    @Test fun aCancelledReadIsNotAFailureAndTheCallerHearsIt() = runTest {
        val started = CompletableDeferred<Unit>()
        var outcome: Outcome? = null
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            outcome = s.onConnection(true) { started.complete(Unit); CompletableDeferred<Boolean>().await() }
        }
        started.await()
        job.cancel()
        job.join()
        assertTrue("the caller was cancelled, not told FAILED ($outcome)", job.isCancelled && outcome == null)
        assertEquals("no failure kept", 0L, store.lastFailureMs)
        assertEquals("the next read runs at once", Outcome.OK, connect())
    }
}
