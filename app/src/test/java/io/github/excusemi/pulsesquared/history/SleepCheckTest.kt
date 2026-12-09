package io.github.excusemi.pulsesquared.history

import io.github.excusemi.pulsesquared.plugins.HistoryRecords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A night's stage timeline counts as proven only when its per-stage sums fit the night's totals from the watch. */
class SleepCheckTest {
    private val d = "2026-11-20"
    private fun timeline(vararg points: Pair<String, String>) = points.joinToString("\n") { (t, s) -> "${d}T$t,$s" }

    /** light 50 + 90 + 110 = 250, deep 90, rem 60, awake 10 (one long interruption). */
    private val night = NightRow(
        d, fellAsleep = "${d}T00:10:00", wokeUp = "${d}T07:00:00", totalMin = 400, deepMin = 90, lightMin = 250, remMin = 60, awakeMin = 10,
        stages = timeline("00:10:00" to "light", "01:00:00" to "deep", "02:30:00" to "light", "04:00:00" to "rem", "05:00:00" to "awake", "05:10:00" to "light"),
    )

    /** The same timeline with totals that do not fit it: deep 30 minutes less, light 30 more. */
    private val mismatching = night.copy(deepMin = 60, lightMin = 280)

    @Test fun aTimelineThatFitsItsTotalsIsProven() {
        assertEquals(SleepCheck.Result.Match, SleepCheck.of(night))
        assertTrue(HistoryRecords.night(night)!!.stagesConfirmed)
    }

    @Test fun aMismatchingNightIsNotProvenAndGivesNoStagesToPlugins() {
        assertEquals(SleepCheck.Result.Mismatch(mapOf("deep" to 30, "light" to -30)), SleepCheck.of(mismatching))
        val r = HistoryRecords.night(mismatching)!!
        assertFalse(r.stagesConfirmed)
        assertEquals("the session itself stays", "2026-11-20T00:10", r.fellAsleep.toString())
    }

    @Test fun aMismatchingNightIsStillDrawnWithANoteAndIsLogged() {
        val h = HypnogramModel.of(mismatching)!!
        assertFalse(h.fits)
        assertTrue(HypnogramModel.of(night)!!.fits)
        assertEquals("Night 2026-11-20: stage timeline differs from the night's totals (deep +30 min, light -30 min); chart shown with a note", SleepCheck.logLine(mismatching))
        assertNull(SleepCheck.logLine(night))
    }

    @Test fun aFewMinutesOffIsStillAMatch() {
        // 10 % of a stage, at least 5 minutes: deep 99 may be 9 off its 90 timeline minutes, REM 55 5 off its 60.
        assertEquals(9, SleepCheck.tolerance(90))
        assertEquals(SleepCheck.TOLERANCE_MIN, SleepCheck.tolerance(20))
        assertEquals(SleepCheck.Result.Match, SleepCheck.of(night.copy(deepMin = 99, remMin = 55)))
        assertTrue(SleepCheck.of(night.copy(deepMin = 101)) is SleepCheck.Result.Mismatch)
    }

    @Test fun aTimelineIsDrawnFromItsNightsStartWhereverItWasStored() {
        // The stages count from the night's start: a timeline stored with another start is placed at falling asleep.
        val other = night.copy(fellAsleep = "2026-11-17T23:00:00", wokeUp = "2026-11-18T06:00:00")
        assertEquals(java.time.LocalDateTime.parse("2026-11-17T23:00"), HypnogramModel.of(other)!!.start)
        assertEquals(null, SleepCheck.logLine(other))
    }

    @Test fun aNightWithTotalsButNoTimelineSaysSoInTheLog() {
        assertEquals("Night 2026-11-20: no stage timeline stored for this night (only its totals); no stage chart", SleepCheck.logLine(night.copy(stages = null)))
    }

    @Test fun aNightADayOffItsTimelineIsStillDrawn() {
        // Times a day late (a night dated by its morning): the timeline is the same night, a day earlier.
        val late = night.copy(fellAsleep = "2026-11-21T00:10:00", wokeUp = "2026-11-21T07:00:00")
        assertEquals(SleepCheck.Result.Match, SleepCheck.of(late))
        assertEquals(410, HypnogramModel.of(late)!!.endMin)
    }

    @Test fun shortAwakeningsAreNotPartOfTheInterruptionTotal() {
        // Six awakenings of 90 s inside the last light stretch (9 min): the watch's awake total holds long interruptions only.
        val extra = (0 until 6).joinToString("") { i -> "\n${d}T06:%02d:00,awake\n${d}T06:%02d:30,light".format(i * 5, i * 5 + 1) }
        assertEquals(SleepCheck.Result.Match, SleepCheck.of(night.copy(stages = night.stages + extra, lightMin = 241)))
    }

    @Test fun withoutTotalsOrTimelineNothingIsProven() {
        val noTotals = night.copy(deepMin = null, lightMin = null, remMin = null, awakeMin = null)
        assertEquals(SleepCheck.Result.Unknown, SleepCheck.of(noTotals))
        assertFalse(HistoryRecords.night(noTotals)!!.stagesConfirmed)
        assertEquals(SleepCheck.Result.Unknown, SleepCheck.of(night.copy(stages = null)))
    }
}
