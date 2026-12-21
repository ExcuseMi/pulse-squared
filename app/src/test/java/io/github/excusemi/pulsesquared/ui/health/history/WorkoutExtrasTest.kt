package io.github.excusemi.pulsesquared.ui.health.history

import io.github.excusemi.pulsesquared.history.WorkoutMapper
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The workout page's extras: energy sources, running index and rating, stride, training effect; and the real cardio load. */
class WorkoutExtrasTest {
    private val run = WorkoutRow(
        1, 1, "Running", totalSec = 1800, cardioLoad = 1234, fuelCarb = 34, fuelProtein = 0, fuelFat = 66,
        runIndex = 52, runRating = 6, strideAvg = 112, loadFeedback = 4,
    )

    @Test fun theExtrasAreShownWithTheirWords() {
        val lines = WorkoutText.lines(run).toMap()
        assertEquals("1234", lines["Cardio load"])
        assertEquals("High", lines["Training effect"])
        assertEquals("52 · Very good", lines["Running index"])
        assertEquals("112 cm", lines["Average stride"])
        assertEquals("34 %", lines["Energy from carbohydrate"])
        assertEquals("66 %", lines["Energy from fat"])
        assertEquals("0 %", lines["Energy from protein"])
        assertEquals("44 in", WorkoutText.lines(run, miles = true).toMap()["Average stride"])
    }

    @Test fun rowsWithoutAValueAreHidden() {
        val none = run.copy(fuelCarb = 0, fuelProtein = 0, fuelFat = 0, runIndex = null, runRating = 0, strideAvg = 0, loadFeedback = 0)
        val names = WorkoutText.lines(none).map { it.first }
        for (n in listOf("Training effect", "Running index", "Average stride", "Energy from carbohydrate", "Energy from fat", "Energy from protein")) {
            assertTrue(n, n !in names)
        }
        // An old row (before the columns): none of them either.
        assertTrue(WorkoutText.lines(WorkoutRow(1, 1, "Running", totalSec = 60)).none { it.first.startsWith("Energy from") })
        // An index without a rating is the number alone.
        assertEquals("40", WorkoutText.lines(run.copy(runIndex = 40, runRating = 0)).toMap()["Running index"])
    }

    /** The watch's summary has a best pace and a highest cadence: stored and shown with the average ones. */
    @Test fun bestPaceAndHighestCadence() {
        val s = WorkoutTestData.session().let { it.copy(summary = it.summary.copy(fastestPace = 301, cadenceMax = 188)) }
        val w = WorkoutMapper.map(s, 1L).workout
        assertEquals(301, w.bestPace)
        assertEquals(188, w.cadenceMax)
        val r = WorkoutRow(1, 1, "Running", totalSec = 1800, distance = 5.0, avgPace = 360, bestPace = 301, cadenceAvg = 170, cadenceMax = 188)
        val lines = WorkoutText.lines(r).toMap()
        assertEquals("5:01 min/km", lines["Best pace"])
        assertEquals("188 spm", lines["Highest cadence"])
        assertTrue("Best pace" in WorkoutText.more(r).map { it.first })
        // Without a distance no pace; 0 is no value.
        assertNull(WorkoutText.lines(r.copy(distance = null)).toMap()["Best pace"])
        assertNull(WorkoutText.lines(r.copy(bestPace = 0, cadenceMax = 0)).toMap()["Highest cadence"])
    }

    /** A tapped lap's other values; none without any. The cadence of the samples for the chart. */
    @Test fun lapDetailsAndCadenceChart() {
        val lap = io.github.excusemi.pulsesquared.history.WorkoutLapRow(1, 1, 0, lapSec = 300, hrMax = 165, hrMin = 140, cadence = 172, ascent = 12, descent = 0)
        assertEquals("max 165 bpm, min 140 bpm, 172 spm, ascent 12 m", WorkoutText.lapMore(lap))
        assertEquals("", WorkoutText.lapMore(io.github.excusemi.pulsesquared.history.WorkoutLapRow(1, 1, 0, lapSec = 300)))
        val samples = List(10) { io.github.excusemi.pulsesquared.history.WorkoutSampleRow(1, 1, it, elapsedSec = it * 10, cadence = if (it < 5) 160 else null) }
        val chart = io.github.excusemi.pulsesquared.history.WorkoutChartModel.of(samples)!!
        assertTrue(chart.cadence.any { it == 160f })
        assertTrue(chart.cadence.any { it == null })
    }

    @Test fun sevenRatingsAndFiveEffects() {
        assertEquals(listOf("Very low", "Low", "Fair", "Moderate", "Good", "Very good", "Elite"), (1..7).map { WorkoutText.rating(it) })
        assertNull(WorkoutText.rating(0))
        assertNull(WorkoutText.rating(8))
        assertEquals(listOf("Very low", "Low", "Medium", "High", "Very high"), (1..5).map { WorkoutText.effect(it) })
        assertNull(WorkoutText.effect(0))
    }

    /** The watch's whole number stops at 999; its float has the real load, rounded down as the whole number is. */
    @Test fun theCardioLoadAbove999IsTheRealOne() {
        assertEquals(1234, WorkoutMapper.cardioLoad(999, 1234.7))
        assertEquals(2, WorkoutMapper.cardioLoad(2, 2.9282))
        assertEquals(999, WorkoutMapper.cardioLoad(999, null))
        assertEquals(999, WorkoutMapper.cardioLoad(999, Double.NaN))
        assertNull(WorkoutMapper.cardioLoad(null, null))
        val s = WorkoutTestData.session().let { it.copy(summary = it.summary.copy(cardioLoad = 999, cardioLoadFloat = 1500.2, fuel = listOf(30, 5, 65), runningIndex = 50, runningRating = 5, strideAvg = 100, loadFeedback = 3)) }
        val w = WorkoutMapper.map(s, 1L).workout
        assertEquals(1500, w.cardioLoad)
        assertEquals(listOf(30, 5, 65), listOf(w.fuelCarb, w.fuelProtein, w.fuelFat))
        assertEquals(listOf(50, 5, 100, 3), listOf(w.runIndex, w.runRating, w.strideAvg, w.loadFeedback))
    }
}
