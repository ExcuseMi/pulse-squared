package io.github.excusemi.pulsesquared.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepTimelineTest {
    private val lines = "2026-11-20T00:10:00,light\n2026-11-20T01:00:00,deep\n2026-11-20T03:00:00,rem"

    @Test fun eachStageLastsUntilTheNextAndTheLastUntilWakeUp() {
        val s = SleepTimeline.segments(lines, "2026-11-20T07:10:00")
        assertEquals(
            listOf(StageSegment("light", 0, 50), StageSegment("deep", 50, 170), StageSegment("rem", 170, 420)),
            s,
        )
    }

    @Test fun theLastStageIsLeftOutWithoutAnEnd() {
        assertEquals(2, SleepTimeline.segments(lines, null).size)
    }

    @Test fun noTimelineOrBadLinesGiveNothing() {
        assertTrue(SleepTimeline.segments(null, null).isEmpty())
        assertTrue(SleepTimeline.segments("junk\n,\nx,y", "2026-11-20T07:10:00").isEmpty())
    }

    /** The spring night (28 March 2027, Amsterdam): 01:30 to 03:30 on the clock is one hour asleep; before, it counted two. */
    @Test fun aStageOverTheSpringChangeLastsTheTimeThatPassed() {
        SleepTimeline.zone = { java.time.ZoneId.of("Europe/Amsterdam") }
        try {
            val st = SleepTimeline.stretches("2027-03-28T01:30:00,light\n2027-03-28T03:30:00,deep", "2027-03-28T04:00:00")
            assertEquals(listOf(3600L, 1800L), st.map { it.seconds })
            // A night without a change is as before.
            assertEquals(listOf(3000L, 7200L), SleepTimeline.stretches(lines, "2026-11-20T03:00:00").map { it.seconds })
        } finally {
            SleepTimeline.zone = { java.time.ZoneId.systemDefault() }
        }
    }
}
