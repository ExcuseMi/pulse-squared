package io.github.excusemi.pulsesquared.history

import io.github.excusemi.pulsesquared.ui.health.history.WorkoutRoutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which stored positions are a workout's (by time), as stretches: pauses and gaps split them. The map is the plugin's. */
class WorkoutRouteTest {
    private val start = WorkoutTestData.START
    private fun p(t: Long, stretch: Long, north: Int) = RoutePointRow(start + t, start + stretch, 52.0 + north * 1e-4, 5.0, 5f)
    private fun s(i: Int, paused: Boolean = false, lat: Double? = 52.0 + i * 1e-4) = WorkoutSampleRow(start, 1, i, elapsedSec = i * 10, paused = paused, latitude = lat, longitude = lat?.let { if (it == 0.0) 0.0 else 5.0 })

    @Test fun theWindowIsTheWorkoutWithAMinuteEitherSide() {
        val w = WorkoutRow(start, 1, "Running", endMs = start + 1_800_000)
        assertEquals((start - 60_000)..(start + 1_860_000), WorkoutRoute.window(w))
        assertEquals((start - 60_000)..(start + 660_000), WorkoutRoute.window(WorkoutRow(start, 1, "Running", totalSec = 600)))
        assertNull(WorkoutRoute.window(WorkoutRow(start, 1, "Running")))
    }

    @Test fun phonePositionsGoInStretchesInTimeOrder() {
        val rows = listOf(p(0, 0, 0), p(3_000, 0, 1), p(6_000, 0, 2), p(60_000, 60_000, 5), p(63_000, 60_000, 6), p(90_000, 90_000, 9))
        val st = WorkoutRoute.phoneStretches(rows.shuffled(java.util.Random(1)))
        assertEquals(listOf(3, 2, 1), st.map { it.size })
        assertEquals(52.0, st.first().first().latitude, 1e-9)
        assertEquals(start + 63_000, st[1].last().time.toEpochMilli())
        assertEquals(5.0, st.first().first().accuracyM!!, 1e-9)
    }

    @Test fun theWatchSamplesPausesAndMissingPositionsSplitThem() {
        val st = WorkoutRoute.watchStretches(listOf(s(0), s(1), s(2, paused = true), s(3), s(4), s(5, lat = null), s(6), s(7, lat = 0.0)))
        assertEquals(listOf(2, 2, 1), st.map { it.size })
        assertEquals(start + 30_000, st[1].first().time.toEpochMilli())
    }

    @Test fun aWorkoutWithoutPositionsHasNoView() {
        val w = WorkoutRow(start, 1, "Running", endMs = start + 600_000)
        assertNull(WorkoutRoutes.view("w1", w, emptyList(), listOf(s(0, lat = 0.0))))
        val v = WorkoutRoutes.view("w1", w, listOf(p(0, 0, 0), p(3_000, 0, 1)), listOf(s(0), s(1)))!!
        assertEquals("w1", v.watch?.key)
        assertEquals("${start}-1", v.workout?.id)
        assertEquals(1, v.phoneRoute.size)
        assertEquals(1, v.watchRoute.size)
        assertTrue(!v.live)
    }
}
