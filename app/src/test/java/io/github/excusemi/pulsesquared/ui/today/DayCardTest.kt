package io.github.excusemi.pulsesquared.ui.today

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsProperties
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** "Your day" on Today: the watch's categories with their times largest first, nothing for an empty day; the days of the period under Trends. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class DayCardTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val today = LocalDate.of(2026, 11, 28)
    private val day = DayActivity.of(4479, 0, 255, 709, 5443)

    private fun show(activity: DayActivity?) =
        rule.setContent { PulseSquaredTheme { androidx.compose.foundation.layout.Column { DayCard(activity) } } }

    private fun showTrend(activity: DayActivity?, days: List<DayRow> = emptyList()) =
        rule.setContent { PulseSquaredTheme { androidx.compose.foundation.layout.Column { ActivityTrendCard(activity, days, today, 7) } } }

    @Test fun thePartsShowWithTheirTimesAndRunningOfZeroIsLeftOut() {
        show(day)
        rule.onNodeWithText("YOUR DAY").assertExists()
        rule.onNodeWithText("1 h 30 m", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("today-day-part-WALK", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("1 h 14 m", useUnmergedTree = true).assertExists()
        // Cycling and other activity apart again, cycling with its note.
        rule.onNodeWithText("Cycling", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Activities as detected by the watch", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("today-day-info", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Detected by the watch from your movement. Cycling can also be a slow ride in a car or other vehicle.").assertExists()
        rule.onNodeWithText("4 m", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Other activity", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("11 m", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("active time", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("today-day-part-RUN", useUnmergedTree = true).assertDoesNotExist()
        // No slice and no line for the rest of the day.
        rule.onNodeWithText("Still", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("measured by the watch", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun screenReadersHearTheWholeDay() {
        show(day)
        rule.onNode(SemanticsMatcher("day description") { n ->
            n.config.getOrElseNullable(SemanticsProperties.ContentDescription) { null }.orEmpty().any { it.startsWith("Your day: 1 h 30 m active time. Walking 1 h 14 m, Other activity 11 m, Cycling 4 m") }
        }).assertExists()
    }

    @Test fun nothingMeasuredIsNoCard() {
        show(null)
        rule.onNodeWithTag("today-day").assertDoesNotExist()
    }

    @Test fun noActiveTimeYetIsNoCard() {
        show(DayActivity.of(0, 0, 0, 0, 0))
        rule.onNodeWithTag("today-day").assertDoesNotExist()
    }

    @Test fun theDayCardHasNoComparisonOfItsOwn() {
        show(day)
        rule.onNodeWithText("Compare").assertDoesNotExist()
        rule.onNodeWithTag("today-day-bars", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun theActivityTrendShowsTheDaysWithTheirParts() {
        showTrend(day, listOf(DayRow("2026-11-27", activeMin = 100, walkSec = 3000, runSec = 0, cycleSec = 1800, otherSec = 600)))
        rule.onNodeWithTag("today-day-bars", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("today-day-bar-legend", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Cycling", useUnmergedTree = true).assertExists()
    }

    @Test fun noActiveTimeInThePeriodIsNoTrendCard() {
        showTrend(null)
        rule.onNodeWithTag("today-trend-activity").assertDoesNotExist()
    }
}
