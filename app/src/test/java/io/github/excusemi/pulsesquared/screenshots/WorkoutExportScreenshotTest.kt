package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.history.RoutePointRow
import io.github.excusemi.pulsesquared.history.WorkoutLapRow
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.ui.activities.ActivitiesContent
import io.github.excusemi.pulsesquared.ui.activities.WORKOUT_SHARE_TAG
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutDetail
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutRoutes
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import java.time.ZoneOffset
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * A run's page with the Share mark in the top bar, the sheet it opens (Strava, Garmin Connect, then the formats; GPX
 * offered: the run has a route) and the line after a save for Strava. The Dutch 360 dp page starts at the top: its
 * heading's time, distance and heart rate on a narrow phone.
 */
class WorkoutExportScreenshotTest : ScreenshotTest() {
    private val start = WorkoutTestData.START
    private val run = WorkoutRow(start, 1, "Running", endMs = start + 5_430_000, totalSec = 5400, distance = 15.2, avgPace = 355, kcal = 1180,
        hrAvg = 158, hrMax = 181, hrMin = 112, cadenceAvg = 172, lapCount = 2)
    private val laps = listOf(
        WorkoutLapRow(start, 1, 0, lapSec = 2700, distance = 7.6, pace = 355, hrAvg = 152),
        WorkoutLapRow(start, 1, 1, lapSec = 2700, distance = 7.6, pace = 355, hrAvg = 164),
    )
    private val route = WorkoutRoutes.view("w1", run, List(200) { i ->
        RoutePointRow(start + i * 27_000L, start, 47.05 + 0.0004 * i, -30.02 + 0.0002 * i, 5f)
    }, emptyList())
    private val ui = WorkoutsUi(workouts = listOf(run), selected = WorkoutDetail(run, laps, emptyList(), route), zone = ZoneOffset.UTC)

    private fun share() { composeRule.onNodeWithTag(WORKOUT_SHARE_TAG).performClick(); composeRule.waitForIdle() }
    private fun screen(name: String) {
        composeRule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/$name.png")
    }
    private val saved = ui.copy(uploadNote = io.github.excusemi.pulsesquared.ui.health.history.UploadNote(io.github.excusemi.pulsesquared.history.UploadSite.STRAVA, 1,
        "Download/Pulse Squared/Strava 2026-12-06 1430"))

    @Test fun shareSheet() { composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme { androidx.compose.material3.Surface { ActivitiesContent(ui, WorkoutEvents()) } } }; share(); screen("workout_share_light") }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun shareSheetDutchNarrow() {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme { androidx.compose.material3.Surface { ActivitiesContent(ui, WorkoutEvents()) } } }; share(); screen("workout_share_nl_360_light")
    }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun headingDutchNarrow() =
        snap("workout_export_top_nl_360", false) { ActivitiesContent(ui, WorkoutEvents()) }
    @Test @Config(qualifiers = "+nl") fun savedLineDutch() = snap("workout_saved_line_nl", false) { ActivitiesContent(saved, WorkoutEvents()) }
    @Test fun savedLine() = snap("workout_saved_line", false) { ActivitiesContent(saved, WorkoutEvents()) }

    /** Twelve laps: six shown, then All 12 laps, which shows the rest on the page. */
    @Test fun lapsCappedAtSix() {
        val many = List(12) { WorkoutLapRow(start, 1, it, lapSec = 450, distance = 1.27, pace = 355, hrAvg = 150 + it) }
        composeRule.setContent { ActivitiesContent(ui.copy(selected = WorkoutDetail(run, many, emptyList(), route)), WorkoutEvents()) }
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.activities.WORKOUT_ALL_LAPS_TAG).performScrollTo()
        composeRule.onAllNodesWithText("12", substring = false).assertCountEquals(0)
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.activities.WORKOUT_ALL_LAPS_TAG).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("12").performScrollTo().assertExists()
        composeRule.onAllNodesWithTag(io.github.excusemi.pulsesquared.ui.activities.WORKOUT_ALL_LAPS_TAG).assertCountEquals(0)
    }
}
