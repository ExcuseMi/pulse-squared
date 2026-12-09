package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.history.RoutePoint
import io.github.excusemi.pulsesquared.runlocation.LiveWorkout
import io.github.excusemi.pulsesquared.ui.activities.ActivitiesContent
import io.github.excusemi.pulsesquared.ui.activities.ActiveWorkoutPage
import io.github.excusemi.pulsesquared.testutil.WithWorkoutRoutes
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import java.time.ZoneOffset
import org.junit.Test

/** The live page full screen (running, paused), and Workouts with the live card of a run on the phone's GPS (the sketch stands in for the map), and the card waiting for GPS. */
class ActiveWorkoutScreenshotTest : ScreenshotTest() {
    private val start = WorkoutTestData.START
    private val points = List(80) { i ->
        val a = i / 240.0 * 2 * Math.PI
        RoutePoint(47.05 + 0.006 * kotlin.math.sin(a) + 0.001 * kotlin.math.sin(5 * a), -30.02 + 0.011 * kotlin.math.cos(a))
    }
    private val now = start + 754_000L
    private val running = LiveWorkout.Session("w1", start, meters = 2148, stretches = listOf(points), current = points.last(),
        recent = List(30) { now - 29_000L + it * 1_000L to 2.9 })
    private val older = WorkoutRow(start - 86_400_000L, 1, "Running", endMs = start - 86_400_000L + 1_500_000, totalSec = 1500, distance = 4.1, avgPace = 366, kcal = 330, hrAvg = 146, hrMax = 168)

    private fun page(s: LiveWorkout.Session, powerSaving: Boolean = false) = @androidx.compose.runtime.Composable {
        WithWorkoutRoutes {
            ActivitiesContent(WorkoutsUi(loaded = true, workouts = listOf(older), zone = ZoneOffset.UTC), WorkoutEvents(), live = s to now, powerSaving = powerSaving)
        }
    }

    @Test fun runningLight() = snap("active_workout", false, content = page(running))
    @Test fun runningDark() = snap("active_workout", true, content = page(running))
    private fun livePage(s: LiveWorkout.Session) = @androidx.compose.runtime.Composable {
        WithWorkoutRoutes {
            ActiveWorkoutPage(s, now, miles = false, onBack = {})
        }
    }

    @Test fun pageLight() = snap("active_workout_page", false, content = livePage(running))
    @Test fun pageDark() = snap("active_workout_page", true, content = livePage(running))
    @Test fun pagePausedLight() = snap("active_workout_page_paused", false, content = livePage(running.copy(paused = true, pausedAtMs = now - 60_000L)))
    @Test fun powerSavingLight() = snap("active_workout_power_saving", false, content = page(running, powerSaving = true))
    @Test fun powerSavingDark() = snap("active_workout_power_saving", true, content = page(running, powerSaving = true))
    private fun powerDialog(name: String, location: Boolean = false) {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) { androidx.compose.material3.Surface {
            page(running, powerSaving = !location)()
            if (location) io.github.excusemi.pulsesquared.ui.activities.GpsLocationDialog({}, {})
            else io.github.excusemi.pulsesquared.ui.activities.GpsPowerDialog(io.github.excusemi.pulsesquared.runlocation.GpsPower.Check(true, null, true), {}, {}, {})
        } } }
        composeRule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/$name.png")
    }
    @Test fun powerSavingDialogLight() = powerDialog("active_workout_power_saving_dialog_light")
    @Test fun locationDialogLight() = powerDialog("active_workout_location_dialog_light", location = true)
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun locationDialogDutch() = powerDialog("active_workout_location_dialog_light_nl", location = true)
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun powerSavingDialogDutch() = powerDialog("active_workout_power_saving_dialog_light_nl")
    @Test fun waitingLight() = snap("active_workout_waiting", false, content = page(LiveWorkout.Session("w1", start)))

    /** The bar over every page: running and paused, over a page of the tabs. */
    private fun banner(s: LiveWorkout.Session) = @androidx.compose.runtime.Composable {
        androidx.compose.foundation.layout.Column {
            io.github.excusemi.pulsesquared.ui.activities.ActiveWorkoutBanner(s, now, miles = false, onOpen = {})
            io.github.excusemi.pulsesquared.ui.activities.ActiveWorkoutBanner(s.copy(paused = true, pausedAtMs = now - 60_000L), now, miles = false, onOpen = {})
            io.github.excusemi.pulsesquared.ui.activities.ActiveWorkoutBanner(LiveWorkout.Session("w1", start), now, miles = false, onOpen = {})
            page(s)()
        }
    }

    @Test fun bannerLight() = snap("active_workout_banner", false, content = banner(running))
    @Test fun bannerDark() = snap("active_workout_banner", true, content = banner(running))
}
