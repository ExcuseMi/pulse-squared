package io.github.excusemi.pulsesquared.wakeup

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class PhoneProofSensorsTest {
    @Test fun stepsStartAtLiveBaselineAndHandleReset() {
        val sensor = PhoneStepProof(5)
        assertEquals(0, sensor.sample(1200).count)
        assertEquals(2, sensor.sample(1202).count)
        assertEquals(2, sensor.sample(2).count)
        assertEquals(2, sensor.sample(-1).count)
        assertTrue(sensor.sample(10).complete)
        assertEquals(5, sensor.sample(100).count)
    }

    @Test fun uprightRequiresContinuousStillSamples() {
        val sensor = PhoneUprightProof()
        val start = Instant.parse("2026-01-01T00:00:00Z")
        for (s in 0L..10L) assertFalse(sensor.sample(start.plusSeconds(s), 0f, 9.8f, 0f).complete)
        assertTrue(sensor.sample(start.plusSeconds(11), 0f, 9.8f, 0f).complete)
    }

    @Test fun movementAndGapsRestartTheHold() {
        val sensor = PhoneUprightProof()
        val start = Instant.parse("2026-01-01T00:00:00Z")
        for (s in 0L..8L) sensor.sample(start.plusSeconds(s), 0f, 9.8f, 0f)
        sensor.sample(start.plusSeconds(9), 5f, 8f, 0f)
        for (s in 10L..20L) assertFalse(sensor.sample(start.plusSeconds(s), 0f, 9.8f, 0f).complete)
        sensor.sample(start.plusSeconds(23), 0f, 9.8f, 0f)
        for (s in 24L..33L) assertFalse(sensor.sample(start.plusSeconds(s), 0f, 9.8f, 0f).complete)
        assertTrue(sensor.sample(start.plusSeconds(34), 0f, 9.8f, 0f).complete)
    }

    @Test fun walkingHushesUntilTheStepsStop() {
        val hush = WalkingHush()
        val t = Instant.parse("2026-01-01T08:05:00Z")
        assertFalse(hush.hushed(t))
        assertTrue(hush.step(t))
        assertFalse(hush.step(t.plusSeconds(5)))
        assertTrue(hush.hushed(t.plusSeconds(24)))
        assertFalse(hush.hushed(t.plusSeconds(25)))
        assertTrue(hush.step(t.plusSeconds(30)))
    }
}
