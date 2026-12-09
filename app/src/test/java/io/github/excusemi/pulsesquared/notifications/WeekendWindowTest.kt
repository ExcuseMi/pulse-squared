package io.github.excusemi.pulsesquared.notifications

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The weekend window: by the phone's wall clock, across midnight, the week's end and a change of summer time. */
class WeekendWindowTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0) = LocalDateTime.of(y, mo, d, h, mi)
    private fun utc(text: String) = Instant.parse(text).atZone(zone).toLocalDateTime()

    @Test fun theDefaultIsFridayEveningToMondayMorning() {
        val w = WeekendWindow()
        // 2026-11-27 is a Friday.
        assertFalse(w.contains(at(2026, 11, 27, 17, 59)))
        assertTrue(w.contains(at(2026, 11, 27, 18, 0)))
        assertTrue(w.contains(at(2026, 11, 28, 3)))
        assertTrue(w.contains(at(2026, 11, 29, 23, 59)))
        assertTrue(w.contains(at(2026, 11, 30, 6, 59)))
        assertFalse(w.contains(at(2026, 11, 30, 7, 0)))
        assertFalse(w.contains(at(2026, 12, 2, 12)))
    }

    @Test fun anEndBeforeTheStartWrapsTheWeekAndOneAfterItDoesNot() {
        // Sunday 20:00 to Tuesday 06:00 stays inside one week.
        val inside = WeekendWindow(DayOfWeek.SUNDAY, 20 * 60, DayOfWeek.TUESDAY, 6 * 60)
        assertTrue(inside.contains(at(2026, 11, 29, 21)))
        assertTrue(inside.contains(at(2026, 11, 30, 12)))
        assertFalse(inside.contains(at(2026, 12, 1, 6)))
        // Wednesday 12:00 to Monday 12:00: the end is before the start, the window runs over the week's end.
        val wrap = WeekendWindow(DayOfWeek.WEDNESDAY, 12 * 60, DayOfWeek.MONDAY, 12 * 60)
        assertTrue(wrap.contains(at(2026, 11, 29, 0, 30)))
        assertTrue(wrap.contains(at(2026, 11, 30, 11, 59)))
        assertFalse(wrap.contains(at(2026, 11, 30, 12)))
        assertFalse(wrap.contains(at(2026, 12, 1, 12)))
        assertTrue(wrap.contains(at(2026, 12, 2, 12)))
        // Same start and end: empty.
        assertFalse(WeekendWindow(DayOfWeek.FRIDAY, 0, DayOfWeek.FRIDAY, 0).contains(at(2026, 11, 27, 12)))
    }

    @Test fun aWindowThatStartsAtMidnightAndEndsAtMidnight() {
        val w = WeekendWindow(DayOfWeek.SATURDAY, 0, DayOfWeek.MONDAY, 0)
        assertTrue(w.contains(at(2026, 11, 28, 0)))
        assertTrue(w.contains(at(2026, 11, 29, 23, 59)))
        assertFalse(w.contains(at(2026, 11, 30, 0)))
        assertFalse(w.contains(at(2026, 11, 27, 23, 59)))
    }

    @Test fun springForwardOnTheLastSundayOfMarchKeepsTheWallClock() {
        // 2027-03-28: 02:00 CET becomes 03:00 CEST. Saturday 22:00 to Sunday 05:00 ends at 05:00 on the clock, one hour sooner in real time.
        val w = WeekendWindow(DayOfWeek.SATURDAY, 22 * 60, DayOfWeek.SUNDAY, 5 * 60)
        assertTrue(w.contains(utc("2027-03-28T00:30:00Z")))   // 01:30 CET
        assertTrue(w.contains(utc("2027-03-28T01:00:00Z")))   // 03:00 CEST
        assertTrue(w.contains(utc("2027-03-28T02:59:00Z")))   // 04:59 CEST
        assertFalse(w.contains(utc("2027-03-28T03:00:00Z")))  // 05:00 CEST
        // The default weekend still ends at Monday 07:00 on the clock after the change.
        val d = WeekendWindow()
        assertTrue(d.contains(utc("2027-03-29T04:59:00Z")))   // 06:59 CEST
        assertFalse(d.contains(utc("2027-03-29T05:00:00Z")))  // 07:00 CEST
    }

    @Test fun fallBackOnTheLastSundayOfOctoberKeepsTheWallClock() {
        // 2027-10-31: 03:00 CEST becomes 02:00 CET, so 02:30 happens twice. Both are inside; 05:00 is the end.
        val w = WeekendWindow(DayOfWeek.SATURDAY, 22 * 60, DayOfWeek.SUNDAY, 5 * 60)
        assertTrue(w.contains(utc("2027-10-31T00:30:00Z")))   // 02:30 CEST
        assertTrue(w.contains(utc("2027-10-31T01:30:00Z")))   // 02:30 CET
        assertTrue(w.contains(utc("2027-10-31T03:59:00Z")))   // 04:59 CET
        assertFalse(w.contains(utc("2027-10-31T04:00:00Z")))  // 05:00 CET
        // One window, one name: the Saturday it started on, at both ends of the change.
        assertEquals(LocalDate.of(2027, 10, 30), w.startDate(utc("2027-10-30T21:00:00Z")))
        assertEquals(LocalDate.of(2027, 10, 30), w.startDate(utc("2027-10-31T03:59:00Z")))
    }

    @Test fun aWindowIsNamedByTheDayItStartedOn() {
        val w = WeekendWindow()
        val friday = LocalDate.of(2026, 11, 27)
        assertEquals(friday, w.startDate(at(2026, 11, 27, 18)))
        assertEquals(friday, w.startDate(at(2026, 11, 29, 12)))
        assertEquals(friday, w.startDate(at(2026, 11, 30, 6, 59)))
        assertNull(w.startDate(at(2026, 11, 30, 7)))
        assertEquals(LocalDate.of(2026, 12, 4), w.startDate(at(2026, 12, 4, 20)))
    }

    @Test fun savedAndReadBackAndBadValuesGiveTheDefault() {
        val w = WeekendWindow(DayOfWeek.THURSDAY, 22 * 60 + 30, DayOfWeek.SUNDAY, 9 * 60)
        assertEquals(w, WeekendWindow.decode(w.encode()))
        assertEquals(WeekendWindow(), WeekendWindow.decode(null))
        assertEquals(WeekendWindow(), WeekendWindow.decode("9,0,1,0"))
        assertEquals(WeekendWindow(), WeekendWindow.decode("x"))
    }
}
