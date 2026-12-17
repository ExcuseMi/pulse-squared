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

    // A lone dip (made-up values): 46 between 80 and 81, its only close neighbour untrusted.
    private val dip = listOf(slot(11, 24, 79), slot(11, 26, 80), slot(11, 28, 46, rel = 50), slot(11, 30, 50, rel = 25), slot(11, 32, 81), slot(11, 34, 82),
        slot(13, 0, 64), slot(13, 2, 66))

    @Test fun aLoneDipIsNotTheLow() {
        assertEquals(64, HourlyHeart.steadyLow(HourlyHeart.points(dip)))
        val hours = HourlyHeart.hours(dip, day, now)
        // 79 is the hour's steady low, but the dip pulls its mean to 73.6: the hour shows its trusted low, a measured value.
        assertEquals(46, hours[11]!!.low)
        // The day's steady low 64 is under the day's mean (71.1): the day's low stays 64 at 13:00.
        assertEquals(day.atTime(13, 0), HourlyHeart.steadyLowest(dip)!!.time)
    }

    @Test fun aLowWithACloseNeighbourCounts() {
        val near = listOf(slot(11, 26, 80), slot(11, 28, 46), slot(11, 30, 52), slot(11, 32, 81))
        assertEquals(46, HourlyHeart.steadyLow(HourlyHeart.points(near)))
        assertEquals(46, HourlyHeart.hours(near, day, now)[11]!!.low)
    }

    @Test fun withoutAnyCloseNeighbourThereIsNoSteadyLow() {
        assertNull(HourlyHeart.steadyLow(HourlyHeart.points(listOf(slot(9, 0, 70), slot(9, 12, 72)))))
        // The hour then keeps its trusted low.
        assertEquals(70, HourlyHeart.hours(listOf(slot(9, 0, 70), slot(9, 12, 72)), day, now)[9]!!.low)
    }

    // Made-up values from here on.
    @Test fun aNeighbourAcrossAGapOfUpTo10MinutesCounts() {
        assertEquals(60, HourlyHeart.steadyLow(HourlyHeart.points(listOf(slot(10, 0, 60), slot(10, 6, 62)))))
        assertEquals(60, HourlyHeart.steadyLow(HourlyHeart.points(listOf(slot(10, 0, 60), slot(10, 10, 62)))))
        assertNull(HourlyHeart.steadyLow(HourlyHeart.points(listOf(slot(10, 0, 60), slot(10, 12, 62)))))
        assertEquals(60, HourlyHeart.hours(listOf(slot(10, 0, 60), slot(10, 6, 62), slot(10, 30, 90)), day, now)[10]!!.low)
    }

    @Test fun untrustedSlotsInBetweenAreSkipped() {
        // Every other slot untrusted: the trusted ones are 4 minutes apart and still each other's neighbours.
        val alternating = listOf(slot(10, 0, 58), slot(10, 2, 90, rel = 20), slot(10, 4, 60), slot(10, 6, 40, rel = 0), slot(10, 8, 61), slot(10, 10, 35, rel = 25))
        assertEquals(58, HourlyHeart.steadyLow(HourlyHeart.points(alternating)))
        assertEquals(58, HourlyHeart.hours(alternating, day, now)[10]!!.low)
    }

    @Test fun aLoneDipAcrossGapsIsStillNoLow() {
        // 80, 45, 81 four minutes apart: the dip's nearest trusted values are both far off in bpm.
        val dip = listOf(slot(10, 0, 80), slot(10, 4, 45), slot(10, 8, 81), slot(10, 12, 79))
        assertEquals(79, HourlyHeart.steadyLow(HourlyHeart.points(dip)))
        // The hour's mean is 71.25 (the dip in it), under the steady 79: the hour shows its trusted low.
        assertEquals(45, HourlyHeart.hours(dip, day, now)[10]!!.low)
    }

    @Test fun onlyTheNearestValueOnEachSideCounts() {
        // 60's nearest after is 90; the 61 behind it does not count for 60.
        val p = listOf(slot(10, 0, 60), slot(10, 2, 90), slot(10, 4, 61), slot(10, 20, 92))
        assertNull(HourlyHeart.steadyLow(HourlyHeart.points(p)))
    }

    @Test fun aSteadyLowAboveTheMeanGivesWayToTheTrustedLow() {
        // 70, 70 steady; 40 alone, its nearest trusted value 28 minutes off: the mean is 60, under 70, so the low is 40.
        val g = listOf(slot(10, 0, 70), slot(10, 2, 70), slot(10, 30, 40))
        val h = HourlyHeart.hours(g, day, now)[10]!!
        assertEquals(60, h.avg)
        assertEquals(40, h.low)
        val rows = listOf(HrSlotRow("2026-12-01", 600, 70), HrSlotRow("2026-12-01", 602, 70), HrSlotRow("2026-12-01", 630, 40))
        assertEquals(40, HourlyHeart.days(rows)["2026-12-01"]!!.low)
        assertEquals(40, HourlyHeart.dayLow(HourlyHeart.points(g)))
        assertEquals(day.atTime(10, 30), HourlyHeart.steadyLowest(g)!!.time)
        // A steady low equal to the mean stays.
        val equal = listOf(slot(10, 0, 60), slot(10, 2, 60), slot(10, 4, 60))
        assertEquals(60, HourlyHeart.hours(equal, day, now)[10]!!.low)
        // Hours of many values: never a low over the mean, and always one of the hour's trusted values.
        val many = (0 until 30).map { slot(12, it * 2, if (it % 3 == 0) 45 else 75 + it % 2, rel = if (it % 4 == 1) 20 else 80) }
        val measured = many.filter { HrTrust.trusted(it.reliability) }.map { it.bpm }.toSet()
        HourlyHeart.hours(many, day, now).filterNotNull().forEach { assertTrue("$it", it.low <= it.avg && it.low in measured) }
    }

    @Test fun theDaysLowPointsAtASteadySlotNotAnEarlierLoneOneOfTheSameBpm() {
        // 60 alone at 08:00 (its neighbours 90 and 92); 60, 61 steady at 14:00; the day's mean is over 60.
        val g = listOf(slot(7, 58, 90), slot(8, 0, 60), slot(8, 2, 92), slot(14, 0, 60), slot(14, 2, 61), slot(14, 30, 95))
        assertEquals(60, HourlyHeart.steadyLow(HourlyHeart.points(g)))
        val low = HourlyHeart.steadyLowest(g)!!
        assertEquals(60, low.bpm)
        assertEquals(day.atTime(14, 0), low.time)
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
