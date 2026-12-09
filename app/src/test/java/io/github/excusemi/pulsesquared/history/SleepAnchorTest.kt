package io.github.excusemi.pulsesquared.history

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** [SleepTimeline.anchored]: a timeline whose start time is off is placed at falling asleep, always. Made-up nights. */
class SleepAnchorTest {
    /** A timeline 5 h before its 4 h window: light 120, deep 60, REM 50, awake 10, then the end line. */
    private fun night(woke: String = "2026-11-10T05:00:00", deep: Int = 60) = NightRow(
        "2026-11-10", fellAsleep = "2026-11-10T01:00:00", wokeUp = woke, deepMin = deep, lightMin = 120, remMin = 50, awakeMin = 10,
        stages = listOf("2026-11-09T20:00:00,light", "2026-11-09T22:00:00,deep", "2026-11-09T23:00:00,rem",
            "2026-11-09T23:50:00,awake", "2026-11-10T00:00:00,light").joinToString("\n"),
    )

    @Test fun aMatchingTimelineAsLongAsTheWindowStartsAtFallingAsleep() {
        val a = SleepTimeline.anchored(night())
        assertEquals(LocalDateTime.parse("2026-11-10T01:00"), SleepTimeline.start(a.stages))
        assertEquals(
            listOf(StageSegment("light", 0, 120), StageSegment("deep", 120, 180), StageSegment("rem", 180, 230), StageSegment("awake", 230, 240)),
            SleepTimeline.nightSegments(a),
        )
        assertEquals(LocalDateTime.parse("2026-11-10T01:00"), HypnogramModel.of(night())!!.start)
    }

    @Test fun aMinuteOrTwoOffTheWindowStillAnchors() {
        assertEquals(LocalDateTime.parse("2026-11-10T01:00"), SleepTimeline.start(SleepTimeline.anchored(night(woke = "2026-11-10T05:02:00")).stages))
    }

    @Test fun aDifferentLengthIsPlacedAtFallingAsleepToo() {
        // The stage times count from the night's start whatever the timeline's length.
        val n = night(woke = "2026-11-10T05:05:00")
        assertEquals(LocalDateTime.parse("2026-11-10T01:00"), SleepTimeline.start(SleepTimeline.anchored(n).stages))
    }

    @Test fun stagesThatDoNotMatchTheTotalsArePlacedAndTheCheckSaysSo() {
        val n = night(deep = 90)
        val a = SleepTimeline.anchored(n)
        assertEquals(LocalDateTime.parse("2026-11-10T01:00"), SleepTimeline.start(a.stages))
        assertEquals(SleepCheck.Result.Mismatch(mapOf("deep" to -30)), SleepCheck.of(a))
    }

    @Test fun aTimelineInPlaceIsTheSameRow() {
        val a = SleepTimeline.anchored(night())
        assertSame(a, SleepTimeline.anchored(a))
    }

    @Test fun withoutAFellAsleepTimeNothingMoves() {
        val n = night().copy(fellAsleep = null)
        assertSame(n, SleepTimeline.anchored(n))
    }
}
