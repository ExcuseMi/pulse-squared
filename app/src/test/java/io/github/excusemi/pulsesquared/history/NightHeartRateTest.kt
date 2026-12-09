package io.github.excusemi.pulsesquared.history

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The heart rate line under the stage chart: only the night's own values, holes kept, and the value at a picked moment. */
class NightHeartRateTest {
    /** Falling asleep 23:30, waking up 06:30: 420 minutes over midnight. */
    private val start = LocalDateTime.parse("2026-11-23T23:30")
    private val end = 420

    private fun slot(date: String, hour: Int, minute: Int, bpm: Int) = HrSlotRow(date, hour * 60 + minute, bpm)

    @Test fun onlyTheValuesFromFallingAsleepToWakingUpAreKept() {
        val hr = NightHeartRateModel.of(start, end, listOf(
            slot("2026-11-23", 23, 28, 70), slot("2026-11-23", 23, 30, 62), slot("2026-11-23", 23, 58, 58),
            slot("2026-11-24", 0, 0, 55), slot("2026-11-24", 6, 28, 60), slot("2026-11-24", 6, 30, 75), slot("2026-11-24", 23, 40, 90),
        ))!!
        assertEquals(listOf(NightHrPoint(0, 62), NightHrPoint(28, 58), NightHrPoint(30, 55), NightHrPoint(418, 60)), hr.points)
        assertEquals(NightHrPoint(30, 55), hr.low)
        assertEquals(NightHrPoint(0, 62), hr.high)
    }

    @Test fun aNightWithoutValuesHasNoLine() {
        assertNull(NightHeartRateModel.of(start, end, emptyList()))
        assertNull(NightHeartRateModel.of(start, end, listOf(slot("2026-11-23", 20, 0, 70), slot("2026-11-24", 7, 0, 70))))
    }

    @Test fun aValueOfZeroIsNoValue() {
        val hr = NightHeartRateModel.of(start, end, listOf(slot("2026-11-24", 1, 0, 0), slot("2026-11-24", 1, 2, 50)))!!
        assertEquals(listOf(NightHrPoint(92, 50)), hr.points)
        assertEquals(50, hr.low.bpm)
    }

    @Test fun aHoleBreaksTheLine() {
        // 00:00 to 00:06 every 2 minutes, one slot missing (00:08), then on from 00:10; a hole of 20 minutes; two more values.
        val hr = NightHeartRateModel.of(start, end, listOf(0, 2, 4, 6, 10, 12, 32, 34).map { slot("2026-11-24", 0, it, 50 + it) })!!
        assertEquals(listOf(listOf(30, 32, 34, 36, 40, 42), listOf(62, 64)), hr.runs.map { r -> r.map { it.minute } })
    }

    @Test fun theSharedLowestAndHighestAreTheEarliest() {
        val hr = NightHeartRateModel.of(start, end, listOf(40 to 50, 42 to 48, 44 to 60, 46 to 48, 48 to 60).map { (m, b) -> slot("2026-11-24", 0, m, b) })!!
        assertEquals(NightHrPoint(72, 48), hr.low)
        assertEquals(NightHrPoint(74, 60), hr.high)
    }

    @Test fun theNearestValueAtAPickedMinute() {
        val points = listOf(NightHrPoint(100, 52), NightHrPoint(102, 54), NightHrPoint(120, 60))
        assertEquals(52, NightHeartRateModel.nearest(points, 100)?.bpm)
        assertEquals(52, NightHeartRateModel.nearest(points, 101)?.bpm)
        assertEquals("between two values as near, the earlier one", 52, NightHeartRateModel.nearest(points, 102)?.bpm)
        assertEquals(54, NightHeartRateModel.nearest(points, 103)?.bpm)
        assertEquals(54, NightHeartRateModel.nearest(points, 106)?.bpm)
        assertNull("in a hole there is no heart rate", NightHeartRateModel.nearest(points, 111))
        assertEquals(60, NightHeartRateModel.nearest(points, 119)?.bpm)
        assertNull(NightHeartRateModel.nearest(emptyList(), 100))
    }

    @Test fun aPickedMomentHasItsTimeStageAndHeartRate() {
        val night = SampleNight.night
        val h = HypnogramModel.of(night)!!
        // The sample night starts 01:41; 02:49 is minute 68: light (deep 02:10 to 02:44, then light).
        val hr = NightHeartRateModel.of(h.start, h.endMin, listOf(slot(SampleNight.d, 2, 49, 52), slot(SampleNight.d, 2, 51, 53)))!!
        val m = NightHeartRateModel.moment(h, hr, 68)
        assertEquals(LocalDateTime.parse("${SampleNight.d}T02:49"), m.time)
        assertEquals("light", m.stage)
        assertEquals(52, m.bpm)
        val deep = NightHeartRateModel.moment(h, hr, 40)
        assertEquals("deep", deep.stage)
        assertNull(deep.bpm)
        // The right end is still the last stretch; a minute outside is kept inside.
        assertEquals("light", NightHeartRateModel.moment(h, null, h.endMin).stage)
        assertEquals(h.endMin, NightHeartRateModel.moment(h, null, 9999).minute)
        assertEquals(0, NightHeartRateModel.moment(h, null, -5).minute)
    }

    @Test fun aPlaceOnTheChartIsAMinuteOfTheNight() {
        assertEquals(0, NightHeartRateModel.minuteAt(0f, 600f, 420))
        assertEquals(210, NightHeartRateModel.minuteAt(300f, 600f, 420))
        assertEquals(420, NightHeartRateModel.minuteAt(900f, 600f, 420))
        assertEquals(0, NightHeartRateModel.minuteAt(-20f, 600f, 420))
        assertEquals(0, NightHeartRateModel.minuteAt(10f, 0f, 420))
    }

    @Test fun theDaysANightRunsOver() {
        assertEquals("2026-11-23" to "2026-11-24", NightHeartRateModel.dates(start, end))
        assertEquals("2026-11-26" to "2026-11-26", NightHeartRateModel.dates(LocalDateTime.parse("2026-11-26T03:04"), 355))
    }
}
