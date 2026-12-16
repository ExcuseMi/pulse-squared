package io.github.excusemi.pulsesquared.smartalarm

import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun aSmartAlarmThatWasOnlyNotReadIsNoWriteFailure() {
        val miss = WakeWriteRetry.Miss.NOT_READ
        assertEquals(
            "the smart alarm was not read yet (attempt 1), nothing written, kept as pending: " +
                "next try in 30 s while the link stays up, else at the next connection",
            WakeWriteRetry.missLine(miss, 1, Duration.ofSeconds(30), timed = true, queued = false),
        )
        assertFalse("no warning for a late read", WakeWriteRetry.warns(miss, 1))
        assertFalse("a retry comes soon: no evening check yet", WakeWriteRetry.plansEveningCheck(miss, 1, retrySoon = true))
        assertTrue("still not read on the next try", WakeWriteRetry.plansEveningCheck(miss, 2, retrySoon = true))
        assertTrue("no retry before the next connection", WakeWriteRetry.plansEveningCheck(miss, 1, retrySoon = false))
        assertEquals("the smart alarm was read on attempt 2, the pending check is done", WakeWriteRetry.doneLine(miss, 2))
    }

    @Test
    fun aWriteTheWatchDidNotTakeStillWarns() {
        val miss = WakeWriteRetry.Miss.NOT_WRITTEN
        assertTrue(WakeWriteRetry.missLine(miss, 1, Duration.ofSeconds(30), timed = true, queued = false).startsWith("the watch's alarms were not written (attempt 1)"))
        assertTrue(WakeWriteRetry.warns(miss, 1))
        assertFalse("later attempts are plain lines", WakeWriteRetry.warns(miss, 2))
        assertTrue(WakeWriteRetry.plansEveningCheck(miss, 1, retrySoon = true))
        assertEquals("the pending write went through on attempt 2", WakeWriteRetry.doneLine(miss, 2))
        assertEquals("an earlier process's miss", "the pending write went through", WakeWriteRetry.doneLine(null, null))
    }

    @Test
    fun aCheckThatAlreadyWaitsIsNamedAsTheNextTry() {
        assertEquals(
            "a check that already waits runs right after this one, else next try in 30 s while the link stays up, else at the next connection",
            WakeWriteRetry.nextTry(Duration.ofSeconds(30), timed = true, queued = true),
        )
        assertEquals("next try at the next connection", WakeWriteRetry.nextTry(Duration.ofSeconds(30), timed = false, queued = false))
    }
}
