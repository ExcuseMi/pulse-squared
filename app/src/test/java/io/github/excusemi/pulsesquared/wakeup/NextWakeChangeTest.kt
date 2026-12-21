package io.github.excusemi.pulsesquared.wakeup

import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.smartalarm.DayKind
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The owner's night of 2026-12-18: a holiday ended by hand at 04:31 on a Friday, the alarm 08:00 on workdays and 10:00
 * on days off. The planner makes Friday a work day; these say so before and after.
 */
class NextWakeChangeTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private val friday = LocalDate.of(2026, 12, 18)
    private val saturday = friday.plusDays(1)
    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone)
    private val night: ZonedDateTime = at(friday, 4, 31)
    private val alarm = WakeAlarm("wake-1", "Opstaan", time = LocalTime.of(8, 0), days = WakeAlarm.WORK_DAYS, free = FreeRule(Mode.OTHER, 10 * 60))
    private val holiday = FreeDays(holiday = Holiday(LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 21)))
    private val noHoliday = FreeDays()

    private fun plan(alarms: List<WakeAlarm>, free: FreeDays, lastFired: java.time.Instant? = null, skipped: Set<java.time.Instant> = emptySet()) =
        NextWakeChange.Plan(alarms, emptyList(), free, lastFired = lastFired, skipped = skipped)

    @Test fun holidayOffAt0431MovesFridayFrom10To8() {
        assertEquals(listOf(NextWakeChange.AlarmMove(alarm, at(friday, 10), at(friday, 8))),
            NextWakeChange.byFree(night, plan(listOf(alarm), holiday), noHoliday))
    }

    @Test fun endingTodayOffersTheChoiceOnlyBeforeTodaysWakeUp() {
        assertEquals(listOf(NextWakeChange.AlarmMove(alarm, at(friday, 10), at(friday, 8))), NextWakeChange.endingToday(night, plan(listOf(alarm), holiday)))
        // After this morning's 10:00 nothing of today is left to change.
        assertEquals(emptyList<NextWakeChange.AlarmMove>(), NextWakeChange.endingToday(at(friday, 10, 30), plan(listOf(alarm), holiday)))
        // No holiday on today: nothing to ask.
        assertEquals(emptyList<NextWakeChange.AlarmMove>(), NextWakeChange.endingToday(night, plan(listOf(alarm), noHoliday)))
    }

    /** A at 07:00 every day, B at 08:00 on workdays and 10:00 on days off: only B moves, though A is the earliest. */
    @Test fun eachAlarmOnItsOwn() {
        val a = WakeAlarm("a", "A", time = LocalTime.of(7, 0), days = WakeAlarm.EVERY_DAY)
        val b = alarm.copy(id = "b", name = "B")
        val p = plan(listOf(a, b), holiday)
        assertEquals(listOf(NextWakeChange.AlarmMove(b, at(friday, 10), at(friday, 8))), NextWakeChange.byFree(night, p, noHoliday))
        // The choice is offered for B's wake-up today, though A rings first.
        assertEquals(listOf(NextWakeChange.AlarmMove(b, at(friday, 10), at(friday, 8))), NextWakeChange.endingToday(night, p))
        // At 07:30, after A rang: B still depends on the holiday today.
        assertEquals(listOf("b"), NextWakeChange.endingToday(at(friday, 7, 30), p).map { it.alarm.id })
    }

    /** "Was" is what the scheduler plans: the wake-up that rang already, or one skipped, is not the next. */
    @Test fun wasFollowsLastFiredAndSkipped() {
        // Today's 10:00 rang early (its window) and is the last that fired: at 09:59 the next is Saturday's.
        val rang = at(friday, 10).toInstant()
        val p = plan(listOf(alarm), holiday, lastFired = rang)
        // Skipped today (already up): the holiday's next is Saturday's 10:00; without it Friday 08:00.
        val skipped = plan(listOf(alarm), holiday, skipped = setOf(rang))
        assertEquals(listOf(NextWakeChange.AlarmMove(alarm, at(friday.plusDays(1), 10), at(friday, 8))), NextWakeChange.byFree(night, skipped, noHoliday))
        assertEquals(at(friday.plusDays(1), 10), NextWakeChange.nextPerAlarm(night, skipped)["wake-1"])
        assertEquals(at(friday.plusDays(1), 10), NextWakeChange.nextPerAlarm(at(friday, 9, 59), p)["wake-1"])
    }

    @Test fun daysOffEditOnAWorkDayStaysAndAppliesFromSaturday() {
        val later = alarm.copy(free = FreeRule(Mode.OTHER, 11 * 60))
        assertEquals(NextWakeChange.Stays(at(friday, 8), saturday, LocalTime.of(11, 0)),
            NextWakeChange.daysOffStays(night, alarm, later, emptyList(), noHoliday))
        // Days off turned off: no time from Saturday.
        assertEquals(NextWakeChange.Stays(at(friday, 8), saturday, null),
            NextWakeChange.daysOffStays(night, alarm, alarm.copy(free = FreeRule(Mode.OFF)), emptyList(), noHoliday))
    }

    @Test fun daysOffEditThatMovesTheNextMorningOrNoDaysOffChangeSaysNothing() {
        // In the holiday the next morning is a day off: it moves, the sheet's sentence says so.
        assertNull(NextWakeChange.daysOffStays(night, alarm, alarm.copy(free = FreeRule(Mode.OTHER, 11 * 60)), emptyList(), holiday))
        assertNull(NextWakeChange.daysOffStays(night, alarm, alarm.copy(time = LocalTime.of(7, 0)), emptyList(), noHoliday))
    }

    /** The planner stays as it is: a holiday cleared after midnight makes today a work day at the alarm's own time. */
    @Test fun plannerHolidayClearedAfterMidnightMakesTodayAWorkDay() {
        val withHoliday = WakePlanner.forDay(friday, alarm, emptyList(), holiday, emptyList(), zone)!!
        assertEquals(DayKind.HOLIDAY, withHoliday.kind)
        assertEquals(at(friday, 10), withHoliday.at)
        val cleared = WakePlanner.forDay(friday, alarm, emptyList(), noHoliday, emptyList(), zone)!!
        assertEquals(DayKind.WORK, cleared.kind)
        assertEquals(WakeWhy.DAYS, cleared.why)
        assertEquals(at(friday, 8), WakePlanner.next(night, listOf(alarm), emptyList(), noHoliday)!!.at)
    }

    @Test fun dayOffNoteTodayUntilTheAlarmThenTomorrow() {
        val now = night.toLocalDateTime()
        assertEquals(DayOffNote.Work(today = true, next = saturday), DayOffNote.of(now, LocalTime.of(8, 0), noHoliday))
        assertEquals(DayOffNote.Off(today = false), DayOffNote.of(friday.atTime(9, 0), LocalTime.of(8, 0), noHoliday))
        assertEquals(DayOffNote.Holiday(LocalDate.of(2026, 12, 21)), DayOffNote.of(now, LocalTime.of(8, 0), holiday))
        assertEquals(DayOffNote.Off(today = true), DayOffNote.of(saturday.atTime(4, 31), LocalTime.of(10, 0), noHoliday))
        // Sunday night: Monday is a work day, the next day off Saturday.
        assertEquals(DayOffNote.Work(today = false, next = LocalDate.of(2026, 12, 26)), DayOffNote.of(LocalDate.of(2026, 12, 20).atTime(22, 0), LocalTime.of(8, 0), noHoliday))
    }

    @Test fun oneOffDefaultIsTodayBeforeTheAlarmElseTomorrow() {
        // 04:31, today's alarm at 08:00 still to come.
        assertEquals(friday, OneOffDefault.date(friday, listOf(at(friday, 8))))
        // After it: the next is tomorrow's.
        assertEquals(saturday, OneOffDefault.date(friday, listOf(at(saturday, 10))))
        assertEquals(saturday, OneOffDefault.date(friday, emptyList()))
    }
}
