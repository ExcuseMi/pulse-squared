package io.github.excusemi.pulsesquared.ui.sleep

import io.github.excusemi.pulsesquared.history.NightRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The 16 steps of the recovery bar, at every edge of every status. */
class RecoveryStepsTest {
    @Test fun statusesOfTwoStepsSplitAtHalf() {
        mapOf(1 to 0, 2 to 2, 3 to 4, 6 to 14).forEach { (status, first) ->
            listOf(0 to 0, 1 to 0, 50 to 0, 51 to 1, 100 to 1).forEach { (level, step) ->
                assertEquals("status $status level $level", first + step, RecoverySteps.of(status, level))
            }
        }
    }

    @Test fun statusesOfFourStepsSplitAtEachQuarter() {
        mapOf(4 to 6, 5 to 10).forEach { (status, first) ->
            listOf(0 to 0, 25 to 0, 26 to 1, 50 to 1, 51 to 2, 75 to 2, 76 to 3, 100 to 3).forEach { (level, step) ->
                assertEquals("status $status level $level", first + step, RecoverySteps.of(status, level))
            }
        }
    }

    @Test fun everyStepIsReachedInOrder() =
        assertEquals((0 until RecoverySteps.COUNT).toList(), (1..6).flatMap { s -> (0..100).map { RecoverySteps.of(s, it)!! } }.distinct())

    @Test fun noStepWithoutAValidStatusAndLevel() {
        assertNull(RecoverySteps.of(4, null))
        assertNull(RecoverySteps.of(null, 40))
        listOf(4 to -1, 4 to 101, 4 to 255, 0 to 40, 7 to 40).forEach { (s, l) -> assertNull("$s $l", RecoverySteps.of(s, l)) }
    }

    @Test fun onlyWhenTheVerdictIsTheWatchs() {
        val n = NightRow("2026-11-24", rechargeStatus = 5, rechargeLevel = 60)
        assertEquals(12, RecoverySteps.of(Verdict(5, VerdictSource.WATCH), n))
        assertNull(RecoverySteps.of(Verdict(5, VerdictSource.APP, 72), n))
        assertNull(RecoverySteps.of(null, n))
        assertNull(RecoverySteps.of(Verdict(5, VerdictSource.WATCH), n.copy(rechargeLevel = null)))
    }
}
