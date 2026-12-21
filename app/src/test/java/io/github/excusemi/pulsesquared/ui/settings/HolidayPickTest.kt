package io.github.excusemi.pulsesquared.ui.settings

import io.github.excusemi.pulsesquared.notifications.Holiday
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Holiday 20 to 26 Dec, moved to 15 to 18 Dec by changing the last day first: the holiday is never deleted on the way. */
class HolidayPickTest {
    private fun d(day: Int) = LocalDate.of(2026, 12, day)
    private val h = Holiday(d(20), d(26))

    @Test fun aLastDayBeforeTheFirstMovesTheFirstDayAlong() {
        val step = HolidayPick.last(h, d(18))
        assertEquals(Holiday(d(18), d(18)), step)
        assertFalse(step.until!!.isBefore(step.from))
        assertEquals(Holiday(d(15), d(18)), HolidayPick.first(step, d(15)))
    }

    @Test fun aLaterLastDayKeepsTheFirstDay() {
        assertEquals(Holiday(d(20), d(30)), HolidayPick.last(h, d(30)))
    }

    @Test fun aFirstDayAfterTheLastMovesTheLastDayAlong() {
        assertEquals(Holiday(d(28), d(28)), HolidayPick.first(h, d(28)))
        assertEquals(Holiday(d(28), null), HolidayPick.first(Holiday(d(20)), d(28)))
    }
}
