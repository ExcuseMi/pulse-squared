package io.github.excusemi.pulsesquared.plugin.workoutroutes

import io.github.excusemi.pulsesquared.plugin.api.RoutePosition
import io.github.excusemi.pulsesquared.plugin.api.WorkoutView
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A workout's route from the app's stretches: the phone's first, else the watch's; stays settled, lone positions out. */
class WorkoutRouteTest {
    private val start = 1_764_000_000_000L
    private fun pos(t: Long, north: Int) = RoutePosition(Instant.ofEpochMilli(start + t), 52.0 + north * 1e-4, 5.0)

    @Test fun eachStretchIsItsOwnLineAndOneLonePositionIsLeftOut() {
        val r = WorkoutRoute.of(WorkoutView(null, null, phoneRoute = listOf(listOf(pos(0, 0), pos(3_000, 1), pos(6_000, 2)), listOf(pos(60_000, 5), pos(63_000, 6)), listOf(pos(90_000, 9)))))!!
        assertEquals(listOf(3, 2), r.stretches.map { it.size })
        assertEquals(52.0, r.start.lat, 1e-9)
        assertEquals(52.0006, r.end.lat, 1e-9)
        assertEquals(start + 63_000, r.end.timeMs)
        assertTrue(r.fromPhone)
    }

    @Test fun withoutPhonePositionsTheWatchsAreTheRoute() {
        val watch = listOf(listOf(pos(0, 0), pos(10_000, 1)), listOf(pos(30_000, 3), pos(40_000, 4)))
        val r = WorkoutRoute.of(WorkoutView(null, null, watchRoute = watch))!!
        assertFalse(r.fromPhone)
        assertEquals(listOf(2, 2), r.stretches.map { it.size })
        assertTrue(WorkoutRoute.of(WorkoutView(null, null, phoneRoute = listOf(listOf(pos(0, 0), pos(3_000, 1))), watchRoute = watch))!!.fromPhone)
    }

    @Test fun theLiveRouteStartsAtItsFirstPositionAndRunsOnToThePhone() {
        val pts = List(10) { RoutePoint(51.0 + it * 0.0003, -30.0, start + it * 1_000L) }
        val drawn = LiveRoute(listOf(pts.take(3), pts.drop(5).dropLast(1)), pts.last()).drawn()!!
        assertEquals(pts.first(), drawn.start)
        assertEquals(pts.last(), drawn.end)
        assertNull(LiveRoute(emptyList(), null).drawn())
    }

    @Test fun noLineNoRoute() {
        assertNull(WorkoutRoute.of(WorkoutView(null, null)))
        assertNull(WorkoutRoute.of(WorkoutView(null, null, phoneRoute = listOf(listOf(pos(0, 0))))))
    }

    @Test fun aStayInOnePlaceIsOnePositionWithItsTimes() {
        // Walking north 4 m every 3 s, then 9 minutes inside a shop (GPS drift of up to 15 m every way), then on.
        val rnd = java.util.Random(4)
        val walk = List(20) { RoutePoint(52.0 + it * 4 / 111_320.0, 5.0, start + it * 3_000L) }
        val shop = walk.last()
        val drift = List(180) { i -> RoutePoint(shop.lat + (rnd.nextDouble() - 0.5) * 28 / 111_320.0, shop.lon + (rnd.nextDouble() - 0.5) * 28 / 68_000.0, start + 60_000L + i * 3_000L) }
        val on = List(20) { RoutePoint(shop.lat + (it + 6) * 4 / 111_320.0, 5.0, start + 600_000L + it * 3_000L) }
        val settled = WorkoutRoute.settle(walk + drift + on)
        assertEquals("the walk is kept", walk.take(12), settled.take(12))
        val stay = settled.single { it.untilMs != null }
        assertTrue(metres(stay, shop) < 15.0)
        assertTrue((stay.untilMs!! - stay.timeMs!!) >= 8 * 60_000L)
        assertEquals("the walk on is kept", on.takeLast(14), settled.takeLast(14))
        // A slow walk (1 m/s) is not a stay; nor a wait on one spot (a traffic light of 25 s).
        val slow = List(60) { RoutePoint(52.0 + it * 3 / 111_320.0, 5.0, start + it * 3_000L) }
        assertEquals(slow, WorkoutRoute.settle(slow))
        val light = walk + List(8) { RoutePoint(walk.last().lat, 5.0, start + 60_000L + it * 3_000L) }
        assertEquals(light, WorkoutRoute.settle(light))
    }

    /** A slow but steady walk is not cut into stays. */
    @Test fun aSlowSteadyWalkIsNotStays() {
        for (speed in listOf(0.67, 0.5, 0.4)) {
            // A position every 3 s for 10 minutes, a little GPS noise.
            val rnd = java.util.Random(7)
            val walk = List(200) { RoutePoint(52.0 + (it * 3 * speed + (rnd.nextDouble() - 0.5) * 4) / 111_320.0, 5.0, start + it * 3_000L) }
            val settled = WorkoutRoute.settle(walk)
            assertTrue("$speed m/s: no stay", settled.none { it.untilMs != null })
            assertEquals("$speed m/s: every position kept", walk, settled)
        }
        // A real stand still in the middle of a slow walk is still one stay.
        val rnd = java.util.Random(9)
        val before = List(40) { RoutePoint(52.0 + it * 3 * 0.5 / 111_320.0, 5.0, start + it * 3_000L) }
        val here = before.last()
        val still = List(60) { i -> RoutePoint(here.lat + (rnd.nextDouble() - 0.5) * 16 / 111_320.0, 5.0 + (rnd.nextDouble() - 0.5) * 16 / 68_000.0, start + 120_000L + i * 3_000L) }
        assertEquals(1, WorkoutRoute.settle(before + still).count { it.untilMs != null })
    }
}
