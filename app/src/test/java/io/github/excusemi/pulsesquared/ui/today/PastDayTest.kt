package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.Spo2Row
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.ui.detail.DetailPeriod
import io.github.excusemi.pulsesquared.ui.detail.DisplayUnits
import io.github.excusemi.pulsesquared.ui.detail.Measure
import io.github.excusemi.pulsesquared.ui.stats.cardioDays
import io.github.excusemi.pulsesquared.ui.stats.newestCardio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Which day Today shows, and the values an earlier day has (made-up rows). */
class PastDayTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private val today = LocalDate.of(2026, 11, 30)
    private fun d(back: Long) = today.minusDays(back)
    private fun ms(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()

    private val days = listOf(
        DayRow(d(5).toString(), steps = 9_000, stepGoal = 7_000),
        DayRow(d(3).toString(), steps = 4_000, distanceM = 2_900, kcal = 2_100, activeMin = 31, hrRest = 54, hrMin = 41, hrMax = 131, stepGoal = 6_000, spo2 = 96,
            cardioRatio = 1.1f, cardioFeedback = 3, cardioStrain = 40, cardioTolerance = 38, breathingAt = "${d(3)}T21:05:00", breathingSec = 300),
        DayRow(d(1).toString(), steps = 8_500),
        DayRow(today.toString(), steps = 1_234, stepGoal = 10_000, kcal = 700),
    )
    private val nights = listOf(
        NightRow(d(3).toString(), score = 71, fellAsleep = "${d(4)}T23:10:00", wokeUp = "${d(3)}T07:00:00", totalMin = 440),
        NightRow(d(2).toString(), score = 80, fellAsleep = "${d(3)}T23:20:00", wokeUp = "${d(2)}T07:10:00", totalMin = 450),
        NightRow(today.toString(), score = 90, fellAsleep = "${d(1)}T23:00:00", wokeUp = "${today}T07:00:00", totalMin = 470),
    )
    private val workouts = listOf(
        WorkoutRow(startMs = ms(today.atTime(9, 0)), sport = 1, sportName = "Running", totalSec = 1_800),
        WorkoutRow(startMs = ms(d(3).atTime(23, 50)), sport = 1, sportName = "Running", totalSec = 600),
        WorkoutRow(startMs = ms(d(3).atTime(0, 10)), sport = 2, sportName = "Walking", totalSec = 900),
        WorkoutRow(startMs = ms(d(4).atTime(23, 59)), sport = 2, sportName = "Walking", totalSec = 900),
    )

    private fun of(back: Long, stored: StoredDay = StoredDay(d(back))) =
        PastDayModel.of(stored, days, nights, workouts, emptyMap(), goalNow = 10_000, today = today, now = today.atTime(19, 40).atZone(zone).toInstant(), zone = zone)

    @Test fun theArrowsGoDayByDayFromTheFirstDayToToday() {
        val first = d(3)
        assertEquals(d(1), DayPick.step(null, -1, first, today))
        assertEquals("a day without data is a day too", d(2), DayPick.step(d(1), -1, first, today))
        assertEquals("not before the first", first, DayPick.step(first, -1, first, today))
        assertNull("today again", DayPick.step(d(1), 1, first, today))
        assertNull(DayPick.step(null, 1, first, today))
        assertNull("nothing stored", DayPick.step(null, -1, null, today))
    }

    @Test fun midnightMovesTodayOnAndKeepsAnEarlierDay() {
        val tomorrow = today.plusDays(1)
        assertEquals("yesterday, seen from the new day", today, DayPick.step(null, -1, d(5), tomorrow))
        assertEquals("the chosen day goes on from where it was", today, DayPick.step(d(1), 1, d(5), tomorrow))
    }

    @Test fun theFirstDayIsTheFirstWithAnything() {
        assertEquals(d(5), DayPick.first(days, nights, workouts, zone))
        assertEquals("an empty row is no data", d(1), DayPick.first(listOf(DayRow(d(9).toString(), stepGoal = 8_000), DayRow(d(1).toString(), steps = 1)), emptyList(), emptyList(), zone))
        assertEquals("a workout counts on its local day", d(4), DayPick.first(emptyList(), emptyList(), workouts, zone))
        assertNull(DayPick.first(emptyList(), emptyList(), emptyList(), zone))
    }

    @Test fun aDayHasItsOwnValuesAndGoal() {
        val ui = of(3, StoredDay(d(3), spo2 = listOf(Spo2Row("${d(3)}T03:10:00", d(3).toString(), 97), Spo2Row("${d(3)}T05:10:00", d(3).toString(), 0))))
        assertEquals(listOf(4_000, 6_000, 2_100, 31, 54, 41, 131), listOf(ui.steps, ui.goal, ui.kcal, ui.activeMin, ui.hrRest, ui.hrMin, ui.hrMax))
        assertEquals(2.9f, ui.distanceKm!!, 0.001f)
        assertEquals("the night that ended that morning", 71, ui.lastNight?.score)
        assertEquals("its workouts by the local day, newest first", listOf(600, 900), ui.dayWorkouts.map { it.totalSec })
        assertEquals(Spo2Shown(97, d(3).atTime(3, 10)), ui.spo2)
        assertEquals(300, ui.breathing?.totalSec)
        assertNull("no heart rate of now", ui.hrNow)
        assertNull(ui.hrNowAtMs)
        assertFalse(ui.stale || ui.refreshing)
        assertEquals("nothing after that day", d(3).toString(), ui.days.maxOf { it.date })
        assertEquals(d(3).toString(), ui.nights.maxOf { it.date })
        assertEquals("fell asleep that evening, woke up that morning", listOf(MomentKind.WORKOUT, MomentKind.ASLEEP, MomentKind.BREATHING, MomentKind.WOKE, MomentKind.WORKOUT), ui.moments.map { it.kind })
    }

    @Test fun aDayWithoutItsGoalIsHeldToTheGoalNow() = assertEquals(10_000, of(1).goal)

    @Test fun anOldBloodOxygenHasNoTime() = assertEquals(Spo2Shown(96, null), of(3).spo2)

    @Test fun aDayWithHolesShowsNothingOfAnotherDay() {
        val ui = of(2)
        assertEquals(listOf<Any?>(null, null, null, null, null, null, null, null, null, null),
            listOf(ui.steps, ui.distanceKm, ui.kcal, ui.activeMin, ui.hrRest, ui.hrMin, ui.hrMax, ui.lastWorkout, ui.spo2, ui.breathing))
        assertEquals("only its night", 80, ui.lastNight?.score)
        assertTrue("the breathing card keeps its place while today has it", ui.breathingCard)
        val one = of(1)
        assertNull("no night ended that morning: today's is not its", one.lastNight)
        assertNull("the cardio load of an earlier day is not its", newestCardio(cardioDays(one.days, d(1), past = true), d(1)))
        assertEquals("today still shows it, with its date", d(3).toString(), newestCardio(cardioDays(days, today, past = false), today)?.date)
    }

    @Test fun theDayIsWholeWithoutALineOfNow() {
        val stored = StoredDay(d(1), hours = listOf(HourRow(d(1).toString(), 23, steps = 300), HourRow(d(2).toString(), 10, steps = 900)),
            slots = listOf(HrSlotRow(d(1).toString(), 0, 52), HrSlotRow(d(1).toString(), 2, 53), HrSlotRow(d(1).toString(), 1438, 61), HrSlotRow(d(2).toString(), 600, 150)))
        val ui = of(1, stored)
        assertNull(ui.dayline!!.nowMin)
        assertEquals(300, ui.dayline.hours[23].steps)
        assertNull("not the hour of the day before", ui.dayline.hours[10].steps)
        assertEquals("only its own readings, to the last minute", listOf(52, 53, 61), ui.slots.map { it.bpm })
        val heart = HeartDay.of(ui.slots, d(1), d(1).atTime(java.time.LocalTime.MAX))!!
        assertEquals(1438, heart.points.last().minute)
    }

    @Test fun theDaysTheClockChangesAreWallClockDays() {
        val autumn = LocalDate.of(2026, 10, 25)
        val w = listOf(autumn.atTime(0, 5), autumn.atTime(23, 55), autumn.plusDays(1).atTime(0, 5)).map { WorkoutRow(startMs = ms(it), sport = 1, sportName = "Running", totalSec = 60) }
        val ui = PastDayModel.of(StoredDay(autumn, slots = listOf(HrSlotRow(autumn.toString(), 0, 50), HrSlotRow(autumn.toString(), 150, 51), HrSlotRow(autumn.toString(), 1438, 52))),
            listOf(DayRow(autumn.toString(), steps = 5)), emptyList(), w, emptyMap(), 8_000, today, today.atTime(12, 0).atZone(zone).toInstant(), zone)
        assertEquals(2, ui.dayWorkouts.size)
        assertEquals(listOf(0, 150, 1438), ui.slots.map { it.time.hour * 60 + it.time.minute })
        val spring = LocalDate.of(2026, 3, 29)
        assertEquals(spring, DayPick.step(spring.plusDays(1), -1, spring.minusDays(3), today))
    }

    @Test fun anEarlierDayCountsInItsOwnAverage() {
        val t = MeasureTrend.of(Measure.STEPS, listOf(DayRow(d(1).toString(), steps = 100), DayRow(d(2).toString(), steps = 300)), emptyList(), d(1), 7, DisplayUnits(), past = true)
        assertEquals(200f, t.average!!, 0.01f)
    }

    @Test fun aDetailOpensWithTheMonthThatHasTheDay() {
        assertEquals(DetailPeriod.with(null, today), DetailPeriod.with(d(3), today))
        assertEquals(today, DetailPeriod.with(d(29), today).to)
        assertEquals(d(30), DetailPeriod.with(d(30), today).to)
    }
}
