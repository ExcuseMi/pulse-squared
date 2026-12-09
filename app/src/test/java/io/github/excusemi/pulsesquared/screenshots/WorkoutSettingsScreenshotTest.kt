package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import io.mockk.mockk
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutActivityContent
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutActivityUi
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutListUi
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutSettingsListContent
import org.avmedia.gshockapi.io.HeartRateFlagsCodec
import org.avmedia.gshockapi.io.HeartRateSettingCodec
import org.avmedia.gshockapi.io.RunMeasurementCodec
import org.avmedia.gshockapi.io.TrainingAlertCodec
import org.junit.Test
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import org.robolectric.annotation.Config

/** Activity settings: the list of activities, one activity with everything read, and an activity the watch did not answer for. */
class WorkoutSettingsScreenshotTest : ScreenshotTest() {
    private val running = WorkoutActivityUi(
        activity = 1,
        run = RunMeasurementCodec.Setting(true, false, true, 1000, 3),
        heartRate = HeartRateSettingCodec.Setting(1, 2, 120, 150),
        heartRateFlags = HeartRateFlagsCodec.Flags(true, false, true),
        alerts = TrainingAlertCodec.Setting(300, 600, 1, 1000, 2000, 2, 50, 0, 100, timeRepeat = 3),
        message = "Auto pause saved and read back from the watch.",
    )

    @Composable private fun Activity(ui: WorkoutActivityUi) = WorkoutActivityContent(ui, {}, mockk(relaxed = true))

    @Test fun listLight() = snap("workout_settings_list", false) { WorkoutSettingsListContent(WorkoutListUi(activities = listOf(1, 2, 3, 6, 7, 8, 9, 12, 13, 14), phoneLocation = false), {}, {}, {}) }
    @Test fun listDark() = snap("workout_settings_list", true) { WorkoutSettingsListContent(WorkoutListUi(activities = listOf(1, 2, 3, 6, 7)), {}, {}, {}) }
    /** The watch also reports Biking (3) and Pool (7): hidden, never shown, only the four of the manual are offered. */
    @Test fun listHiddenCodesLight() = snap("workout_settings_list_hidden", false) { WorkoutSettingsListContent(WorkoutListUi(activities = listOf(1, 3, 2, 7, 14)), {}, {}, {}) }
    @Test fun listNoAnswerLight() = snap("workout_settings_list_no_answer", false) {
        WorkoutSettingsListContent(WorkoutListUi(message = "The watch did not answer. Connect the watch and try again."), {}, {}, {})
    }
    @Test fun listRawLight() = snap("workout_settings_list_raw", false) {
        WorkoutSettingsListContent(WorkoutListUi(message = androidx.compose.ui.res.stringResource(io.github.excusemi.pulsesquared.R.string.workoutset_list_unknown)), {}, {}, {})
    }
    @Test fun activityLight() = snap("workout_settings_activity", false) { Activity(running) }
    @Test fun activityDark() = snap("workout_settings_activity", true) { Activity(running) }
    @Test @Config(qualifiers = "+nl") fun activityDutch() = snap("workout_settings_activity_nl", false) { Activity(running) }
    /** "Use the phone's location" on while location is not allowed all the time: the row that asks for it. */
    @Test fun activityAskLocationLight() = snap("workout_settings_activity_ask_location", false) {
        WorkoutSettingsListContent(WorkoutListUi(activities = listOf(1, 2, 6, 14), phoneLocation = true), {}, {}, {}, askLocation = true)
    }
    /** Interval timer: no auto pause and no phone location, the watch drops both there; its own repeat and timers instead. */
    @Test fun activityIntervalLight() = snap("workout_settings_activity_interval", false) {
        Activity(running.copy(activity = 0x0E, message = null, programTimer = org.avmedia.gshockapi.io.ProgramTimerCodec.Setting(1,
            listOf(org.avmedia.gshockapi.io.ProgramTimerCodec.Timer(10, 0, 0)) + List(4) { org.avmedia.gshockapi.io.ProgramTimerCodec.Timer(0, 0, 0) })))
    }
    @Test fun activityNoAnswerLight() = snap("workout_settings_activity_no_answer", false) {
        Activity(WorkoutActivityUi(activity = 7, message = "The watch did not answer for this activity."))
    }

    /** The workout's screens: one row on the sport page, the list and items on their own page. */
    @Test @Config(qualifiers = "+nl") fun activityScreensRowDutch() = snap("workout_settings_activity_end_nl", false, before = {
        composeRule.onNodeWithTag("screens-row").performScrollTo(); Unit }) {
        WorkoutActivityContent(running, {}, mockk(relaxed = true), screens = { androidx.compose.material3.Text("Screens") }, screensSummary = "Tussentijd, Rondetempo, Rondetijd")
    }
}
