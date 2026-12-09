package io.github.excusemi.pulsesquared.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StrideReviewTest {
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L

    private fun run(daysAgo: Int, stride: Int?, sport: Int = 1) =
        WorkoutRow(now - daysAgo * day, sport, "Running", totalSec = 1800, distance = 5.0, strideAvg = stride)

    /** A straight route north of [km] over [sec] seconds, a position every 5 s, each [accuracy] m. */
    private fun route(startMs: Long, km: Double, sec: Int = 1800, accuracy: Float? = 5f, gapAt: Int? = null): List<RoutePointRow> {
        val n = sec / 5
        val dLat = km * 1000 / 111_320.0 / n
        return (0..n).filter { gapAt == null || it !in gapAt until gapAt + 10 }
            .map { RoutePointRow(startMs + it * 5_000L, startMs, 52.0 + it * dLat, 4.0, accuracy) }
    }

    private fun check(daysAgo: Int, diff: Double) = DistanceCheck(now - daysAgo * day, 1, 5.0 * (1 + diff), 5.0)

    @Test fun trendKeepsRunsWithStrideInTheLast90DaysOldestFirst() {
        val t = StrideReview.trend(listOf(run(1, 110), run(100, 105), run(5, null), run(3, 0), run(2, 70, sport = 5), run(10, 108, sport = 8)), now)
        assertEquals(listOf(70 to true, 110 to false), t.map { it.cm to it.walking })
    }

    @Test fun trendTakesTheLast20() {
        val t = StrideReview.trend((1..30).map { run(it, 100 + it) }, now)
        assertEquals(20, t.size)
        assertEquals(120, t.first().cm)
        assertEquals(101, t.last().cm)
    }

    @Test fun gpsDistanceOfAGoodRoute() {
        val km = StrideReview.gpsKm(route(0, 5.0), 1800)!!
        assertEquals(5.0, km, 0.01)
    }

    @Test fun shortRoutePoorAccuracyLostGpsOrPartlyCoveredAreNotCompared() {
        assertNull(StrideReview.gpsKm(route(0, 0.8), 1800))
        assertNull(StrideReview.gpsKm(route(0, 5.0, accuracy = 25f), 1800))
        assertNull(StrideReview.gpsKm(route(0, 5.0, accuracy = null), 1800))
        assertNull(StrideReview.gpsKm(route(0, 5.0, gapAt = 100), 1800))
        assertNull(StrideReview.gpsKm(route(0, 5.0, sec = 1000), 1800))
    }

    @Test fun checkNeedsAnOutdoorRunWithAWatchDistance() {
        val w = run(1, 110).copy(distance = 5.4)
        val pts = route(w.startMs, 5.0)
        assertEquals(0.08, StrideReview.check(w, pts)!!.diff, 0.01)
        assertNull(StrideReview.check(w.copy(sport = 2), pts))
        assertNull(StrideReview.check(w.copy(distance = null), pts))
    }

    @Test fun consistentOverGivesTheHint() {
        val h = StrideReview.hint(listOf(check(1, 0.06), check(2, 0.08), check(3, 0.07), check(4, 0.07), check(5, -0.02)))
        assertNotNull(h)
        assertEquals(4, h!!.runs)
        assertEquals(7, h.percent)
        assertEquals(true, h.over)
        assertEquals(now - day, h.latestStartMs)
    }

    @Test fun consistentUnder() {
        val h = StrideReview.hint(listOf(check(3, -0.09), check(1, -0.06), check(2, -0.09)))!!
        assertEquals(false, h.over)
        assertEquals(8, h.percent)
        assertEquals(3, h.runs)
    }

    @Test fun mixedDirectionsGiveNone() {
        assertNull(StrideReview.hint(listOf(check(1, 0.08), check(2, -0.08), check(3, 0.08), check(4, 0.08))))
    }

    @Test fun tooFewOrWithinTheLimitGiveNone() {
        assertNull(StrideReview.hint(listOf(check(1, 0.08), check(2, 0.08))))
        assertNull(StrideReview.hint(listOf(check(1, 0.03), check(2, 0.08), check(3, 0.08), check(4, 0.08))))
        assertNull(StrideReview.hint(emptyList()))
    }

    @Test fun shortRunsDoNotCount() {
        // Three runs over by 8 %, but one of them under 1 km by GPS: only two compared, no hint.
        val runs = listOf(1, 2, 3).map { run(it, 110).copy(distance = 5.4) }
        val checks = runs.mapIndexedNotNull { i, w -> StrideReview.check(w, route(w.startMs, if (i == 1) 0.9 else 5.0)) }
        assertEquals(2, checks.size)
        assertNull(StrideReview.hint(checks))
    }
}
