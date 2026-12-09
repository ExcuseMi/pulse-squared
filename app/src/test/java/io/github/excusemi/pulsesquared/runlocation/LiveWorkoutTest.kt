package io.github.excusemi.pulsesquared.runlocation

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** The live session of the Workouts tab: positions appended in stretches, the metres sent, pauses left out of the time, pace. */
class LiveWorkoutTest {
    private var now = 1_000_000L
    private val running = PhoneDistance.State(PhoneDistance.Phase.RUNNING, "w1", startedAtMs = 1_000_000L)

    @Before fun setUp() { LiveWorkout.resetForTest(); LiveWorkout.clock = { now } }
    @After fun tearDown() = LiveWorkout.resetForTest()

    /** A position [m] metres north of the start at [t]. */
    private fun fix(t: Long, m: Double) = Fix(t, 51.0 + m / 111_195.0, -30.0, 5f)

    @Test fun noSessionNoCard() {
        LiveWorkout.onPosition(fix(now, 0.0), true)
        assertNull(LiveWorkout.state.value)
    }

    @Test fun waitsForTheFirstFixThenAppendsPositions() {
        LiveWorkout.onState(running)
        assertEquals(LiveWorkout.Status.WAITING, LiveWorkout.state.value!!.status)
        LiveWorkout.onPosition(fix(now, 0.0), true)
        for (i in 1..20) LiveWorkout.onPosition(fix(now + i * 1_000L, i * 3.0), false)
        val s = LiveWorkout.state.value!!
        assertEquals(LiveWorkout.Status.RUNNING, s.status)
        assertEquals(1, s.stretches.size)
        // Thinned as the saved route: one in 3 s.
        assertEquals(7, s.stretches[0].size)
        assertEquals(51.0 + 60.0 / 111_195.0, s.current!!.lat, 1e-9)
        LiveWorkout.onState(running.copy(meters = 57, sent = 5))
        assertEquals(57, LiveWorkout.state.value!!.meters)
        // 60 m in the last 20 s and a second: about 2.9 m/s.
        now += 20_000
        assertEquals(60.0 / 21.0, LiveWorkout.state.value!!.speedMs(now)!!, 0.01)
    }

    @Test fun aPauseIsLeftOutOfTheTimeAndAResumeStartsAStretch() {
        LiveWorkout.onState(running)
        LiveWorkout.onPosition(fix(now, 0.0), true)
        now += 60_000
        LiveWorkout.onState(running.copy(phase = PhoneDistance.Phase.SUSPENDED))
        val paused = LiveWorkout.state.value!!
        assertEquals(LiveWorkout.Status.PAUSED, paused.status)
        assertNull(paused.speedMs(now))
        now += 30_000
        assertEquals(60_000, LiveWorkout.state.value!!.elapsedMs(now))
        LiveWorkout.onState(running)
        now += 10_000
        assertEquals(70_000, LiveWorkout.state.value!!.elapsedMs(now))
        LiveWorkout.onPosition(fix(now, 500.0), true)
        assertEquals(2, LiveWorkout.state.value!!.stretches.size)
    }

    @Test fun theEndClearsTheSessionAndANewStartBeginsAfresh() {
        LiveWorkout.onState(running)
        LiveWorkout.onPosition(fix(now, 0.0), true)
        LiveWorkout.onState(running.copy(phase = PhoneDistance.Phase.IDLE))
        assertNull(LiveWorkout.state.value)
        LiveWorkout.onState(running.copy(startedAtMs = now + 1))
        val s = LiveWorkout.state.value!!
        assertEquals(0, s.stretches.size)
        assertNull(s.current)
    }

    @Test fun tooLittleDistanceIsNoPaceYet() {
        LiveWorkout.onState(running)
        LiveWorkout.onPosition(fix(now, 0.0), true)
        LiveWorkout.onPosition(fix(now + 2_000, 6.0), false)
        assertNull(LiveWorkout.state.value!!.speedMs(now + 2_000))
    }
}
