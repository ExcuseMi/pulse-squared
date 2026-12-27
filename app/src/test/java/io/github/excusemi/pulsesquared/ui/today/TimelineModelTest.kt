package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.WorkoutRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** The timeline's moments: each on the calendar day of its own time, and nothing that was not stored. Made-up data. */
class TimelineModelTest {
    private val today = LocalDate.of(2026, 11, 24)
    private val utc: ZoneId = ZoneOffset.UTC
    private val now = today.atTime(20, 0).toInstant(ZoneOffset.UTC)

    private fun night(end: LocalDate, from: LocalDateTime, to: LocalDateTime, min: Int) = NightRow(end.toString(), fellAsleep = from.toString(), wokeUp = to.toString(), totalMin = min)
    private fun workout(at: Instant) = WorkoutRow(startMs = at.toEpochMilli(), sport = 1, sportName = "RUNNING", totalSec = 1800)
    private fun hours(date: LocalDate, vararg steps: Pair<Int, Int>) = steps.map { (h, s) -> HourRow(date.toString(), h, steps = s) }

    private val all = TimelineGroup.entries.toSet()
    private fun days(m: List<Moment>) = TimelineModel.days(m.map { it.date }.distinct(), m)

    @Test fun asleepBeforeMidnightIsUnderTheEveningBefore() {
        val m = TimelineModel.of(listOf(night(today, today.minusDays(1).atTime(23, 52), today.atTime(7, 4), 432)), emptyList(), now, utc)
        val d = days(m)
        assertEquals(listOf(today, today.minusDays(1)), d.map { it.date })
        assertEquals(listOf(MomentKind.WOKE to LocalTime.of(7, 4)), d[0].moments.map { it.kind to it.time })
        assertEquals(432, d[0].moments.single().asleepMin)
        assertEquals(listOf(MomentKind.ASLEEP to LocalTime.of(23, 52)), d[1].moments.map { it.kind to it.time })
        assertNull(d[1].moments.single().asleepMin)
        // Both open the same night.
        assertEquals(setOf(today.toString()), m.map { it.night }.toSet())
    }

    @Test fun asleepAfterMidnightIsTheDaysOwn() {
        val m = TimelineModel.of(listOf(night(today, today.atTime(0, 43), today.atTime(7, 31), 400)), emptyList(), now, utc)
        assertEquals(listOf(MomentKind.WOKE, MomentKind.ASLEEP), days(m).single().moments.map { it.kind })
    }

    @Test fun aNapIsOneMomentAtItsStart() {
        val m = TimelineModel.of(listOf(night(today, today.atTime(14, 5), today.atTime(14, 32), 25)), emptyList(), now, utc)
        assertEquals(MomentKind.NAP, m.single().kind)
        assertEquals(LocalTime.of(14, 5), m.single().time)
        assertEquals(25, m.single().asleepMin)
    }

    @Test fun newestFirstAndNothingYetToCome() {
        val w = listOf(workout(today.atTime(9, 0).toInstant(ZoneOffset.UTC)), workout(today.atTime(17, 52).toInstant(ZoneOffset.UTC)), workout(today.atTime(21, 0).toInstant(ZoneOffset.UTC)))
        val m = TimelineModel.of(listOf(night(today, today.minusDays(1).atTime(23, 0), today.atTime(7, 0), 460)), w, now, utc)
        assertEquals(listOf(17, 9, 7, 23), m.map { it.time!!.hour })
    }

    @Test fun aNightWithoutItsTimesGivesNothing() =
        assertEquals(emptyList<Moment>(), TimelineModel.of(listOf(NightRow(today.toString(), totalMin = 400)), emptyList(), now, utc))

    @Test fun aWorkoutIsOnTheDayOfItsOwnZone() {
        val at = Instant.parse("2026-11-23T23:30:00Z")
        assertEquals(LocalDate.of(2026, 11, 24), TimelineModel.of(emptyList(), listOf(workout(at)), now, ZoneId.of("Europe/Brussels")).single().date)
        assertEquals(LocalDate.of(2026, 11, 23), TimelineModel.of(emptyList(), listOf(workout(at)), now, ZoneId.of("America/New_York")).single().date)
    }

