package io.github.excusemi.pulsesquared.history

import java.time.LocalDate
import org.avmedia.gshockapi.model.HeartRateSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The heart rate per hour and per day: trusted samples only (reliability over 25), empty hours stay empty. */
class HourlyHeartTest {
    private val day = LocalDate.of(2026, 12, 1)
    private val now = day.atTime(15, 30)
    private fun slot(h: Int, m: Int, bpm: Int, rel: Int? = 100) = HeartRateSlot(day.atTime(h, m), bpm, rel)

    @Test fun anHourIsItsLowestHighestAndMeanOfTheTrustedSamples() {
        val hours = HourlyHeart.hours(listOf(slot(14, 0, 62), slot(14, 2, 118), slot(14, 4, 63), slot(14, 6, 150, rel = 25), slot(14, 8, 40, rel = 0)), day, now)
        assertEquals(HrRange(62, 118, 81), hours[14])
    }

    @Test fun anHourWithoutSamplesIsEmptyNotZero() {
        val hours = HourlyHeart.hours(listOf(slot(9, 0, 70), slot(11, 0, 80)), day, now)
        assertEquals(24, hours.size)
        assertNull(hours[10])
        assertNull(hours[0])
        assertEquals(70, hours[9]!!.avg)
    }

    @Test fun anHourOfOnlyUntrustedSamplesIsDimAndNeverTheDaysHighOrLow() {
        val hours = HourlyHeart.hours(listOf(slot(8, 0, 180, rel = 25), slot(8, 2, 170, rel = 0), slot(9, 0, 70), slot(10, 0, 90)), day, now)
        assertEquals(HrRange(170, 180, 175, dim = true), hours[8])
        assertEquals(10 to 9, HourlyHeart.highLow(hours))
    }

    @Test fun aSampleWithoutReliabilityCountsAsTrusted() {
        assertEquals(HrRange(70, 70, 70), HourlyHeart.hours(listOf(slot(7, 0, 70, rel = null)), day, now)[7])
    }

    @Test fun valuesOutside30To220AreNoHeartRate() {
        val hours = HourlyHeart.hours(listOf(slot(6, 0, 0), slot(6, 2, 255), slot(6, 4, 60)), day, now)
        assertEquals(HrRange(60, 60, 60), hours[6])
        assertNull(HourlyHeart.hours(listOf(slot(5, 0, 10)), day, now)[5])
    }

    @Test fun samplesAfterNowAndOfAnotherDayAreLeftOut() {
        val hours = HourlyHeart.hours(listOf(slot(16, 0, 99), HeartRateSlot(day.minusDays(1).atTime(12, 0), 99)), day, now)
        assertTrue(hours.all { it == null })
    }

    @Test fun theDaysHighAndLowAreTheEarliestHoursOfThem() {
        val hours = HourlyHeart.hours(listOf(slot(1, 0, 50), slot(3, 0, 50), slot(12, 0, 130), slot(13, 0, 130)), day, now)
        assertEquals(12 to 1, HourlyHeart.highLow(hours))
        assertNull(HourlyHeart.highLow(List(24) { null }))
    }

    @Test fun aDayIsTheRangeOfItsTrustedSamplesAndADayOfOnlyUntrustedOnesHasNone() {
        val rows = listOf(
            HrSlotRow("2026-12-01", 0, 55), HrSlotRow("2026-12-01", 600, 140, 75), HrSlotRow("2026-12-01", 602, 190, 25),
            HrSlotRow("2026-12-02", 0, 160, 0),
        )
        assertEquals(mapOf("2026-12-01" to HrRange(55, 140, 98)), HourlyHeart.days(rows))
    }
}
