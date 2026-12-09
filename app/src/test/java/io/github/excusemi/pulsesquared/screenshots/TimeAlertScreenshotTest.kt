package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutActivityContent
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutActivityUi
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutActivityViewModel
import io.github.excusemi.pulsesquared.ui.watchhealth.intervalPick
import io.github.excusemi.pulsesquared.ui.watchhealth.timeIntervalsShown
import io.mockk.mockk
import org.avmedia.gshockapi.io.HeartRateFlagsCodec
import org.avmedia.gshockapi.io.HeartRateSettingCodec
import org.avmedia.gshockapi.io.RunMeasurementCodec
import org.avmedia.gshockapi.io.TrainingAlertCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.ui.test.onNodeWithText
import org.robolectric.annotation.Config

/**
 * Running's time alert as a GBX-H5600 holds it (0x55 `01 3C 00 1E 00`): once, the first interval 1 h, the second 30 min.
 * The sport page says it in one row (once, every 1 h, then 30 min); its page has the repeat and, while the alert is on,
 * the two intervals.
 */
class TimeAlertScreenshotTest : ScreenshotTest() {
    private val alerts = TrainingAlertCodec.Setting(60, 30, 0, 0, 0, 0, 0, 0, 0, timeRepeat = 1)
    private val ui = WorkoutActivityUi(
        activity = 1,
        run = RunMeasurementCodec.Setting(true, true, false, 10, 0, true),
        heartRate = HeartRateSettingCodec.Setting(1, 2, 120, 150),
        heartRateFlags = HeartRateFlagsCodec.Flags(false, false, true),
        alerts = alerts,
        read = true,
    )
    private val vm = mockk<WorkoutActivityViewModel>(relaxed = true)
    private fun page(u: WorkoutActivityUi = ui) = @androidx.compose.runtime.Composable { WorkoutActivityContent(u, {}, vm, startPicker = "timepage") }
    private fun screen(name: String) { composeRule.waitForIdle(); com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/$name.png") }

    @Test fun alertRowLight() = snap("time_alert_row", false, before = { composeRule.onNodeWithTag("time-alert").performScrollTo(); Unit }) { WorkoutActivityContent(ui, {}, vm) }
    @Test fun alertLight() { composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme { page()() } }; screen("time_alert_light") }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun alertDutch() { composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme { page()() } }; screen("time_alert_nl_360_light") }

    @Test fun theIntervalsShowOnlyWhileTheAlertIsOn() {
        composeRule.setContent { page(ui.copy(alerts = alerts.copy(timeRepeat = 0)))() }
        composeRule.onNodeWithTag("time-interval:1").assertDoesNotExist()
        composeRule.onNodeWithTag("time-interval:2").assertDoesNotExist()
        assertFalse(timeIntervalsShown(alerts.copy(timeRepeat = 0)))
        assertTrue(timeIntervalsShown(alerts.copy(timeRepeat = TrainingAlertCodec.NO_LIMIT)))
        // A watch that holds 0 minutes (the alert was off) still shows the rows, as "Not set".
        assertTrue(timeIntervalsShown(alerts.copy(time1 = 0, time2 = 0)))
    }

    @Test fun theRowsShowHoursAndMinutes() {
        composeRule.setContent { page(ui.copy(alerts = alerts.copy(time1 = 90, time2 = 0)))() }
        composeRule.onNodeWithTag("time-interval:1", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(str(R.string.workoutset_hours_minutes, 1, 30)).assertExists()
        composeRule.onNodeWithText(str(R.string.workoutset_interval_not_set)).assertExists()
    }

    /** The dialog's check (a dialog with text fields does not idle under Robolectric, so it is checked as a function). */
    @Test fun theDialogTakesUpTo8Hours59Minutes() {
        assertEquals(60, intervalPick("1", "0"))
        assertEquals(30, intervalPick("0", "30"))
        assertEquals(539, intervalPick("8", "59"))
        assertNull(intervalPick("0", "0"))
        assertNull(intervalPick("9", "0"))
        assertNull(intervalPick("1", "60"))
        assertNull(intervalPick("", "5"))
    }

}
