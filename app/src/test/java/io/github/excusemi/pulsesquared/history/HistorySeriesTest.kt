package io.github.excusemi.pulsesquared.history

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistorySeriesTest {
    @Test fun missingDaysAndEmptyColumnsAreNullNotZero() {
        val rows = listOf(DayRow("2026-11-20", steps = 100), DayRow("2026-11-22", hrRest = 60))
        val v = HistorySeries.days(rows, LocalDate.of(2026, 11, 22), 4) { it.steps }
        assertEquals(listOf(null, 100f, null, null), v)
    }

    @Test fun nightSeriesFollowsTheSameRuleWithEachNightOnItsEvening() {
        // Dated by its morning (the 22nd), asleep at 03:22: the night of the 21st.
        val late = NightRow("2026-11-22", fellAsleep = "2026-11-22T03:22:00", totalMin = 240)
        // Without a time of falling asleep: the evening before its morning.
        val bare = NightRow("2026-11-20", totalMin = 400)
        val v = HistorySeries.nights(listOf(late, bare), LocalDate.of(2026, 11, 22), 4) { it.totalMin }
        assertEquals(listOf(400f, null, 240f, null), v)
    }

}
