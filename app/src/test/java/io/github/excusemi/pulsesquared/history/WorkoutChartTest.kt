package io.github.excusemi.pulsesquared.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The charts of a workout's page: values over the workout's own time, pauses and holes left open, pace from the distance, lap marks. */
class WorkoutChartTest {
    private fun s(i: Int, sec: Int?, hr: Int? = null, km: Double? = null, paused: Boolean = false, pace: Int? = null, speed: Double? = null) =
        WorkoutSampleRow(1, 1, i, elapsedSec = sec, paused = paused, hr = hr, totalDistance = km, pace = pace, speed = speed)

    private fun lap(i: Int, sec: Int?) = WorkoutLapRow(1, 1, i, lapSec = sec)

    @Test fun heartRateOverTheWorkoutsTime() {
        // A sample per 10 s for 10 minutes: 61 samples, 40 slots of 15 s.
        val c = WorkoutChartModel.of(List(61) { s(it, it * 10, hr = 120 + it) })!!
        assertEquals(600, c.totalSec)
        assertEquals(40, c.bins)
        assertTrue(c.hr.all { it != null })
        assertEquals("the first slot holds the samples at 0 and 10 s", 120.5f, c.hr.first()!!, 0.01f)
        assertEquals("the last one those at 590 and 600 s", 179.5f, c.hr.last()!!, 0.01f)
        assertEquals(listOf(0, 15, 30), c.elapsed.take(3))
        assertEquals("the last slot is labelled with the end", 600, c.elapsed.last())
    }

    @Test fun aLongWorkoutHasAtMostTheChartsPoints() {
        val c = WorkoutChartModel.of(List(3601) { s(it, it * 2, hr = 130) })!!
        assertEquals(WorkoutChartModel.MAX_BINS, c.bins)
        assertTrue(c.hr.all { it == 130f })
    }

    @Test fun aPauseAndAHoleAreNotDrawn() {
        // 0 to 100 s, paused from 110 to 190 s, nothing at all from 200 to 390 s, then on to 600 s.
        val samples = (0..60).filter { it !in 20..39 }.mapIndexed { i, t -> s(i, t * 10, hr = 140, paused = t in 11..19) }
        val c = WorkoutChartModel.of(samples)!!
        fun at(sec: Int) = c.hr[sec * c.bins / c.totalSec]
        assertEquals(140f, at(50))
        assertNull("paused", at(150))
        assertNull("a hole in the recording", at(300))
        assertEquals(140f, at(500))
        assertTrue("never a 0", c.hr.none { it == 0f })
    }

    @Test fun aHeartRateOfZeroIsAGap() {
        val c = WorkoutChartModel.of(List(31) { s(it, it * 10, hr = if (it in 10..20) 0 else 130) })!!
        assertNull(c.hr[c.bins / 2])
        assertEquals(130f, c.hr.first())
    }

    @Test fun paceAndSpeedComeFromTheDistance() {
        // 10 km/h for 5 minutes (6:00 per km), then 12 km/h (5:00 per km); the watch's own pace value is not used.
        val samples = List(61) { i ->
            val km = if (i <= 30) i * 10 / 360.0 else 300 / 360.0 + (i - 30) * 10 / 300.0
            s(i, i * 10, km = km, pace = 999)
        }
        val c = WorkoutChartModel.of(samples)!!
        assertEquals(360f, c.pace[5]!!, 0.5f)
        assertEquals(10f, c.speed[5]!!, 0.05f)
        assertEquals(300f, c.pace[c.bins - 3]!!, 0.5f)
        assertEquals(12f, c.speed[c.bins - 3]!!, 0.05f)
    }

    @Test fun standingStillIsAGapInThePaceAndZeroSpeed() {
        // Moving, then two minutes on the same spot, then moving again.
        var km = 0.0
        val samples = List(61) { i -> if (i !in 21..32) km += 10 / 360.0; s(i, i * 10, km = km) }
        val c = WorkoutChartModel.of(samples)!!
        val mid = 270 * c.bins / c.totalSec
        assertNull(c.pace[mid])
        assertEquals(0f, c.speed[mid])
        assertEquals(360f, c.pace[2]!!, 0.5f)
    }

    @Test fun noDistanceWhileThePauseLasts() {
        // The distance jumps over a pause (the watch moved while paused): the jump is no speed.
        val samples = List(31) { i -> s(i, i * 10, km = if (i < 15) i * 0.03 else 5.0 + i * 0.03, paused = i in 13..15) }
        val c = WorkoutChartModel.of(samples)!!
        assertTrue(c.speed.filterNotNull().all { it < 12f })
    }