    @Test fun theNightTheClockGoesBackKeepsItsOrder() {
        val zone = ZoneId.of("Europe/Brussels")
        val d = LocalDate.of(2026, 10, 25)
        // Asleep at 02:50 before the change, awake at 02:20 after it: later, although the clock says earlier.
        val m = TimelineModel.of(listOf(night(d, d.atTime(2, 50), d.atTime(2, 20), 28)), emptyList(), d.atTime(12, 0).atZone(zone).toInstant(), zone)
        assertEquals(listOf(MomentKind.WOKE, MomentKind.ASLEEP), m.map { it.kind })
        assertEquals(30, java.time.Duration.between(m[1].at, m[0].at).toMinutes())
    }

    @Test fun theStepGoalHasTheHourTheStoredHoursGive() {
        val d = DayRow(today.toString(), steps = 9000, stepGoal = 8000)
        val h = hours(today, 8 to 3000, 12 to 2000, 18 to 3500, 19 to 500)
        assertEquals(18, TimelineModel.goalHour(d, h))
        val m = TimelineModel.goals(listOf(d), h, now, utc).single()
        assertEquals(today.atTime(19, 0).toInstant(ZoneOffset.UTC), m.at)
        // No time of day is made up for it.
        assertNull(m.time)
        assertEquals(18, m.hour)
        assertEquals(8000, m.goal)
    }

    @Test fun noStepGoalMomentWhereTheHourIsNotCertain() {
        val h = hours(today, 8 to 3000, 12 to 2000, 18 to 3500)
        // 3,400 steps of the day are in no hour: with them the goal could have been reached before 18:00.
        assertNull(TimelineModel.goalHour(DayRow(today.toString(), steps = 11_900, stepGoal = 8000), h))
        // The hours do not reach the goal, the day does.
        assertNull(TimelineModel.goalHour(DayRow(today.toString(), steps = 9000, stepGoal = 8900), h))
        // The hours have more than the day: without those 600 it was not yet reached at 19:00.
        assertNull(TimelineModel.goalHour(DayRow(today.toString(), steps = 8400, stepGoal = 8400), h + hours(today, 19 to 500)))
        // Not reached, no goal stored, no hours.
        assertNull(TimelineModel.goalHour(DayRow(today.toString(), steps = 7000, stepGoal = 8000), h))
        assertNull(TimelineModel.goalHour(DayRow(today.toString(), steps = 9000), h))
        assertNull(TimelineModel.goalHour(DayRow(today.toString(), steps = 9000, stepGoal = 8000), emptyList()))
    }

    @Test fun aGoalReachedThisHourIsNotInTheFuture() {
        val m = TimelineModel.goals(listOf(DayRow(today.toString(), steps = 8500, stepGoal = 8000)), hours(today, 9 to 4000, 20 to 4500), today.atTime(20, 10).toInstant(ZoneOffset.UTC), utc)
        assertEquals(today.atTime(20, 10).toInstant(ZoneOffset.UTC), m.single().at)
    }

    @Test fun todayHasOnlyTodaysMoments() {
        val nights = listOf(night(today, today.minusDays(1).atTime(23, 52), today.atTime(7, 4), 432), night(today.minusDays(1), today.minusDays(2).atTime(23, 0), today.minusDays(1).atTime(7, 0), 470))
        val m = TimelineModel.today(today, nights, listOf(workout(today.atTime(17, 52).toInstant(ZoneOffset.UTC))),
            listOf(DayRow(today.toString(), steps = 8200, stepGoal = 8000), DayRow(today.minusDays(1).toString(), steps = 9000, stepGoal = 8000)),
            hours(today, 10 to 5000, 18 to 3200), now, utc)
        assertEquals(listOf(MomentKind.STEP_GOAL, MomentKind.WORKOUT, MomentKind.ACTIVE_HOUR, MomentKind.WOKE), m.map { it.kind })
    }

    @Test fun daysWithoutAnythingAreLeftOut() {
        val w = listOf(workout(today.minusDays(9).atTime(9, 0).toInstant(ZoneOffset.UTC)), workout(today.atTime(9, 0).toInstant(ZoneOffset.UTC)))
        val m = TimelineModel.of(emptyList(), w, now, utc)
        // A day that reached its goal is asked for its hours, and left out when they give none.
        val reached = listOf(DayRow(today.minusDays(3).toString(), steps = 9000, stepGoal = 8000))
        val dates = TimelineModel.dates(TimelineData(workouts = w, days = reached), all, now, utc)
        assertEquals(listOf(today, today.minusDays(3), today.minusDays(9)), dates)
        assertEquals(listOf(today, today.minusDays(9)), TimelineModel.days(dates, m).map { it.date })
        assertEquals(emptyList<TimelineDay>(), TimelineModel.days(emptyList(), emptyList()))
    }
}
