package io.github.excusemi.pulsesquared.autoface

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** Waking up from steps in the morning: while asleep only a rise that is walking counts; with no sleep this night none. */
class FaceRulesWakeStepsTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 3, 4, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private val marks = 120 to 100

    private fun state(asleep: Boolean) = AutoFaceState(tick = at(5, 10), asleep = asleep, steps = 40, hr = 55, wornAt = at(5, 10))

    private fun read(st: AutoFaceState, steps: Long, slept: Boolean = true) = FaceFacts.step(st, AutoFaceInput.Values(at(5, 30), steps, 56), zone, marks, slept = slept)

    @Test fun asleepASmallRiseIsNotWakingUp() {
        assertEquals(0L, read(state(asleep = true), 58).wokeUpAt)
    }

    @Test fun asleepARiseThatIsWalkingIsWakingUp() {
        assertEquals(at(5, 30), read(state(asleep = true), 120).wokeUpAt)
    }

    @Test fun notAsleepASmallRiseIsWakingUp() {
        assertEquals(at(5, 30), read(state(asleep = false), 58).wokeUpAt)
    }

    @Test fun notAsleepAndNoSleepThisNightIsNoWakingUp() {
        assertEquals(0L, read(state(asleep = false), 120, slept = false).wokeUpAt)
    }
}
