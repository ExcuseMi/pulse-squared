package io.github.excusemi.pulsesquared.runlocation

import io.github.excusemi.pulsesquared.history.RoutePointRow
import io.github.excusemi.pulsesquared.history.WorkoutRoute
import org.avmedia.gshockapi.io.RunLocationFrames
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The route of a phone GPS workout: thinned, written in batches, a pause or a link back starts a new stretch, counts only in the log. */
class RouteRecorderTest {
    private val stored = mutableListOf<RoutePointRow>()
    private val logs = mutableListOf<String>()
    private var now = 1_000_000L
    private var ended = 0

    @Before fun setUp() {
        PhoneDistance.resetForTest()
        RouteRecorder.resetForTest()
        RouteRecorder.sink = { _, rows -> stored += rows }
        RouteRecorder.onSessionEnd = { ended++ }
        PhoneDistance.ports = PhoneDistance.Ports(
            permitted = { true }, gpsOn = { true }, startUpdates = { true }, stopUpdates = {}, permissionMissing = {},
            log = { logs += it }, clock = { now },
            route = { w, f, s -> RouteRecorder.onPosition(w, f, s) },
            routeDone = { e -> if (e) RouteRecorder.end() else RouteRecorder.flush() },
        )
    }

    @After fun tearDown() { PhoneDistance.ports = null; PhoneDistance.resetForTest(); RouteRecorder.resetForTest() }

    private fun fix(northM: Double, speed: Float = 2.5f) = Fix(now, 52.0 + northM / 111_195.0, 5.0, 5f, 0, speed)
    private fun run(seconds: Int, from: Double, perSec: Double) { for (t in 1..seconds) { now += 1_000; PhoneDistance.onFix(fix(from + t * perSec)); PhoneDistance.tick() } }
    private fun command(c: Int) = PhoneDistance.onCommand("AA", c) {}

    @Test fun thinnerKeepsTheFirstThenEveryThreeSecondsAndMetres() {
        val t = RouteThinner()
        fun f(s: Int, m: Double) = Fix(s * 1000L, 52.0 + m / 111_195.0, 5.0, 5f)
        assertTrue(t.take(f(0, 0.0), true) != null)
        assertEquals(null, t.take(f(1, 3.0), false))
        assertEquals(null, t.take(f(3, 2.0), false))
        assertTrue(t.take(f(4, 10.0), false) != null)
        // A new stretch keeps its first however close.
        assertEquals(5_000L, t.take(f(5, 10.5), true)!!.stretchMs)
    }

    @Test fun aRunWithAPauseIsTwoStretchesWrittenInBatchesAndTheLogHasCountsOnly() {
        command(RunLocationFrames.START)
        run(120, 0.0, 2.5)
        assertTrue("written in batches while it runs", stored.size >= RouteRecorder.BATCH)
        command(RunLocationFrames.SUSPEND)
        run(30, 300.0, 0.0)
        command(RunLocationFrames.RESUME)
        run(60, 500.0, 2.5)
        command(RunLocationFrames.STOP)
        val stretches = stored.groupBy { it.stretchMs }
        assertEquals(2, stretches.size)
        // One per 3 s or so: about 40 and 20, never all 180.
        assertTrue(stored.size.toString(), stored.size in 50..70)
        assertTrue(stored.zipWithNext().all { (a, b) -> b.timeMs - a.timeMs >= RouteThinner.MIN_GAP_MS })
        assertEquals(1, ended)
        assertEquals(2, WorkoutRoute.phoneStretches(stored).size)
        assertTrue(logs.last(), logs.last().endsWith("${stored.size} route positions kept"))
        assertTrue(logs.none { it.contains("52.0") || it.contains("5.0,") })
    }

    @Test fun standingStillAddsNothing() {
        command(RunLocationFrames.START)
        for (i in 1..60) { now += 1_000; PhoneDistance.onFix(fix(0.0, speed = 0f)) }
        command(RunLocationFrames.STOP)
        assertEquals(1, stored.size)
    }
}
