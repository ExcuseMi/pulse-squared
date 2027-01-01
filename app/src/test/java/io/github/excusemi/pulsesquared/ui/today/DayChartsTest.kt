package io.github.excusemi.pulsesquared.ui.today

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The day per hour: the steps chart and the heart rate sparkline, a tap that reads the hour, the screen reader text. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class DayChartsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val hours = List(24) { h ->
        when (h) {
            in 0..6 -> DayHour(h, steps = if (h == 6) 120 else null, hr = 55, hrLow = 50, hrHigh = 60, sleepMin = if (h == 6) 30 else 60)
            in 7..14 -> DayHour(h, steps = 300 + 100 * h, hr = 70 + h, hrLow = 60 + h, hrHigh = 90 + h)
            else -> DayHour(h)
        }
    }
    private val t = DayTimeline(hours, listOf(SleepSpan(0, 390)), nowMin = 14 * 60 + 30)
    private val usual = List(24) { h -> if (h in 7..22) 228f else null }

    private fun show(t: DayTimeline, usual: List<Float?>? = null, onOpenSetting: ((String) -> Unit)? = null) =
        rule.setContent { PulseSquaredTheme { Column { DayStepsChart(t, usual, true, onOpenSetting); DayHeartChart(t, true) } } }

    // The hour 12 of 24: a little left of the middle (the scale's gutter takes a little on the right).
    private fun tapNoon(tag: String) {
        rule.onNodeWithTag(tag).performTouchInput { click(Offset(width * 0.47f, centerY)) }
        rule.waitForIdle()
    }

    @Test fun untouchedTheChartsSayPerHour() {
        show(t)
        rule.onNodeWithTag("today-steps-chart").assertExists()
        rule.onNodeWithTag("today-heart-chart").assertExists()
        rule.onNodeWithTag("today-steps-hour", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("today-heart-hour", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun aTapOnTheStepsReadsTheHourAndASecondTapLetsItGo() {
        show(t, usual)
        tapNoon("today-steps-chart")
        rule.onNodeWithText("12:00 · 1,500 steps · usual 228", useUnmergedTree = true).assertExists()
        tapNoon("today-steps-chart")
        rule.onNodeWithTag("today-steps-hour", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun aTapOnTheHeartRateReadsTheHoursLowToHighWithItsMean() {
        show(t)
        tapNoon("today-heart-chart")
        rule.onNodeWithText("12:00 · 72-102 bpm, avg 82", useUnmergedTree = true).assertExists()
        tapNoon("today-heart-chart")
        rule.onNodeWithTag("today-heart-hour", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun aTapInTheFutureStaysOnTheHourOfNow() {
        show(t)
        rule.onNodeWithTag("today-steps-chart").performTouchInput { click(Offset(width - 120f, centerY)) }
        rule.waitForIdle()
        rule.onNodeWithText("14:00 · 1,700 steps", useUnmergedTree = true).assertExists()
    }

    @Test fun screenReadersHearEachChart() {
        show(t)
        fun has(text: String) = rule.onNode(SemanticsMatcher(text) { n ->
            n.config.getOrElseNullable(SemanticsProperties.ContentDescription) { null }.orEmpty().any { it == text }
        }).assertExists()
        has("Steps per hour: 10,920 steps, most in the hour from 14:00")
        has("Heart rate per hour: 50 to 104 bpm")
    }

    @Test fun withoutStepsOrHeartRateThereIsNoChart() {
        show(DayTimeline(List(24) { DayHour(it) }, emptyList(), nowMin = 600))
        rule.onNodeWithTag("today-steps-day").assertDoesNotExist()
        rule.onNodeWithTag("today-heart-day").assertDoesNotExist()
    }

    @Test fun theStepRemindersAreOneLineThatOpensTheSettingAndShowInTheirHour() {
        var opened: String? = null
        show(t.copy(reminders = listOf(9 * 60 + 5, 12 * 60 + 15)), onOpenSetting = { opened = it })
        rule.onNodeWithText("Step reminders today: 09:05, 12:15", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assert(opened == "step_reminder")
        tapNoon("today-steps-chart")
        rule.onNodeWithText("12:00 · 1,500 steps · step reminder 12:15", useUnmergedTree = true).assertExists()
    }

    @Test fun manyStepRemindersShowTheNewestThree() {
        show(t.copy(reminders = listOf(8, 9, 10, 12, 13).map { it * 60 + 10 }))
        rule.onNodeWithTag("today-steps-reminders", useUnmergedTree = true).assertTextContains("10:10", substring = true).assertTextContains("13:10", substring = true)
            .assertTextContains("+2 more", substring = true)
    }

    @Test fun withoutStepRemindersThereIsNoReminderLine() {
        show(t)
        rule.onNodeWithTag("today-steps-reminders", useUnmergedTree = true).assertDoesNotExist()
    }
}
