package io.github.excusemi.pulsesquared.ui.sleep

import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.insights.ReadinessResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One verdict of a night from the watch's recovery status and the app's readiness. */
class VerdictModelTest {
    private val night = NightRow("2026-11-29", totalMin = 440)
    private fun score(s: Int) = ReadinessResult.Score(s, 440, 450)

    @Test fun neitherIsNoVerdict() = assertNull(VerdictModel.of(null, null))

    @Test fun onlyTheReadinessGivesItsScoreOnTheWatchsScale() {
        val v = VerdictModel.of(null, score(72))!!
        assertEquals(VerdictSource.APP, v.source)
        assertEquals(5, v.status)
        assertEquals(72, v.score)
    }

    @Test fun agreeingIsTheWatchsWithoutASecondScore() {
        val v = VerdictModel.of(RecoveryModel.of(night.copy(rechargeStatus = 5, hrvBaseline = 40, hrv = 41)), score(78))!!
        assertEquals(VerdictSource.WATCH, v.source)
        assertNull(v.score)
    }

    @Test fun disagreeingTheWatchWinsWithItsUsualValues() {
        val v = VerdictModel.of(RecoveryModel.of(night.copy(rechargeStatus = 1, hrvBaseline = 40, hrv = 30)), score(90))!!
        assertEquals(VerdictSource.WATCH, v.source)
        assertTrue(v.disagree)
    }

    @Test fun disagreeingTheReadinessWinsWhileTheWatchHasNoUsualValues() {
        val v = VerdictModel.of(RecoveryModel.of(night.copy(rechargeStatus = 1)), score(90))!!
        assertEquals(VerdictSource.APP, v.source)
        assertEquals(6, v.status)
    }

    @Test fun theScoreBands() {
        assertEquals(listOf(1, 2, 3, 4, 5, 6), listOf(10, 30, 45, 60, 75, 90).map(VerdictModel::statusOf))
    }
}
