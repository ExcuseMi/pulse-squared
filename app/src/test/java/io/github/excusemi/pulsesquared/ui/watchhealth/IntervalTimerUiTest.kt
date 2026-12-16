package io.github.excusemi.pulsesquared.ui.watchhealth

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.avmedia.gshockapi.io.HeartRateFlagsCodec
import org.avmedia.gshockapi.io.HeartRateSettingCodec
import org.avmedia.gshockapi.io.ProgramTimerCodec
import org.avmedia.gshockapi.io.RunMeasurementCodec
import org.avmedia.gshockapi.io.TrainingAlertCodec
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Interval timer group: on the Interval timer page only, with its repeat and five timers. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class IntervalTimerUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val program = ProgramTimerCodec.Setting(1, listOf(ProgramTimerCodec.Timer(10, 0, 0)) + List(4) { ProgramTimerCodec.Timer(0, 0, 0) })
    private val base = WorkoutActivityUi(
        run = RunMeasurementCodec.Setting(true, false, true, 1000, 3),
        heartRate = HeartRateSettingCodec.Setting(1, 2, 120, 150),
        heartRateFlags = HeartRateFlagsCodec.Flags(true, false, true),
        alerts = TrainingAlertCodec.Setting(300, 600, 1, 1000, 2000, 2, 50, 0, 100),
        read = true,
    )
    private val vm = mockk<WorkoutActivityViewModel>(relaxed = true)

    @Test fun showsOnTheIntervalTimerPage() {
        rule.setContent { PulseSquaredTheme { WorkoutActivityContent(base.copy(activity = WorkoutActivities.INTERVAL_TIMER, programTimer = program), {}, vm) } }
        rule.onNodeWithTag("interval-timer").assertExists()
        rule.onNodeWithText("1 time").assertExists()
        rule.onNodeWithText("10:00").assertExists()
        for (n in 1..5) rule.onNodeWithText("Timer $n").assertExists()
    }

    /** The dialog's check (a dialog with text fields does not idle under Robolectric, so it is checked as a function). */
    @Test fun theTimerDialogTakesOnlyMinutesAndSecondsUpTo59() {
        assertEquals(1 to 30, timerPick("1", "30"))
        assertEquals(0 to 0, timerPick("0", "0"))
        assertEquals(59 to 59, timerPick("59", "59"))
        assertNull(timerPick("60", "0"))
        assertNull(timerPick("1", "60"))
        assertNull(timerPick("", "5"))
        assertEquals("10:00", timerText(10, 0))
        assertEquals("0:05", timerText(0, 5))
    }

    /** Each timer is shown by its name (the watch's default while empty); "Timer N" only while the names are not read. */
    @Test fun timersAreShownByTheirNames() {
        val names = mapOf(1 to "SQUATS", 2 to "", 3 to "WORKOUT_3", 4 to "REST", 5 to "HIIT+1")
        rule.setContent { PulseSquaredTheme { WorkoutActivityContent(base.copy(activity = WorkoutActivities.INTERVAL_TIMER, programTimer = program, timerNames = names), {}, vm) } }
        rule.onNodeWithText("SQUATS").assertExists()
        rule.onNodeWithText("WORKOUT_2").assertExists()
        rule.onNodeWithText("HIIT+1").assertExists()
        rule.onNodeWithText("Timer 1").assertDoesNotExist()
    }

    /** A new name shows at once, before the watch has it. */
    @Test fun theNewNameShowsFirst() {
        val ui = base.copy(timerNames = mapOf(1 to "WORKOUT_1"), nameDrafts = mapOf(1 to "LUNGES"))
        assertEquals("LUNGES", ui.timerName(1))
        assertEquals("WORKOUT_2", base.copy(timerNames = mapOf(2 to "")).timerNameShown(2))
        assertNull(base.timerNameShown(3))
    }

    @Test fun theTimerPageHasItsNameTimeAndNoNotCheckedNote() {
        val ui = base.copy(activity = WorkoutActivities.INTERVAL_TIMER, programTimer = program, timerNames = mapOf(1 to "SQUATS"))
        rule.setContent { PulseSquaredTheme { IntervalTimerPage(ui, 1, {}, { _, _ -> }, {}) } }
        rule.onNodeWithTag("timer-name:1").assertExists()
        rule.onNodeWithTag("timer-time:1").assertExists()
        rule.onNodeWithText("Name").assertExists()
        rule.onNodeWithText("10:00").assertExists()
        rule.onNodeWithTag("timer-name-not-checked").assertDoesNotExist()
    }

    @Test fun theNamesMayBeWrittenAtNight() {
        assertEquals((1..5).map { "timer_name_$it" }.toSet(), TimerNames.QUEUE_IDS)
        org.junit.Assert.assertTrue(TimerNames.QUEUE_IDS.none { it in io.github.excusemi.pulsesquared.utils.NightGuard.GUARDED })
    }

    @Test fun notOnOtherWorkouts() {
        rule.setContent { PulseSquaredTheme { WorkoutActivityContent(base.copy(activity = 1, programTimer = program), {}, vm) } }
        rule.onNodeWithTag("interval-timer").assertDoesNotExist()
        rule.onNodeWithText("Timer 1").assertDoesNotExist()
    }
}
