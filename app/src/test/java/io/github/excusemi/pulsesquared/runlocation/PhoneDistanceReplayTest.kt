package io.github.excusemi.pulsesquared.runlocation

import org.avmedia.gshockapi.io.RunLocationFrames
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.random.Random

/**
 * A replay of a walk with a stop in a shop: the way there at about 1.2 m/s, a door, a traffic light, a few minutes in
 * the shop with indoor drift (accuracy 12 to 25 m, the phone's speed now and then 0.6 to 1.2 m/s for 1 to 3 positions,
 * about 7 a minute), and the way back with a slow stretch. Made-up timings, the noise from a fixed seed.
 * Before the hysteresis each drift spike sent 1 or 2 m and the watch's auto pause woke and paused again every few seconds.
 */
class PhoneDistanceReplayTest {
    private val written = mutableListOf<Pair<Long, ByteArray>>()
    private val logs = mutableListOf<Pair<Long, String>>()
    private var now = 0L
    private val rnd = Random(5150)
    private var north = 0.0
    private var east = 0.0
    /** The metres really walked. */
    private var walked = 0.0

    @Before fun setUp() {
        PhoneDistance.resetForTest()
        PhoneDistance.ports = PhoneDistance.Ports(
            permitted = { true }, gpsOn = { true }, startUpdates = { true }, stopUpdates = {},
            permissionMissing = {}, log = { logs += now to it }, clock = { now },
        )
        PhoneDistance.onCommand("AA", RunLocationFrames.START, { written += now to it })
    }

    @After fun tearDown() { PhoneDistance.ports = null; PhoneDistance.resetForTest() }

    private fun distances() = written.filter { it.second[1].toInt() == RunLocationFrames.DISTANCE }
    private fun metersOf(b: ByteArray) = (b[7].toInt() and 0xFF) or ((b[8].toInt() and 0xFF) shl 8)

    private fun fix(n: Double, e: Double, acc: Float, speed: Float) =
        Fix(now, 52.0 + n / 111_195.0, 5.0 + e / (111_195.0 * Math.cos(Math.toRadians(52.0))), acc, 0, speed)

    /** [seconds] of walking north at [v] m/s; the phone's speed [shown] (default: about [v]). */
    private fun walk(seconds: Int, v: Double, shown: Float? = null) = repeat(seconds) {
        now += 1_000
        north += v; walked += v
        val acc = 4f + rnd.nextFloat() * 4f
        val n = north + (rnd.nextDouble() - 0.5) * 0.4
        val e = east + (rnd.nextDouble() - 0.5) * 0.4
        PhoneDistance.onFix(fix(n, e, acc, shown ?: (v + (rnd.nextDouble() - 0.5) * 0.3).toFloat()))
        PhoneDistance.tick()
    }

    /**
     * [seconds] standing: the position wanders within [drift] metres, accuracy [accFrom] to [accTo]; [spikesPerMin]
     * times a minute a run of 1 to 3 positions with a speed of 0.6 to 1.2 m/s and a step of 1 to 2 m (drift).
     */
    private fun stand(seconds: Int, drift: Double, accFrom: Float, accTo: Float, spikesPerMin: Int = 0) {
        var dn = 0.0; var de = 0.0; var spike = 0
        repeat(seconds) {
            now += 1_000
            if (spike == 0 && rnd.nextInt(60) < spikesPerMin / 2) spike = 1 + rnd.nextInt(3)
            val step = if (spike > 0) 1.0 + rnd.nextDouble() else 0.4
            dn = (dn + (rnd.nextDouble() - 0.5) * 2 * step).coerceIn(-drift, drift)
            de = (de + (rnd.nextDouble() - 0.5) * 2 * step).coerceIn(-drift, drift)
            val speed = if (spike > 0) 0.6f + rnd.nextFloat() * 0.6f else rnd.nextFloat() * 0.3f
            if (spike > 0) spike--
            PhoneDistance.onFix(fix(north + dn, east + de, accFrom + rnd.nextFloat() * (accTo - accFrom), speed))
            PhoneDistance.tick()
        }
    }

    private fun stops() = logs.filter { it.second.startsWith("standing still:") }
    private fun resumes() = logs.filter { it.second.startsWith("moving again after") }

    @Test fun theWalkToTheShopStopsAtRealStopsOnlyAndDoesNotFlap() {
        walk(140, 1.2)
        val doorAt = now
        walk(5, 0.2, shown = 0.2f)              // a door: no stop
        walk(130, 1.2)
        val lightAt = now
        stand(30, drift = 1.5, accFrom = 4f, accTo = 7f)  // a traffic light: a stop
        walk(70, 1.2)
        val shopAt = now
        stand(280, drift = 4.0, accFrom = 12f, accTo = 25f, spikesPerMin = 7)  // the shop: one stop, drift ignored
        val leftAt = now
        walk(110, 1.2)
        walk(60, 0.7, shown = 0.3f)              // a slow stretch, the phone's speed low: no stop
        walk(120, 1.2)

        val s = stops(); val r = resumes()
        assertEquals(logs.map { it.second }.filter { "standing" in it || "moving again" in it }.toString(), 2, s.size)
        assertEquals(2, r.size)
        assertTrue(s.none { it.first in doorAt..doorAt + 15_000 })
        assertTrue(s[0].first in lightAt..lightAt + 30_000 && r[0].first in lightAt + 30_000..lightAt + 45_000)
        assertTrue(s[1].first in shopAt..shopAt + 30_000 && r[1].first in leftAt..leftAt + 30_000)

        // Not a single frame while standing in the shop (after the stop was judged and the metres before it went out).
        val quietFrom = s[1].first + 10_000
        assertTrue(distances().filter { it.first in quietFrom..leftAt }.toString(), distances().none { it.first in quietFrom..leftAt })
        // While walking the frames keep coming every 3 s or so.
        val walking = distances().filter { it.first in leftAt + 30_000..leftAt + 120_000 }
        assertTrue(walking.zipWithNext { a, b -> b.first - a.first }.all { it <= 4_000 })

        // The distance stays right: the stops cost no metres (within 3 %, the last metres under a whole one aside).
        val sent = distances().sumOf { metersOf(it.second) }
        assertTrue("sent $sent of $walked", sent >= walked * 0.97 - 5 && sent <= walked * 1.03)
        assertTrue(s[1].second, Regex("""standing still: no movement for \d+ s \(\d+ m within 12 s, speed [\d.]+ m/s, accuracy \d+ m\); no distance until it moves again""").matches(s[1].second))
        assertTrue(r[1].second, Regex("""moving again after \d+ s standing still: 3 positions in a row moving, \d+ m from where it stopped, \d+ m within 12 s \(speed [\d.]+ m/s, accuracy \d+ m\); those metres count""").matches(r[1].second))
    }

    @Test fun aLoneSpeedSpikeWhileStoppedSendsNothing() {
        walk(30, 1.2)
        stand(30, drift = 1.0, accFrom = 5f, accTo = 6f)
        assertEquals(1, stops().size)
        val before = distances().size
        // One position at 1 m/s and 3 m off, then still again: no resume, no frame.
        now += 1_000; PhoneDistance.onFix(fix(north + 3.0, east, 5f, 1.0f)); PhoneDistance.tick()
        stand(20, drift = 1.0, accFrom = 5f, accTo = 6f)
        assertEquals(before, distances().size)
        assertEquals(0, resumes().size)
        assertTrue(logs.last { it.second.startsWith("last 60 s") }.second.endsWith(", standing still"))
    }
}
