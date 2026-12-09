package io.github.excusemi.pulsesquared.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hypnogram of a night: one row per stage whose drawn stretches and label agree with the stored totals. */
class HypnogramTest {
    private val d = "2026-11-20"
    private val timeline = listOf("00:10" to "light", "01:00" to "deep", "02:30" to "light", "04:00" to "rem", "05:00" to "awake", "05:10" to "light")
        .joinToString("\n") { (t, s) -> "${d}T$t:00,$s" }
    private val night = NightRow(d, fellAsleep = "${d}T00:10:00", wokeUp = "${d}T07:00:00", totalMin = 400,
        deepMin = 90, lightMin = 250, remMin = 60, awakeMin = 10, stages = timeline)

    /** Rows top to bottom awake, light, deep, rem, on purpose. */
    @Test fun rowsAreAwakeLightDeepRem() {
        val h = HypnogramModel.of(night)!!
        assertEquals(listOf("awake", "light", "deep", "rem"), h.rows.map { it.stage })
    }

    @Test fun segmentMinutesOfEachRowAddUpToTheStoredStageTotal() {
        val h = HypnogramModel.of(night)!!
        val stored = mapOf("awake" to 10, "rem" to 60, "light" to 250, "deep" to 90)
        assertEquals(HypnogramModel.ORDER, h.rows.map { it.stage })
        h.rows.forEach { r ->
            assertEquals("${r.stage}: drawn minutes", stored[r.stage], r.segmentMinutes)
            assertEquals("${r.stage}: label minutes", stored[r.stage], r.minutes)
        }
        assertEquals(listOf(2, 61, 22, 15), h.rows.map { it.percent })
        assertEquals(410, h.endMin)
    }

    @Test fun wakeUpsOfThreeMinutesEachKeepTheirOwnStretch() {
        val lines = (0 until 8).flatMap { i -> listOf("%02d:00".format(i) to "light", "%02d:57".format(i) to "awake") }
            .joinToString("\n") { (t, s) -> "${d}T$t:00,$s" }
        val h = HypnogramModel.of(NightRow(d, wokeUp = "${d}T08:00:00", stages = lines))!!
        val awake = h.rows.first { it.stage == "awake" }
        assertEquals(8, awake.segments.size)
        assertEquals(24, awake.minutes)
    }

    @Test fun stretchesUnderThreeMinutesAreDrawnAsPartOfANeighbourButKeepTheirMinutes() {
        val lines = (0 until 8).flatMap { i -> listOf("%02d:00".format(i) to "light", "%02d:58".format(i) to "awake") }
            .joinToString("\n") { (t, s) -> "${d}T$t:00,$s" }
        val h = HypnogramModel.of(NightRow(d, wokeUp = "${d}T08:00:00", stages = lines))!!
        assertEquals(listOf(StageSegment("light", 0, 480)), h.rows.flatMap { it.segments })
        assertEquals(16, h.rows.first { it.stage == "awake" }.minutes)
    }

    @Test fun aShortStretchGoesToItsLongerNeighbourAndSameStagesJoin() {
        val s = listOf(StageSegment("deep", 0, 30), StageSegment("awake", 30, 31), StageSegment("light", 31, 40),
            StageSegment("rem", 40, 42), StageSegment("light", 42, 90), StageSegment("deep", 90, 92))
        assertEquals(listOf(StageSegment("deep", 0, 31), StageSegment("light", 31, 92)), HypnogramModel.smooth(s))
        assertEquals(listOf(StageSegment("awake", 0, 2)), HypnogramModel.smooth(listOf(StageSegment("awake", 0, 2))))
    }

    @Test fun aOneMinuteStretchIsDrawnAtLeastTheMinimumWidthAndStaysInTheRow() {
        val (x, w) = HypnogramModel.span(479, 480, 480, 300f, 6f)
        assertTrue("width $w", w >= 6f)
        assertTrue("inside: ${x + w}", x + w <= 300f)
        assertEquals(150f to 150f, HypnogramModel.span(240, 480, 480, 300f, 6f))
    }

    @Test fun hourTicksFallOnFullHoursInsideTheNight() {
        val h = HypnogramModel.of(night)!!
        assertEquals(listOf(50, 110, 170, 230, 290, 350), h.ticks.map { it.minute })
        assertEquals("01", h.ticks.first().label)
    }

    @Test fun noTimelineGivesNoHypnogram() {
        assertNull(HypnogramModel.of(night.copy(stages = null)))
    }
}
