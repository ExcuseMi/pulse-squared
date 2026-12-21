package io.github.excusemi.pulsesquared.pairing

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingReportsTest {
    /** The chooser's answer and then the bond broadcast for the same watch: the second one asked the re-pair question again. */
    @Test fun theBondBroadcastAfterTheChoosersAnswerIsNotASecondPairing() {
        val reports = PairingReports()
        assertTrue(reports.first("fd:b3:95:c1:b2:81"))
        assertFalse(reports.first("FD:B3:95:C1:B2:81"))
    }

    @Test fun aNewPairingOfTheSameAddressGoesOnAgain() {
        val reports = PairingReports()
        assertTrue(reports.first("FD:B3:95:C1:B2:81"))
        reports.newPairing()
        assertTrue(reports.first("FD:B3:95:C1:B2:81"))
        assertTrue(reports.first("AA:00:00:00:00:02"))
    }

    /** Earbuds paired from the quick settings while the Devices page shows: no pairing runs, the bond is not taken. */
    @Test fun aBondCountsOnlyWhileAPairingStartedHereRuns() {
        val reports = PairingReports()
        assertFalse(reports.bondCounts())
        reports.newPairing()
        assertTrue(reports.bondCounts())
        // The watch reported (or cancel, timeout, the page left): a later bond is not this pairing.
        reports.ended()
        assertFalse(reports.bondCounts())
        reports.newPairing()
        assertTrue(reports.bondCounts())
    }
}
