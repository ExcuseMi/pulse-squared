package io.github.excusemi.pulsesquared.ui.today

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** The active time bars mark today only when the period holds it: a week stepped back has no "today". */
class TodaySlotTest {
    private val today = LocalDate.of(2026, 12, 18)
    private fun week(to: LocalDate) = (6 downTo 0).map { to.minusDays(it.toLong()) }

    @Test fun onlyTheRealTodayIsMarked() {
        assertEquals(6, todaySlot(week(today), today))
        assertEquals(-1, todaySlot(week(today.minusDays(7)), today))
    }
}
