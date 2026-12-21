package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.history.HourlyHeart
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.ui.health.HealthState
import io.github.excusemi.pulsesquared.watchvalues.HeartRateDayVariables
import java.time.LocalDate
import org.avmedia.gshockapi.model.H5600HealthData
import org.avmedia.gshockapi.model.HeartRateSlot
import org.avmedia.gshockapi.model.HeartRateSummary
import org.avmedia.gshockapi.model.StepCounterData
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The day's low is one value everywhere: the Today tile, the hour chart's low mark, the day list (Room's twin and the day
 * detail) and health.hr_curve_min / hr_min_at.
 */
class DayLowAgreementTest {
    private val day = LocalDate.of(2026, 12, 1)
    private val now = day.atTime(15, 0)

    // Made-up values: 70s all morning; at 11:00 a lone dip of 44 between 78 and 79 (the watch's own low), and a steady
    // 58, 60 at 13:00 with a gap of 6 minutes between them.
    private val slots = (0 until 40).map { HeartRateSlot(day.atTime(8, 0).plusMinutes(it * 2L), 70 + it % 5, 80) } +
        listOf(HeartRateSlot(day.atTime(11, 0), 78, 80), HeartRateSlot(day.atTime(11, 2), 44, 80), HeartRateSlot(day.atTime(11, 4), 79, 80),
            HeartRateSlot(day.atTime(13, 0), 58, 80), HeartRateSlot(day.atTime(13, 6), 60, 80))
    private val data = StepCounterData.unavailable().copy(timestamp = now, currentDaySteps = 10,
        h5600 = H5600HealthData(heartRate = HeartRateSummary(120, 44, 60), heartRateSlots = slots))

    @Test fun tileChartAndVariablesAgree() {
        val tile = TodayModel.of(HealthState(stepCounterData = data), null, emptyList(), null, emptyList(), now).hrMin
        val t = DayTimelineModel.of(day, now, emptyList(), day, emptyList(), slots, emptyList())!!
        val vars = HeartRateDayVariables.values(data)
        assertEquals(58, tile)
        assertEquals(58, t.hrDayLow)
        assertEquals(13, t.hrHighLow!!.second)
        assertEquals(58, vars["health.hr_curve_min"])
        assertEquals("2026-12-01T13:00:00", vars["health.hr_min_at"])
        assertEquals(58, HourlyHeart.days(rows(slots))[day.toString()]!!.low)
        assertEquals(58, HourlyHeart.dayLow(HourlyHeart.points(slots)))
        // The sparse 11:00 hour (78, 44, 79) has no steady value: its band shows its measured low 44, no made-up mean.
        assertEquals(44, t.hours[11].hrLow)
    }

    @Test fun aSteadyLowAboveTheMeanGivesWayToTheTrustedLowEverywhere() {
        // Made-up values: 15 untrusted slots at 06:00, then 77 at 10:58 and 78, 44, 79, 80 from 11:00. 77, 78, 79, 80 are
        // steady, but the dip pulls the hour's mean (70.25) and the day's (71.6) under them: hour and day show 44.
        val g = (0 until 15).map { HeartRateSlot(day.atTime(6, 0).plusMinutes(it * 2L), 70, 0) } +
            listOf(HeartRateSlot(day.atTime(10, 58), 77, 80), HeartRateSlot(day.atTime(11, 0), 78, 80), HeartRateSlot(day.atTime(11, 2), 44, 80),
                HeartRateSlot(day.atTime(11, 4), 79, 80), HeartRateSlot(day.atTime(11, 6), 80, 80))
        val d = data.copy(h5600 = data.h5600!!.copy(heartRate = HeartRateSummary(120, 44, 60), heartRateSlots = g))
        val tile = TodayModel.of(HealthState(stepCounterData = d), null, emptyList(), null, emptyList(), now).hrMin
        val t = DayTimelineModel.of(day, now, emptyList(), day, emptyList(), g, emptyList())!!
        val vars = HeartRateDayVariables.values(d)
        assertEquals(44, HourlyHeart.hours(g, day, now)[11]!!.low)
        assertEquals(44, tile)
        assertEquals(44, t.hrDayLow)
        assertEquals(11, t.hrHighLow!!.second)
        assertEquals(44, vars["health.hr_curve_min"])
        assertEquals("2026-12-01T11:02:00", vars["health.hr_min_at"])
        assertEquals(44, HourlyHeart.days(rows(g))[day.toString()]!!.low)
        assertEquals(44, HourlyHeart.dayLow(HourlyHeart.points(g)))
    }

    private fun rows(g: List<HeartRateSlot>) = g.map { HrSlotRow(it.time.toLocalDate().toString(), it.time.hour * 60 + it.time.minute, it.bpm, it.reliability) }

    @Test fun withoutASteadyValueTheVariablesKeepTheLowestTrusted() {
        val lone = listOf(HeartRateSlot(day.atTime(9, 0), 66, 80), HeartRateSlot(day.atTime(9, 30), 62, 80))
        val vars = HeartRateDayVariables.values(data.copy(h5600 = data.h5600!!.copy(heartRateSlots = lone)))
        assertEquals(62, vars["health.hr_curve_min"])
    }
}
