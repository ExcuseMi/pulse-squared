package io.github.excusemi.pulsesquared.screenshots

import java.time.ZoneOffset
import io.github.excusemi.pulsesquared.history.WorkoutLapRow
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutSampleRow
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.ui.activities.ActivitiesContent
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutDetail
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import io.github.excusemi.pulsesquared.ui.activities.WORKOUT_HR_CHART_TAG
import io.github.excusemi.pulsesquared.ui.health.history.CHART_SHOW_ALL_TAG
import org.junit.Test

/**
 * A workout's page with its charts: a 40-minute run (heart rate and pace from the distance, a pause after 15 minutes,
 * a hole in the recording, four laps) and a bike ride (speed instead of pace).
 */
class WorkoutChartsScreenshotTest : ScreenshotTest() {
    private val start = WorkoutTestData.START

    /** A sample per 10 s; paused from 15:00 to 17:00, nothing recorded from 28:00 to 30:00. [kmh] is the speed at a second. */
    private fun samples(sport: Int, kmh: (Int) -> Double): List<WorkoutSampleRow> {
        var km = 0.0
        return (0..240).filter { it !in 168..179 }.mapIndexed { i, t ->
            val sec = t * 10
            val paused = t in 90..101
            if (!paused && t > 0) km += kmh(sec) * 10 / 3600.0
            val hr = 118 + minOf(sec, 600) / 20 + (8 * kotlin.math.sin(sec / 170.0)).toInt() + (if (sec > 2000) 12 else 0) - (if (paused) 25 else 0)
            WorkoutSampleRow(start, sport, i, elapsedSec = sec, paused = paused, hr = hr, totalDistance = km)
        }
    }

    private fun laps(sport: Int) = List(4) { WorkoutLapRow(start, sport, it, lapSec = 600, manual = it == 1, distance = 1.7, pace = 352 - it * 4, hrAvg = 140 + it * 4, hrMax = 160) }

    private val run = WorkoutRow(start, 1, "Running", totalSec = 2400, distance = 6.42, avgPace = 352, kcal = 512, hrAvg = 149, hrMax = 171, hrMin = 112, lapCount = 4, hrHighestSet = 185)
    private val runDetail = WorkoutDetail(run, laps(1), samples(1) { sec -> 10.2 + 1.2 * kotlin.math.sin(sec / 240.0) + (if (sec > 2000) 1.5 else 0.0) })
    private val bike = WorkoutRow(start, 8, "Biking", totalSec = 2400, distance = 15.8, avgSpeed = 24.9, kcal = 430, hrAvg = 138, hrMax = 162, hrMin = 104, lapCount = 4, hrHighestSet = 185)
    private val bikeDetail = WorkoutDetail(bike, laps(8), samples(8) { sec -> 25.0 + 5 * kotlin.math.sin(sec / 200.0) })

    /**
     * A walk to a shop: a sample per 2 s; the watch paused itself inside (two short wake-ups) and
     * before the stop; 684 s active of 1290 s, one lap.
     */
    private val shopWalk: WorkoutDetail = run {
        val secs = (8..175).map { it * 2 } + listOf(368, 370, 372, 524, 526) + (402..566).map { it * 2 }
        var km = 0.0
        val samples = secs.mapIndexed { i, t ->
            km += 0.0024
            WorkoutSampleRow(start, 5, i, elapsedSec = t, hr = 100 + (12 * kotlin.math.sin(t / 90.0)).toInt() + (if (t < 120) 15 - t / 8 else 0), totalDistance = km)
        } + WorkoutSampleRow(start, 5, secs.size, elapsedSec = 1290, paused = true, totalDistance = km)
        val w = WorkoutRow(start, 5, "Walking", totalSec = 684, distance = 0.81, avgPace = 844, kcal = 75, hrAvg = 104, hrMax = 129, hrMin = 83, lapCount = 1, hrHighestSet = 180)
        WorkoutDetail(w, listOf(WorkoutLapRow(start, 5, 0, lapSec = 684, manual = true, distance = 0.811, pace = 844, hrAvg = 104, hrMax = 129)), samples)
    }

    private fun ui(d: WorkoutDetail) = WorkoutsUi(workouts = listOf(d.workout), selected = d, zone = ZoneOffset.UTC)

    @Test fun runLight() = snap("workout_charts", false) { ActivitiesContent(ui(runDetail), WorkoutEvents()) }
    @Test fun runDark() = snap("workout_charts", true) { ActivitiesContent(ui(runDetail), WorkoutEvents()) }
    @Test fun pausedWalkLight() = snap("workout_charts_paused", false, before = { scrollToCharts() }) { ActivitiesContent(ui(shopWalk), WorkoutEvents()) }
    @Test fun pausedWalkDark() = snap("workout_charts_paused", true, before = { scrollToCharts() }) { ActivitiesContent(ui(shopWalk), WorkoutEvents()) }

    private fun scrollToCharts() {
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.activities_pause_bands)).performScrollTo()
    }

    /** Pinched out on the heart rate: the pace chart shows the same minutes, its labels with seconds, "Show all" under both. */
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun zoomedDutch() = snap("workout_charts_zoomed_nl", false, before = {
        pinchHeart()
        composeRule.onAllNodesWithTag(CHART_SHOW_ALL_TAG).assertCountEquals(2)
        composeRule.onNodeWithTag(WORKOUT_HR_CHART_TAG).performScrollTo()
        Unit
    }) { ActivitiesContent(ui(runDetail), WorkoutEvents()) }

    /** "Show all" under one chart shows the whole workout in both again. */
    @Test fun showAllResetsBoth() {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme { ActivitiesContent(ui(runDetail), WorkoutEvents()) } }
        pinchHeart()
        composeRule.onAllNodesWithTag(CHART_SHOW_ALL_TAG).assertCountEquals(2)
        composeRule.onAllNodesWithTag(CHART_SHOW_ALL_TAG)[1].performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag(CHART_SHOW_ALL_TAG).assertCountEquals(0)
    }

    private fun pinchHeart() {
        composeRule.onNodeWithTag(WORKOUT_HR_CHART_TAG).performScrollTo().performTouchInput {
            pinch(center - Offset(30f, 0f), center - Offset(width * 0.45f, 0f), center + Offset(30f, 0f), center + Offset(width * 0.45f, 0f), 400)
        }
        composeRule.waitForIdle()
    }

    @Test fun bikeLight() = snap("workout_charts_bike", false) { ActivitiesContent(ui(bikeDetail), WorkoutEvents()) }
}
