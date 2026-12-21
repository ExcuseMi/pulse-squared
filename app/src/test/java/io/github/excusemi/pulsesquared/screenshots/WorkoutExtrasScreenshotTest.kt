package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.ui.activities.ActivitiesContent
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutDetail
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import java.time.ZoneOffset
import org.junit.Test
import org.robolectric.annotation.Config

/** A run's summary with the extras: best pace, highest cadence, training effect, running index and rating, stride, energy sources; cardio load above 999. */
class WorkoutExtrasScreenshotTest : ScreenshotTest() {
    private val run = WorkoutRow(
        WorkoutTestData.START, 1, "Running", totalSec = 5400, distance = 15.2, avgPace = 355, kcal = 1180, hrAvg = 158, hrMax = 181, hrMin = 112,
        cadenceAvg = 172, lapCount = 15, cardioLoad = 1234, fuelCarb = 62, fuelProtein = 3, fuelFat = 35, runIndex = 52, runRating = 6,
        strideAvg = 112, loadFeedback = 5, bestPace = 318, cadenceMax = 186,
    )
    private val ui = WorkoutsUi(workouts = listOf(run), selected = WorkoutDetail(run, emptyList(), emptyList()), zone = ZoneOffset.UTC)

    private fun toExtras() {
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.workout_energy_protein)).performScrollTo()
    }

    @Test fun extrasLight() = snap("workout_extras", false, before = ::toExtras) { ActivitiesContent(ui, WorkoutEvents()) }
    @Test fun extrasDark() = snap("workout_extras", true, before = ::toExtras) { ActivitiesContent(ui, WorkoutEvents()) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun extrasDutch() =
        snap("workout_extras_nl_360", false, before = ::toExtras) { ActivitiesContent(ui, WorkoutEvents()) }
}
