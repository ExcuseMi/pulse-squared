package io.github.excusemi.pulsesquared.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class SleepVsUsualTest {
    private val day = LocalDate.of(2026, 3, 10)
    private fun n(back: Long, min: Int?, score: Int? = null) = NightRow(day.minusDays(back).toString(), score = score, totalMin = min)
    private fun before(count: Int, min: Int = 400, score: Int? = 75) = (1..count.toLong()).map { n(it, min, score) }

    @Test fun tooFewNightsSayNothing() {
        assertNull(SleepVsUsual.of(before(4) + n(0, 460, 85), n(0, 460, 85)))
        assertEquals(400, SleepVsUsual.of(before(5) + n(0, 460, 85), n(0, 460, 85))?.usualMinutes)
    }

    @Test fun moreSleepAndHigherScoreIsBetter() {
        val v = SleepVsUsual.of(before(9), n(0, 445, 84))!!
        assertEquals(45, v.sleepDifference)
        assertEquals(9, v.scoreDifference)
        assertEquals(SleepVsUsual.Way.BETTER, v.way)
    }

    @Test fun closeValuesAreAsUsualAndOneDownIsWorse() {
        assertEquals(SleepVsUsual.Way.USUAL, SleepVsUsual.of(before(9), n(0, 410, 78))!!.way)
        assertEquals(SleepVsUsual.Way.WORSE, SleepVsUsual.of(before(9), n(0, 405, 60))!!.way)
        assertEquals(SleepVsUsual.Way.MIXED, SleepVsUsual.of(before(9), n(0, 460, 60))!!.way)
    }

    @Test fun withoutScoresOnlyTheSleepCounts() {
        val v = SleepVsUsual.of(before(9, score = null), n(0, 340, 70))!!
        assertNull(v.usualScore)
        assertEquals(SleepVsUsual.Way.WORSE, v.way)
    }

    @Test fun onlyRecentEarlierNightsCountUpToFourteen() {
        val old = (30..40L).map { n(it, 600, 90) }
        assertNull(SleepVsUsual.of(old + n(1, 400), n(0, 400)))
        val many = (1..20L).map { n(it, if (it <= 14) 400 else 600) }
        assertEquals(400, SleepVsUsual.of(many, n(0, 400))!!.usualMinutes)
        // A later night is not part of the usual of an earlier one.
        assertNull(SleepVsUsual.of((1..3L).map { n(-it, 400) } + before(3), n(0, 400)))
    }
}
