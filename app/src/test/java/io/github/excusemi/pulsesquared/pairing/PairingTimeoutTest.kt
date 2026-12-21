package io.github.excusemi.pulsesquared.pairing

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A normal pairing, then "Add a watch" again within 60 s: the first pairing's timeout never closes the second. */
@OptIn(ExperimentalCoroutinesApi::class)
class PairingTimeoutTest {
    private val scope = TestScope(StandardTestDispatcher())
    private val reports = PairingReports()
    private val timeout = PairingTimeout(scope, 60_000L)
    private val watch = "FD:B3:95:C1:B2:81"

    /** The screen's steps: Add a watch, the chooser's answer (first report), createBond with its timeout. */
    private fun pairNormally() {
        timeout.cancel(); reports.newPairing()
        assertTrue(reports.first(watch)); reports.ended()
        timeout.start(watch) { reports.ended() }
    }

    @Test fun theBondEndsItsTimeoutThoughTheBroadcastNoLongerCounts() {
        pairNormally()
        scope.advanceTimeBy(5_000)
        assertFalse(reports.bondCounts())
        timeout.bonded(watch.lowercase())
        assertFalse(timeout.running)
        // Add a watch again 10 s later: its window stays open past the first pairing's 60 s.
        scope.advanceTimeBy(5_000)
        reports.newPairing()
        scope.advanceTimeBy(70_000); scope.runCurrent()
        assertTrue(reports.bondCounts())
    }

    @Test fun anotherDevicesBondLeavesTheTimeoutRunning() {
        pairNormally()
        timeout.bonded("AA:00:00:00:00:02")
        assertTrue(timeout.running)
        scope.advanceTimeBy(61_000); scope.runCurrent()
        assertFalse(timeout.running)
    }

    @Test fun aNewAddAWatchCancelsTheOldTimeoutEvenWithoutABond() {
        pairNormally()
        scope.advanceTimeBy(10_000)
        timeout.cancel(); reports.newPairing()
        scope.advanceTimeBy(70_000); scope.runCurrent()
        assertTrue(reports.bondCounts())
    }
}
