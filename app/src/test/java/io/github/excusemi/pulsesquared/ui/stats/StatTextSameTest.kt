package io.github.excusemi.pulsesquared.ui.stats

import io.github.excusemi.pulsesquared.history.PeriodAverage
import io.github.excusemi.pulsesquared.history.Trend
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The trends table says "same" only for a change that rounds to nothing, never for one it cannot put in percent. */
class StatTextSameTest {
    private fun t(now: Double, before: Double?) = Trend(PeriodAverage(now, 7), before?.let { PeriodAverage(it, 7) })

    @Test fun aPeriodBeforeOf0IsNotSame() {
        // 3 km a day after a week of 0: no percent, and not "same".
        assertFalse(StatText.same(t(3000.0, 0.0)))
        assertTrue(StatText.same(t(0.0, 0.0)))
    }

    @Test fun aChangeThatRoundsTo0IsSame() {
        assertTrue(StatText.same(t(10_020.0, 10_000.0)))
        assertTrue(StatText.same(t(58.3, 58.0)))
        assertFalse(StatText.same(t(10_500.0, 10_000.0)))
        assertFalse(StatText.same(t(10_000.0, null)))
    }
}
