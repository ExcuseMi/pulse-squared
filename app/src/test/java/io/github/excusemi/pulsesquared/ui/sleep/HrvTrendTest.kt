package io.github.excusemi.pulsesquared.ui.sleep

import io.github.excusemi.pulsesquared.history.HrvStatus
import io.github.excusemi.pulsesquared.history.NightRow
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The heart rate variability per night: only nights with a value, their average and the status of the last 7 nights. */
class HrvTrendTest {
    private val today = LocalDate.of(2026, 12, 5)

    /** A night that ended on [morning], fell asleep the evening before. */
    private fun night(morning: LocalDate, hrv: Int?, usual: Int? = null) =
        NightRow(morning.toString(), fellAsleep = "${morning.minusDays(1)}T23:00:00", wokeUp = "${morning}T07:00:00", totalMin = 420, hrv = hrv, hrvBaseline = usual)

    @Test fun nothingWithoutAnyValue() {
        assertNull(HrvTrend.of(emptyList(), today, 7))
        assertNull(HrvTrend.of(listOf(night(today, null), night(today.minusDays(1), 0)), today, 7))
    }

    @Test fun onlyNightsWithAValueAndTheirStatus() {
        val t = HrvTrend.of(listOf(night(today, 50, 46), night(today.minusDays(1), null, 44), night(today.minusDays(2), 41, 45)), today, 7)!!
        // Last evening is yesterday: the night that ended today is the newest point.
        assertEquals(today.minusDays(1), t.end)
        assertEquals(listOf(null, null, null, null, 41f, null, 50f), t.values)
        assertEquals(46, t.average)
        assertTrue(t.status is HrvStatus.TooFew)
    }

    @Test fun nightsBeforeThePeriodAreLeftOut() {
        val t = HrvTrend.of(listOf(night(today, 50), night(today.minusDays(10), 30, 60)), today, 7)!!
        assertEquals(50, t.average)
    }
}
