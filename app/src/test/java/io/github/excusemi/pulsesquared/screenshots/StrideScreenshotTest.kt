package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.history.StrideHint
import io.github.excusemi.pulsesquared.history.StridePoint
import io.github.excusemi.pulsesquared.history.StrideUi
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.ui.activities.ActivitiesContent
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutDetail
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import io.github.excusemi.pulsesquared.ui.watchhealth.STRIDE_HINT_TAG
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutListUi
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutSettingsListContent
import java.time.ZoneOffset
import org.junit.Test
import org.robolectric.annotation.Config

/** The stride's trend and the hint to reset it on Workouts on the watch, and the hint on the newest of its runs. */
class StrideScreenshotTest : ScreenshotTest() {
    private val day = 86_400_000L
    private val start = WorkoutTestData.START
    private val strides = listOf(108, 110, 109, 112, 111, 113, 112, 114, 113, 115, 114, 116)
    private val trend = strides.mapIndexed { i, cm -> StridePoint(start - (strides.size - i) * 3 * day, cm, walking = false) } +
        listOf(StridePoint(start - 20 * day, 74, true), StridePoint(start - 8 * day, 76, true))
    private val hint = StrideHint(runs = 4, percent = 7, over = true, latestStartMs = start, latestSport = 1)
    private val stride = StrideUi(trend.sortedBy { it.startMs }, hint)

    private val settings = @Composable {
        WorkoutSettingsListContent(WorkoutListUi(activities = listOf(1, 2, 6, 14), phoneLocation = true), {}, {}, {}, stride = stride)
    }
    private val empty = @Composable {
        WorkoutSettingsListContent(WorkoutListUi(activities = listOf(1, 2, 6, 14), phoneLocation = true), {}, {}, {}, stride = StrideUi(trend.take(2)))
    }
    private val toStride: () -> Unit = { composeRule.onNodeWithTag("stride-reset").performScrollTo(); Unit }

    private val run = WorkoutRow(start, 1, "Running", totalSec = 1860, distance = 5.62, avgPace = 331, kcal = 410, hrAvg = 152, hrMax = 176, strideAvg = 116)
    private val page = @Composable {
        ActivitiesContent(WorkoutsUi(workouts = listOf(run), selected = WorkoutDetail(run, emptyList(), emptyList()), zone = ZoneOffset.UTC, strideHint = hint),
            WorkoutEvents(), onResetStride = {})
    }
    private val toHint: () -> Unit = { composeRule.onNodeWithTag(STRIDE_HINT_TAG).performScrollTo(); Unit }

    @Test fun settingsLight() = snap("stride_settings", false, before = toStride, content = settings)
    @Test fun settingsDark() = snap("stride_settings", true, before = toStride, content = settings)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun settingsDutch() = snap("stride_settings_nl_360", false, before = toStride, content = settings)
    @Test fun settingsEmpty() = snap("stride_settings_empty", false, before = toStride, content = empty)

    @Test fun workoutLight() = snap("stride_workout_hint", false, before = toHint, content = page)
    @Test fun workoutDark() = snap("stride_workout_hint", true, before = toHint, content = page)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun workoutDutch() = snap("stride_workout_hint_nl_360", false, before = toHint, content = page)
}
