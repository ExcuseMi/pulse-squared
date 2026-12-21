package io.github.excusemi.pulsesquared.runlocation

import org.avmedia.gshockapi.io.RunLocationFrames
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The phone's answers to a watch workout's 0x48, with a fake watch link, fake phone parts and a fake clock. */
class PhoneDistanceTest {
    private val written = mutableListOf<Pair<Long, ByteArray>>()
    private val reply: (ByteArray) -> Unit = { written += now to it }
    private val logs = mutableListOf<String>()
    private var permitted = true
    private var gps = true
    private var updates = false
    private var asked = false
    private var now = 0L
    private var setupDone = true
    private var afterSetup: (() -> Unit)? = null
    private val stretches = mutableListOf<Boolean>()

    @Before fun setUp() {
        PhoneDistance.resetForTest()
        PhoneDistance.ports = PhoneDistance.Ports(
            permitted = { permitted }, gpsOn = { gps },
            startUpdates = { updates = true; true }, stopUpdates = { updates = false },
            permissionMissing = { asked = true }, log = { logs += it }, clock = { now },
            setupDone = { setupDone }, afterSetup = { _, run -> afterSetup = run },
            route = { _, _, newStretch -> stretches += newStretch }, phoneState = { "screen off" },
        )
    }

    @After fun tearDown() { PhoneDistance.ports = null; PhoneDistance.resetForTest() }

    private fun hex(b: ByteArray) = b.joinToString(" ") { "%02X".format(it) }

    private fun distances() = written.filter { it.second[1].toInt() == RunLocationFrames.DISTANCE }
    private fun metersOf(b: ByteArray) = (b[7].toInt() and 0xFF) or ((b[8].toInt() and 0xFF) shl 8)

    // Metres north of 52 N, 5 E.
    private fun fix(northM: Double, acc: Float? = 5f, ageMs: Long = 0, speed: Float? = 1.3f) =
        Fix(now, 52.0 + northM / 111_195.0, 5.0, acc, ageMs, speed)

    /** One second: the clock, then a position at [northM] (none when null), then the service's tick. */
    private fun second(northM: Double?, speed: Float? = 1.3f, acc: Float? = 5f) {
        now += 1_000
        if (northM != null) PhoneDistance.onFix(fix(northM, acc = acc, speed = speed))
        PhoneDistance.tick()
    }

    private fun start(command: Int = RunLocationFrames.START) = PhoneDistance.onCommand("AA", command, reply)

    @Test fun startIsAnsweredReady() {
        start()
        assertEquals("48 03 00 C8 00 14 0A 00 00 34 01 40 01 01 00 DC 05", hex(written.single().second))
        assertTrue(updates)
        assertEquals(PhoneDistance.Phase.RUNNING, PhoneDistance.state.value.phase)
    }

    @Test fun aSteadyWalkGoesOutEveryThreeSecondsInEvenSteps() {
        start()
        for (t in 0..180) second(t * 1.3)
        val frames = distances()
        val gaps = frames.zipWithNext { a, b -> b.first - a.first }
        assertTrue(gaps.toString(), gaps.all { it in 3_000L..4_000L })
        val steps = frames.map { metersOf(it.second) }
        val average = steps.average()
        assertTrue(steps.toString(), steps.all { it <= 2 * average && it >= 3 })
        // 180 s at 1.3 m/s, less the first position (it only sets the point) and the metres still under a whole one.
        assertTrue(PhoneDistance.state.value.meters.toString(), PhoneDistance.state.value.meters in 225..234)
        assertTrue(logs.toString(), logs.any { it.startsWith("last 60 s: 60 positions, 59 counted (moving by speed 59, by 12 s distance 0, beyond accuracy 0), 0 standing still (longest 0 s)") })
    }

    @Test fun standingStillSendsNothing() {
        start()
        val jitter = listOf(0.0, 2.5, -1.8, 3.1, -2.2, 0.7)
        for (t in 0..120) second(jitter[t % jitter.size], speed = 0.1f, acc = 8f)
        assertTrue(distances().isEmpty())
        // Without a speed the accuracy alone decides.
        for (t in 0..30) second(jitter[t % jitter.size], speed = null, acc = 8f)
        assertTrue(distances().isEmpty())
    }

