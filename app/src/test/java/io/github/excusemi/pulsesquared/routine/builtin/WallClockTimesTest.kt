package io.github.excusemi.pulsesquared.routine.builtin

import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Routine
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Review 12-18 slice 03 M5: "At 08:00" is 08:00 on the days the clock changes; M4: the calendar feed reaches past the
 * longest lead.
 */
class WallClockTimesTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun local(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime()

    @Test fun eightStaysEightWhenTheClockChanges() {
        assertEquals(LocalDateTime.of(2026, 3, 29, 8, 0), local(BuiltinFeeds.wallClock(LocalDate.of(2026, 3, 29), 8 * 60, zone)))
        assertEquals(LocalDateTime.of(2026, 10, 25, 8, 0), local(BuiltinFeeds.wallClock(LocalDate.of(2026, 10, 25), 8 * 60, zone)))
        assertEquals("1440 is the next midnight", LocalDateTime.of(2026, 3, 30, 0, 0), local(BuiltinFeeds.wallClock(LocalDate.of(2026, 3, 29), 1440, zone)))
    }

    @Test fun theTimesFeedOnTheSpringDay() {
        val r = Routine("r1", on = true, trigger = Call(B.TIME_AT, mapOf(B.TIME to Arg.Scalar("08:00"))), conditions = emptyList(), steps = emptyList())
        val now = LocalDateTime.of(2026, 3, 29, 1, 0).atZone(zone).toInstant().toEpochMilli()
        val today = BuiltinFeeds.times(listOf(r), now, zone).first { it.key.endsWith("2026-03-29") }
        assertEquals(LocalDateTime.of(2026, 3, 29, 8, 0), local(today.at))
    }

    @Test fun theWindowEdgeOnTheAutumnDay() {
        val call = Call(B.WINDOW, mapOf(B.FROM to Arg.Scalar("08:00"), B.TO to Arg.Scalar("09:00")))
        val now = LocalDateTime.of(2026, 10, 25, 1, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(LocalDateTime.of(2026, 10, 25, 8, 0), local(BuiltinConditions.nextEdge(call, now, zone)!!))
    }

    @Test fun theCalendarFeedReachesPastTheLongestLead() {
        assertTrue(BuiltinFeeds.CALENDAR_HORIZON_MS > BuiltinFeeds.MAX_LEAD_MIN * 60_000L)
    }

    /** A day off changes at midnight (a holiday) and at the start and end of the person's weekend. */
    @Test fun aDayOffChangesWithTheWeekendWindow() {
        val w = io.github.excusemi.pulsesquared.notifications.WeekendWindow()
        fun next(t: LocalDateTime, weekend: io.github.excusemi.pulsesquared.notifications.WeekendWindow? = w, key: String = B.FREE_DAY) =
            local(BuiltinConditions.nextEdge(Call(key), t.atZone(zone).toInstant().toEpochMilli(), zone, weekend = weekend)!!)
        val friday = LocalDateTime.of(2026, 11, 27, 12, 0)
        assertEquals(LocalDateTime.of(2026, 11, 27, 18, 0), next(friday))
        assertEquals(LocalDateTime.of(2026, 11, 28, 0, 0), next(LocalDateTime.of(2026, 11, 27, 18, 0)))
        assertEquals(LocalDateTime.of(2026, 11, 30, 7, 0), next(LocalDateTime.of(2026, 11, 30, 0, 0)))
        assertEquals("no weekend edge on a Wednesday", LocalDateTime.of(2026, 11, 26, 0, 0), next(LocalDateTime.of(2026, 11, 25, 12, 0)))
        assertEquals("holiday: midnight only", LocalDateTime.of(2026, 11, 28, 0, 0), next(friday, key = B.HOLIDAY))
        val own = w.copy(startMinute = 15 * 60 + 30)
        assertEquals(LocalDateTime.of(2026, 11, 27, 15, 30), next(friday, own))
        val empty = io.github.excusemi.pulsesquared.notifications.WeekendWindow(java.time.DayOfWeek.FRIDAY, 900, java.time.DayOfWeek.FRIDAY, 900)
        assertEquals(LocalDateTime.of(2026, 11, 28, 0, 0), next(friday, empty))
    }

    @Test fun theSameStartAndEndIsAnEmptyWindow() {
        fun c(from: String, to: String?) = Call(B.WINDOW, listOfNotNull(B.FROM to Arg.Scalar(from), to?.let { B.TO to Arg.Scalar(it) }).toMap())
        assertTrue(BuiltinConditions.emptyWindow(c("08:00", "08:00")))
        assertEquals(listOf(false, false), listOf(c("22:00", "07:00"), c("08:00", null)).map(BuiltinConditions::emptyWindow))
    }
}
