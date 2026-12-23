package io.github.excusemi.pulsesquared.wakeup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

/** The phone's steps in the early window: a few from picking it up are no sign, a walk is. */
class WindowStepsTest {
    private val alarm: Instant = Instant.parse("2026-01-10T07:00:00Z")

    @Test fun aFewStepsFromPickingThePhoneUpAreNoSign() {
        val s = WindowSteps()
        repeat(3) { i -> assertFalse(s.detector(i * 500L)); assertFalse(s.counter(i * 500L, 1)) }
    }

    @Test fun aWalkIsASign() {
        val s = WindowSteps()
        assertEquals(9, (0 until 20).indexOfFirst { s.detector(it * 600L) })
    }

    @Test fun theSameStepsFromBothSensorsCountOnce() {
        val s = WindowSteps()
        repeat(9) { i -> assertFalse(s.detector(i * 600L)); assertFalse(s.counter(i * 600L, 1)) }
        assertTrue(s.counter(6_000, 1))
    }

    @Test fun aBatchFromTheCounterCounts() = assertTrue(WindowSteps().counter(0, 12))

    @Test fun strayStepsSpreadOverTheWindowNeverAddUp() {
        val s = WindowSteps()
        repeat(30) { i -> assertFalse(s.detector(i * 61_000L)) }
    }

    /** Why it matters: an unlock with a step sign ends the window, an unlock alone does not. */
    @Test fun onlyWithTheStepSignDoesOneUnlockEndTheWindow() {
        val at = alarm - Duration.ofMinutes(10)
        val m = WakeUpMachine(1, watchFirst = true) { WakeUpProof.Sum(3, 4) }
        val unlocked = m.sign(m.window(Wake(), alarm, alarm - Duration.ofMinutes(30)).wake, at, strong = true, kind = SignKind.PHONE_USE).wake
        assertTrue(unlocked.state is WakeState.Early)
        assertFalse(m.sign(unlocked, at, strong = true, kind = SignKind.PHONE_STEPS).wake.state is WakeState.Early)
    }
}