    @Test fun aGapIsNotSentInOneStep() {
        start()
        for (t in 0..30) second(t * 1.3)
        val before = distances().size
        // 25 s without a position, then one 32 m on: spread over the next frames, none over twice the average.
        repeat(25) { second(null) }
        for (t in 0..30) second(30 * 1.3 + 32 + t * 1.3)
        val steps = distances().drop(before).map { metersOf(it.second) }
        assertTrue(steps.toString(), steps.all { it <= 8 })
        assertTrue(logs.filter { it.startsWith("position left out") }.toString(), logs.none { it.startsWith("position left out") })
    }

    @Test fun badPositionsAreLeftOutAndLogged() {
        start()
        second(0.0)
        second(1.3, acc = 30f)
        second(2.6, acc = null)
        now += 1_000; PhoneDistance.onFix(fix(3.9, ageMs = 10_000))
        second(500.0)
        assertEquals(4, PhoneDistance.state.value.skipped)
        assertTrue(logs.any { it == "position left out (accuracy 30 m, 30 m at most)" })
        assertTrue(logs.any { it == "position left out (10 s old)" })
        assertTrue(logs.any { it.startsWith("position left out (a jump") })
        // The jump moved nothing: the next one measures from the last counted position.
        for (t in 5..12) second(t * 1.3)
        assertTrue(distances().all { metersOf(it.second) < 10 })
    }

    @Test fun stopEndsIt() {
        start()
        for (t in 0..10) second(t * 1.3)
        start(RunLocationFrames.STOP)
        assertFalse(updates)
        assertEquals(PhoneDistance.Phase.IDLE, PhoneDistance.state.value.phase)
        val sent = written.size
        second(20.0)
        assertEquals(sent, written.size)
        assertTrue(logs.last(), logs.last().startsWith("phone GPS off (the watch's stop)"))
    }

    @Test fun suspendKeepsTheGpsAndSendsNothingResumeMeasuresAfresh() {
        start()
        for (t in 0..10) second(t * 1.3)
        start(RunLocationFrames.SUSPEND)
        assertTrue(updates)
        assertEquals(PhoneDistance.Phase.SUSPENDED, PhoneDistance.state.value.phase)
        val sent = written.size
        for (t in 0..20) second(100.0 + t * 1.3)
        assertEquals(sent, written.size)
        start(RunLocationFrames.RESUME)
        // The walk during the pause is not sent: the first position after the resume only sets the point.
        for (t in 0..10) second(500.0 + t * 1.3)
        assertTrue(distances().drop(1).all { metersOf(it.second) < 10 })
        assertTrue(PhoneDistance.state.value.meters < 30)
    }

    @Test fun aCommandDuringTheSetupIsAnsweredAfterIt() {
        setupDone = false
        start()
        assertTrue(written.isEmpty())
        assertFalse(updates)
        setupDone = true
        afterSetup!!.invoke()
        assertEquals(RunLocationFrames.READY, written.single().second[1].toInt())
        assertTrue(updates)
    }

    @Test fun noPermissionIsAnsweredNoGps() {
        permitted = false
        start()
        assertEquals("48 04 00 C8 00 14 0A 00 00 34 01 40 01 01 00 DC 05", hex(written.single().second))
        assertTrue(asked)
        assertFalse(updates)
        assertTrue(logs.last().contains("answered no GPS"))
    }

    @Test fun gpsOffIsAnsweredNoGps() {
        gps = false
        start()
        assertEquals(RunLocationFrames.CANNOT, written.single().second[1].toInt())
        assertFalse(asked)
    }

    @Test fun aSavedWorkoutThatEndedAfterTheStartStopsTheGps() {
        now = 1_000_000
        start()
        // An older workout read later does not end it; another watch's neither.
        PhoneDistance.onWorkoutSaved("AA", now - 10 * 60_000)
        PhoneDistance.onWorkoutSaved("BB", now + 60_000)
        assertTrue(updates)
        PhoneDistance.onWorkoutSaved("AA", now + 8 * 60_000)
        assertFalse(updates)
        assertEquals(PhoneDistance.Phase.IDLE, PhoneDistance.state.value.phase)
        assertTrue(logs.last(), logs.last().startsWith("phone GPS off (the watch saved the workout"))
    }

