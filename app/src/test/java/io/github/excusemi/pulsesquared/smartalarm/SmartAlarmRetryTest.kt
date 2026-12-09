package io.github.excusemi.pulsesquared.smartalarm

import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test

/** A wake-up write the watch did not take is tried again after 30 s, 2 min, then every 10 min; a new plan counts anew. */
class SmartAlarmRetryTest {
    @Test
    fun theWaitsGrowThenStayAtTenMinutes() {
        assertEquals(Duration.ofSeconds(30), WakeWriteRetry.delayAfter(1))
        assertEquals(Duration.ofMinutes(2), WakeWriteRetry.delayAfter(2))
        assertEquals(Duration.ofMinutes(10), WakeWriteRetry.delayAfter(3))
        assertEquals(Duration.ofMinutes(10), WakeWriteRetry.delayAfter(7))
        assertEquals("never shorter than the first", Duration.ofSeconds(30), WakeWriteRetry.delayAfter(0))
    }

    @Test
    fun theCountGoesOnForTheSamePlanAndStartsAgainForANewOne() {
        assertEquals(1, WakeWriteRetry.attempts(null, samePlan = false))
        assertEquals(2, WakeWriteRetry.attempts(1, samePlan = true))
        assertEquals(4, WakeWriteRetry.attempts(3, samePlan = true))
        assertEquals("the plan changed", 1, WakeWriteRetry.attempts(3, samePlan = false))
    }

    @Test
    fun theWaitInTheLog() {
        assertEquals("30 s", WakeWriteRetry.text(Duration.ofSeconds(30)))
        assertEquals("2 min", WakeWriteRetry.text(Duration.ofMinutes(2)))
        assertEquals("10 min", WakeWriteRetry.text(Duration.ofMinutes(10)))
    }
}