    @Test fun withoutADistanceInTheSamplesTheWatchsOwnPaceAndSpeedAreUsed() {
        val c = WorkoutChartModel.of(List(31) { s(it, it * 10, pace = if (it < 6) 0 else 330, speed = 10.9) })!!
        assertNull("a pace of 0 is a gap", c.pace.first())
        assertEquals(330f, c.pace.last())
        assertEquals(10.9f, c.speed.last()!!, 0.01f)
    }

    @Test fun tooLittleToDraw() {
        assertNull(WorkoutChartModel.of(emptyList()))
        assertNull(WorkoutChartModel.of(listOf(s(0, 0, hr = 100))))
        assertNull("samples without a time", WorkoutChartModel.of(listOf(s(0, null, hr = 100), s(1, null, hr = 101))))
    }

    @Test fun aShortWalkStillHasItsLine() {
        val c = WorkoutChartModel.of(List(6) { s(it, it * 5, hr = 120 + it) })!!
        assertEquals(25, c.totalSec)
        assertTrue(c.hr.all { it != null })
    }

    @Test fun lapMarksAreTheEndsOfTheLapsAsSharesOfTheTime() {
        val laps = listOf(lap(0, 300), lap(1, 450), lap(2, 250))
        assertEquals("the last lap ends with the workout: no line", listOf(0.3f, 0.75f), WorkoutChartModel.lapMarks(laps, 1000))
        assertEquals("laps in the order of their number", listOf(0.3f, 0.75f), WorkoutChartModel.lapMarks(laps.reversed(), 1000))
        assertEquals("a lap without a time ends the row", listOf(0.3f), WorkoutChartModel.lapMarks(listOf(lap(0, 300), lap(1, null), lap(2, 100)), 1000))
        assertEquals("a mark past the end is left out", listOf(0.5f), WorkoutChartModel.lapMarks(listOf(lap(0, 300), lap(1, 600)), 600))
        assertEquals(emptyList<Float>(), WorkoutChartModel.lapMarks(emptyList(), 600))
        assertEquals(emptyList<Float>(), WorkoutChartModel.lapMarks(laps, 0))
        assertEquals(listOf(0.5f), WorkoutChartModel.of(List(61) { s(it, it * 10, hr = 120) }, listOf(lap(0, 300), lap(1, 300)))!!.lapMarks)
    }

    /** A walk to a shop: a sample per 2 s, the watch paused itself inside the shop (with two wake-ups) and before the stop. */
    private fun shopWalk(): List<WorkoutSampleRow> {
        val secs = (8..175).map { it * 2 } + listOf(368, 370, 372, 524, 526) + (402..566).map { it * 2 }
        return secs.mapIndexed { i, t -> s(i, t, hr = 100) } + s(secs.size, 1290, paused = true)
    }

    @Test fun pausesFromTheWatchsPausedTimeNotEveryHole() {
        // 1290 s on the samples' clock, 684 s active (the watch's duration): 606 s paused.
        val p = WorkoutChartModel.pauses(shopWalk(), 684)
        assertEquals(listOf(350..804, 1132..1290), p)
        val c = WorkoutChartModel.of(shopWalk(), listOf(WorkoutLapRow(1, 1, 0, lapSec = 684)), 684)!!
        assertEquals(2, c.pauses.size)
        assertEquals(350f / 1290, c.pauses[0].start, 0.001f)
        assertEquals(1f, c.pauses[1].endInclusive, 0.001f)
        assertTrue("the one lap ends with the workout: no line in the middle", c.lapMarks.isEmpty())
        // Without the watch's duration, or without paused time, a hole is a hole: no pause.
        assertTrue(WorkoutChartModel.pauses(shopWalk().dropLast(1), null).isEmpty())
        assertTrue(WorkoutChartModel.pauses(shopWalk().dropLast(1), 1132).isEmpty())
    }

    @Test fun samplesMarkedPausedArePausesAndLapsSkipThem() {
        // 0 to 600 s, marked paused from 200 to 300 s; two laps of 250 s active.
        val samples = (0..60).mapIndexed { i, t -> s(i, t * 10, hr = 140, paused = t in 21..29) }
        assertEquals(listOf(200..300), WorkoutChartModel.pauses(samples, null))
        val c = WorkoutChartModel.of(samples, listOf(lap(0, 250), lap(1, 250)), 500)!!
        assertEquals("the first lap ends after the pause: 250 s active is 350 s on the clock", listOf(350f / 600), c.lapMarks)
    }

    @Test fun aPauseThatStartsJustAfterALapLeavesItsMarkBeforeIt() {
        // A lap at 10:00, a 9 minute pause from 10:20: the mark stays at 10:00, the next lap's goes past the pause.
        assertEquals(listOf(600f / 1800, 1740f / 1800), WorkoutChartModel.lapMarks(listOf(lap(0, 600), lap(1, 600), lap(2, 60)), 1800, listOf(620..1160)))
    }
}