    @Test fun aWorkoutWaitingAfterNoneWasWaitingStopsTheGps() {
        start()
        // Waiting from before the start: an older workout.
        PhoneDistance.onWorkoutsWaiting("AA", true)
        assertTrue(updates)
        PhoneDistance.onWorkoutsWaiting("AA", false)
        PhoneDistance.onWorkoutsWaiting("AA", true)
        assertFalse(updates)
        assertTrue(logs.last(), logs.last().startsWith("phone GPS off (the watch has a new workout to read)"))
    }

    @Test fun aStartAgainKeepsTheSessionSoItsSaveStillEndsIt() {
        now = 1_000_000
        start()
        for (t in 0..10) second(t * 1.3)
        val meters = PhoneDistance.state.value.meters
        now += 13 * 60_000
        start()
        assertTrue(logs.last(), logs.last().contains("the same workout goes on"))
        assertEquals(meters, PhoneDistance.state.value.meters)
        assertEquals(1_000_000, PhoneDistance.state.value.startedAtMs)
        PhoneDistance.onWorkoutSaved("AA", 1_000_000 + 8 * 60_000)
        assertFalse(updates)
    }

    @Test fun aResumeWithNothingRunningStartsIt() {
        start(RunLocationFrames.RESUME)
        assertEquals(RunLocationFrames.READY, written.single().second[1].toInt())
        assertTrue(updates)
        assertTrue(logs.last(), logs.last().contains("its start did not reach the app"))
    }

    @Test fun aStopWithNothingRunningStartsNothing() {
        start(RunLocationFrames.STOP)
        assertTrue(written.isEmpty())
        assertFalse(updates)
        assertEquals(PhoneDistance.Phase.IDLE, PhoneDistance.state.value.phase)
    }

    @Test fun theLinkGoneKeepsTheRouteAndSendsItsMetresOnceBack() {
        start()
        for (t in 0..10) second(t * 1.3)
        PhoneDistance.onLink("AA", up = false)
        val sent = written.size
        for (t in 11..40) second(t * 1.3)
        assertEquals(sent, written.size)
        PhoneDistance.onLink("AA", up = true)
        assertTrue(logs.last(), logs.last().startsWith("the watch's link is back after 30 s: the GPS stays on, 39 m measured meanwhile go to the watch"))
        // The watch's own start after the new link: the same workout, its route and reference point go on.
        now += 2_000
        start()
        assertTrue(logs.last(), logs.last().contains("the same workout goes on after the new link"))
        for (t in 43..120) second(t * 1.3)
        // One stretch only, and every metre walked reached the watch, none in a spike.
        assertEquals(listOf(true), stretches.filter { it })
        val m = PhoneDistance.state.value.meters
        assertTrue(m.toString(), m in 150..157)
        assertTrue(distances().map { metersOf(it.second) }.toString(), distances().all { metersOf(it.second) <= 2 * 4 + 1 })
    }

    @Test fun aStartAgainLongAfterTheLinkCameBackKeepsTheRoute() {
        start()
        for (t in 0..10) second(t * 1.3)
        PhoneDistance.onLink("AA", up = false)
        PhoneDistance.onLink("AA", up = true)
        now += PhoneDistance.RECONNECT_START_MS + 1
        start()
        assertTrue(logs.last(), logs.last().endsWith("(it was on: the same workout goes on, its route and distance go on)"))
        for (t in 12..30) second(t * 1.3)
        // The same route stretch: the start again measures on, it does not split the line.
        assertEquals(listOf(true), stretches.filter { it })
    }

    @Test fun aStartAgainWithoutANewLinkKeepsTheRoute() {
        start()
        for (t in 0..10) second(t * 1.3)
        start()
        for (t in 11..30) second(t * 1.3)
        assertEquals(listOf(true), stretches.filter { it })
    }

    @Test fun theLinkGoneEndsTheGpsAfterFiveMinutes() {
        start()
        for (t in 0..10) second(t * 1.3)
        PhoneDistance.onLink("AA", up = false)
        now += PhoneDistance.LINK_GONE_MS - 1
        assertTrue(PhoneDistance.tick())
        now += 1
        assertFalse(PhoneDistance.tick())
        assertFalse(updates)
        assertTrue(logs.last(), logs.last().startsWith("phone GPS off (the watch's link was gone for 5 min)"))
    }

