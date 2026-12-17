package io.github.excusemi.pulsesquared.ui.sleep

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Recovery card: hidden while the watch sent nothing of it, each part with its value, the tips of the day. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class RecoveryCardUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val base = NightRow("2026-11-29", score = 74, fellAsleep = "2026-11-28T23:20:00", wokeUp = "2026-11-29T07:00:00", totalMin = 440, hr = 54, breathing = 14.2f)

    private fun show(n: NightRow, readiness: ReadinessLoad = ReadinessLoad.Done(null)) =
        rule.setContent { PulseSquaredTheme(darkTheme = false) { SleepContent(listOf(n), LocalDate.parse(n.date), readiness = { readiness }) } }

    @Test fun aNightWithoutRecoveryValuesHasNoCard() {
        show(base)
        rule.onAllNodesWithTag("sleep-recovery").assertCountEquals(0)
    }

    @Test fun theCardShowsItsValuesAndTheTipsOfToday() {
        show(base.copy(rechargeStatus = 5, ansCharge = 3.47f, ansFeedback = 4, hrv = 41, hrvBaseline = 38, sleepFeedback = 2, tipSleep = 2, tipExercise = 46, tipVitality = 28))
        rule.onNodeWithTag("sleep-recovery").assertExists()
        rule.onNodeWithText("Good").assertExists()
        rule.onNodeWithText("+3.4").assertExists()
        rule.onNodeWithText("above usual").assertExists()
        rule.onNodeWithText("41 ms").assertExists()
        rule.onNodeWithText("usual 38 ms").assertExists()
        rule.onNodeWithText("below usual").assertExists()
        // The heading says the advice is the watch's (shown in capitals).
        rule.onNodeWithText("THE WATCH'S ADVICE FOR TODAY").assertExists()
        // The tips show under Advice, no tap needed.
        rule.onNodeWithText("Go to bed a little earlier and keep regular bedtimes.").assertExists()
        rule.onNodeWithText("An excellent day for training.").assertExists()
        rule.onNodeWithText("Drink enough during the day.").assertExists()
    }

    @Test fun aTipTheWatchMarksNoneIsLeftOut() {
        show(base.copy(tipSleep = 5, tipExercise = null, tipVitality = 31))
        rule.onNodeWithTag("sleep-tip-sleep").assertExists()
        rule.onAllNodesWithTag("sleep-tip-exercise").assertCountEquals(0)
        rule.onAllNodesWithTag("sleep-tip-energy").assertCountEquals(0)
        rule.onAllNodesWithTag("sleep-ans-scale").assertCountEquals(0)
    }

    @Test fun theReadinessIsPartOfTheCardWithOneVerdict() {
        val score = io.github.excusemi.pulsesquared.insights.ReadinessResult.Score(82, 440, 450, hrDelta = 0)
        show(base.copy(rechargeStatus = 5, hrvBaseline = 38, hrv = 41), ReadinessLoad.Done(score))
        rule.onNodeWithText("Good").assertExists()
        // Both agree: the watch's verdict, no second score next to it.
        rule.onAllNodesWithText("/ 100", substring = true).assertCountEquals(0)
        rule.onNodeWithTag("sleep-readiness-why").assertExists()
    }

    @Test fun withoutTheWatchsStatusTheReadinessGivesTheVerdict() {
        val score = io.github.excusemi.pulsesquared.insights.ReadinessResult.Score(82, 440, 450, hrDelta = 0)
        show(base, ReadinessLoad.Done(score))
        rule.onNodeWithTag("sleep-recovery").assertExists()
        rule.onNodeWithText("Good").assertExists()
        rule.onNodeWithText("/ 100", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test fun whileTheReadinessIsReadTheCardSaysSo() {
        show(base, ReadinessLoad.Loading)
        rule.onNodeWithText("Reading last night…").assertExists()
    }
}
