package io.github.excusemi.pulsesquared.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * A made-up night: fell asleep 01:41, woke up 07:29 (5 h 48 in bed), deep 64, light 177, REM 73, awake 15 (the
 * watch's total), 5 h 14 of sleep, score 58. The timeline starts at falling asleep (the stages count from the night's
 * start) and holds 34 awake minutes: two of 8 minutes and six of 3, more than the watch's total.
 */
internal object SampleNight {
    const val d = "2026-03-12"
    val start = LocalDateTime.parse("${d}T01:41:00")

    /** Stage and minutes, from 01:41 on. */
    val parts = listOf(
        "light" to 26, "awake" to 3, "deep" to 34, "light" to 38, "awake" to 3, "rem" to 18, "awake" to 8,
        "light" to 36, "awake" to 3, "deep" to 30, "awake" to 3, "light" to 28, "rem" to 27, "awake" to 3, "light" to 22, "awake" to 3,
        "rem" to 28, "awake" to 8, "light" to 27,
    )

    val stages = parts.runningFold(0) { m, p -> m + p.second }.zip(parts).joinToString("\n") { (m, p) -> "${start.plusMinutes(m.toLong())},${p.first}" }

    val night = NightRow(d, score = 58, fellAsleep = "${d}T01:41", wokeUp = "${d}T07:29", totalMin = 314,
        deepMin = 64, lightMin = 177, remMin = 73, awakeMin = 15, hr = 57, breathing = 13.8f, stages = stages)
}

/** The sample night through the check, the hypnogram and the mapper. */
class SampleNightTest {
    private val d = SampleNight.d
    private val start = SampleNight.start
    private val parts = SampleNight.parts
    private val stages = SampleNight.stages
    private val night = SampleNight.night

    @Test fun theNightMatchesItsTotalsAndShowsTheChart() {
        assertEquals(SleepCheck.Result.Match, SleepCheck.of(night))
        val h = HypnogramModel.of(night)!!
        assertTrue(h.fits)
        assertEquals("from falling asleep to waking up", 348, h.endMin)
        assertEquals(LocalDateTime.parse("${d}T01:41"), h.start)
        assertEquals("awake: every wake, not only the watch's 15 of longer ones", mapOf("awake" to 34, "light" to 177, "deep" to 64, "rem" to 73), h.rows.associate { it.stage to it.minutes })
        assertEquals(mapOf("awake" to 34, "light" to 177, "deep" to 64, "rem" to 73), h.rows.associate { it.stage to it.segmentMinutes })
        assertEquals(null, SleepCheck.logLine(night))
    }

    @Test fun aRoundedTimelineStillShowsTheChart() {
        // Each stage a couple of minutes off the totals (the watch rounds and smooths): still the night, still drawn.
        val off = night.copy(deepMin = 67, lightMin = 173, remMin = 76)
        assertEquals(SleepCheck.Result.Match, SleepCheck.of(off))
        assertNotNull(HypnogramModel.of(off))
    }

    private val watchStages = parts.runningFold(0) { m, p -> m + p.second }.zip(parts)
        .map { (m, p) -> org.avmedia.gshockapi.model.SleepStage(start.plusMinutes(m.toLong()), p.first) }
    private val watchNight = HistoryTestData.night(java.time.LocalDate.parse(d), score = 58, total = 314).copy(
        fellAsleep = LocalDateTime.parse("${d}T01:41"), wokeUp = LocalDateTime.parse("${d}T07:29"),
        deepMinutes = 64, lightMinutes = 177, remMinutes = 73, awakeMinutes = 15)

    private fun transfer(night: org.avmedia.gshockapi.model.SleepNight?, nights: List<org.avmedia.gshockapi.model.SleepNight>) =
        HistoryTestData.transfer().let { t ->
            t.copy(h5600 = t.h5600!!.copy(sleep = org.avmedia.gshockapi.model.SleepData(night, nights, watchStages, start)))
        }

    @Test fun storedFromTheWatchTheTimelineLandsOnItsNight() {
        val b = HistoryMapper.map(transfer(watchNight, listOf(watchNight)))
        val n = b.nights.single()
        assertEquals(parts.size, n.stages!!.lines().size)
        assertNotNull(HypnogramModel.of(n))
    }

    @Test fun aTimelineReadWithoutItsNightIsKeptForThatNight() {
        // The read holds yesterday's record only: the timeline is not put on it, it waits under its own date for the totals.
        val yesterday = watchNight.copy(date = java.time.LocalDate.parse("2026-03-11"), fellAsleep = LocalDateTime.parse("2026-03-11T00:30"),
            wokeUp = LocalDateTime.parse("2026-03-11T07:00"))
        val b = HistoryMapper.map(transfer(yesterday, listOf(yesterday)))
        assertEquals(null, b.nights.single { it.date == "2026-03-11" }.stages)
        val waiting = b.nights.single { it.date == d }
        assertEquals(parts.size, waiting.stages!!.lines().size)
        // The next read brings the totals: together they make the night with its chart.
        val totals = HistoryMapper.map(transfer(watchNight, listOf(watchNight)).let { t ->
            t.copy(h5600 = t.h5600!!.copy(sleep = t.h5600!!.sleep!!.copy(stages = emptyList(), stagesStart = null)))
        }).nights.single()
        val stored = totals.over(waiting)
        assertEquals(SleepCheck.Result.Match, SleepCheck.of(stored))
        assertNotNull(HypnogramModel.of(stored))
    }

    @Test fun aTimelineWithNoNightAtAllIsKept() {
        val b = HistoryMapper.map(transfer(null, emptyList()))
        assertEquals(d, b.nights.single().date)
    }
}
