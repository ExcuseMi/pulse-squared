package io.github.excusemi.pulsesquared.history

import io.github.excusemi.pulsesquared.ui.today.DayTimelineModel
import java.time.LocalDate
import java.time.LocalDateTime
import org.avmedia.gshockapi.model.HeartRateSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Heart rate samples the watch does not trust (reliability 25 or less) stay stored but count nowhere a number is made. */
class HrTrustTest {
    private val day = LocalDate.of(2026, 11, 30)
    private fun slot(h: Int, m: Int, bpm: Int, r: Int?) = HeartRateSlot(day.atTime(h, m), bpm, r)

    @Test fun twentyFiveOrLessIsNotTrustedAndNoneIs() {
        assertEquals(listOf(false, false, true, true, true, true), listOf(0, 25, 50, 75, 100, null).map(HrTrust::trusted))
    }

    @Test fun theHighestAndLowestSkipTheSpikeOfPuttingTheWatchOn() {
        val slots = listOf(slot(8, 0, 131, 0), slot(8, 2, 112, 25), slot(8, 4, 78, 100), slot(8, 6, 74, 75), slot(8, 8, 40, 0))
        assertEquals(78, DayHeartRate.highest(slots)!!.bpm)
        assertEquals(74, DayHeartRate.lowest(slots)!!.bpm)
    }

    @Test fun everySampleIsStoredWithItsReliabilityAndMergedBack() {
        val rows = DayHeartRate.rows(listOf(slot(8, 0, 131, 0), slot(8, 2, 78, null)))
        assertEquals(listOf(0, null), rows.map { it.reliability })
        val merged = DayHeartRate.merge(emptyList(), rows, day, day.atTime(23, 0))
        assertEquals(listOf(0, null), merged.map { it.reliability })
    }

    @Test fun theNightLineLeavesThemOut() {
        val start = day.minusDays(1).atTime(23, 0)
        val rows = listOf(HrSlotRow(day.toString(), 60, 110, 0), HrSlotRow(day.toString(), 62, 55, 100))
        val n = NightHeartRateModel.of(start, 8 * 60, rows)!!
        assertEquals(listOf(55), n.points.map { it.bpm })
    }

    @Test fun theDayChartDimsAnHourWithOnlyUntrustedValues() {
        val slots = listOf(slot(7, 0, 120, 0), slot(7, 2, 118, 25), slot(9, 0, 80, 100), slot(9, 2, 140, 0))
        val t = DayTimelineModel.of(day, LocalDateTime.of(day, java.time.LocalTime.of(12, 0)), emptyList(), null, emptyList(), slots, emptyList())!!
        assertTrue(t.hours[7].hrDim)
        assertEquals(119, t.hours[7].hr)
        assertFalse(t.hours[9].hrDim)
        assertEquals(80, t.hours[9].hr)
        assertEquals(80, t.hours[9].hrHigh)
    }
}
