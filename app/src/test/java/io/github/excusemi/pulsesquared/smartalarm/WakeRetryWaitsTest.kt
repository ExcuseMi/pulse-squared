package io.github.excusemi.pulsesquared.smartalarm

import io.github.excusemi.pulsesquared.watch.PerWatch
import java.io.File
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 12-18 04:31-04:32: a refused wake-up write said "next try in 30 s", "2 min", "10 min", yet each plan made again
 * ("the Alarms page opened", "a wake-up alarm changed") and the link's own queued check wrote it again at once: 4 refused
 * writes in 20 s. The same plan on the same link now waits for its retry time; a new content or a new link goes now.
 */
class WakeRetryWaitsTest {
    @After fun tearDown() = PerWatch.resetForTest()

    private val due = WakeWriteRetry.Due(plan = "08:00|08:03", link = 3, at = 30_000L)

    @Test fun theSamePlanOnTheSameLinkWaitsForItsRetryTime() {
        assertEquals(Duration.ofMillis(24_000), WakeWriteRetry.waitLeft(due, "08:00|08:03", 3, now = 6_000L))
        assertEquals(Duration.ofMillis(1_400), WakeWriteRetry.waitLeft(due, "08:00|08:03", 3, now = 28_600L))
    }

    @Test fun itsTimeANewContentOrANewLinkGoesNow() {
        assertNull("the timer's own try", WakeWriteRetry.waitLeft(due, "08:00|08:03", 3, now = 30_000L))
        assertNull("the person's edit with a new time writes at once", WakeWriteRetry.waitLeft(due, "07:30|07:33", 3, now = 6_000L))
        assertNull("the next connection", WakeWriteRetry.waitLeft(due, "08:00|08:03", 4, now = 6_000L))
        assertNull("nothing pending", WakeWriteRetry.waitLeft(null, "08:00|08:03", 3, now = 6_000L))
    }

    @Test fun theHeldCheckSaysWhyAndWhen() {
        assertEquals(
            "not read (the wake-up plan made again: the Alarms page opened): the same plan as the write the watch did not take (attempt 1), tried again in 24 s",
            WakeWriteRetry.waitLine("the wake-up plan made again: the Alarms page opened", Duration.ofSeconds(24), 1),
        )
    }

    @Test fun eachNewLinkOfAWatchCountsOne() {
        val a = "aa:00:00:00:00:01"
        assertEquals(0, PerWatch.link(a))
        PerWatch.linkUp(a)
        PerWatch.linkUp(a) // said again while up: the same link
        assertEquals(1, PerWatch.link(a))
        PerWatch.linkDown(a)
        assertEquals("the last link until the next", 1, PerWatch.link(a))
        PerWatch.linkUp(a)
        assertEquals(2, PerWatch.link(a.uppercase()))
    }

    @Test fun theRunnerChecksTheWaitBeforeItReads() {
        val src = File("src/main/java/io/github/excusemi/pulsesquared/smartalarm/SmartAlarmRunner.kt").readText()
        val gate = src.indexOf("WakeWriteRetry.waitLeft(p?.due, plan, linkNow(), monotonicMs())")
        assertTrue(gate > 0)
        assertTrue("before the read", gate < src.indexOf("reading the watch's alarms (\$reason)"))
    }
}