    @Test fun aGapInThePositionsIsLoggedWithThePhoneState() {
        start()
        for (t in 0..10) second(t * 1.3)
        repeat(15) { second(null) }
        assertEquals(1, logs.count { it == "no position for 10 s (screen off)" })
        second(30.0)
        assertTrue(logs.last(), logs.any { it == "positions back after 16 s (screen off)" })
        repeat(5) { second(null) }
        assertEquals(1, logs.count { it.startsWith("no position") })
    }

    @Test fun aSlowWalkWithALowSpeedAndAPoorAccuracyIsNotStandingStill() {
        start()
        // Just out of the door: 1 m/s, the phone says 0.3 m/s or nothing, accuracy 15 m.
        for (t in 0..90) second(t * 1.0, speed = if (t % 2 == 0) 0.3f else null, acc = 15f)
        val frames = distances()
        val gaps = frames.zipWithNext { a, b -> b.first - a.first }
        assertTrue(gaps.toString(), gaps.all { it <= 4_000L })
        assertTrue(frames.first().first - written.first().first < 12_000L)
        assertTrue(PhoneDistance.state.value.meters.toString(), PhoneDistance.state.value.meters >= 80)
        assertTrue(logs.toString(), logs.any { Regex("by 12 s distance [1-9]").containsMatchIn(it) })
    }

    @Test fun standingStillForLongDoesNotEndIt() {
        start()
        for (t in 0..60) second(t * 1.3)
        // 25 minutes in a cafe: drift, no distance; the watch pauses by itself (no 0x48).
        val jitter = listOf(0.0, 2.5, -1.8, 3.1, -2.2, 0.7)
        val at = 60 * 1.3
        repeat(25 * 60) { i -> second(at + jitter[i % jitter.size], speed = 0.1f, acc = 8f) }
        assertTrue(updates)
        assertEquals(PhoneDistance.Phase.RUNNING, PhoneDistance.state.value.phase)
        assertTrue(logs.toString(), logs.none { it.startsWith("phone GPS off") })
        // Walking on: the distance goes to the watch again.
        val before = distances().size
        for (t in 1..60) second(at + t * 1.3)
        assertTrue(distances().size > before)
    }

    @Test fun anotherWatchDoesNotTakeOverTheRunningWorkout() {
        start()
        for (t in 0..10) second(t * 1.3)
        val other = mutableListOf<ByteArray>()
        PhoneDistance.onCommand("BB", RunLocationFrames.START, { other += it })
        assertEquals(hex(RunLocationFrames.answer(RunLocationFrames.CANNOT)), hex(other.single()))
        assertEquals("${RunLocationFrames.name(RunLocationFrames.START)} from another watch: answered no GPS (the phone's GPS runs for the workout of the watch that started it)", logs.last())
        PhoneDistance.onCommand("BB", RunLocationFrames.STOP, { other += it })
        assertTrue(updates)
        assertEquals("AA", PhoneDistance.state.value.watch)
        assertEquals(PhoneDistance.Phase.RUNNING, PhoneDistance.state.value.phase)
    }

    @Test fun aLongPauseEndsItAndTheResumeTurnsItOn() {
        start()
        start(RunLocationFrames.SUSPEND)
        now += PhoneDistance.PAUSE_MAX_MS - 1
        assertTrue(PhoneDistance.tick())
        now += 1
        assertFalse(PhoneDistance.tick())
        assertFalse(updates)
        assertTrue(logs.last(), logs.last().startsWith("phone GPS off (the watch's pause lasted 20 min, its resume turns it on again)"))
        start(RunLocationFrames.RESUME)
        assertTrue(updates)
    }

    @Test fun theLongestSessionEndsIt() {
        start()
        var north = 0.0
        while (now < PhoneDistance.MAX_SESSION_MS) {
            now += 59_000
            north += 100.0
            second(north)
        }
        assertFalse(updates)
        assertTrue(logs.last(), logs.last().startsWith("phone GPS off (it ran 6 h"))
    }

    @Test fun tickWithNothingRunningTellsTheServiceToEnd() {
        assertFalse(PhoneDistance.tick())
    }
}
