package io.github.excusemi.pulsesquared.ui.sleep

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.SampleNight
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Last night card names its numbers: time asleep, the night's span with its length, the watch's averages. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class SleepCardUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(n: NightRow, slots: List<HrSlotRow> = emptyList()) = rule.setContent {
        PulseSquaredTheme(darkTheme = false) { SleepContent(listOf(n), LocalDate.parse(n.date), heartRate = { slots }) }
    }

    /** The tag's text with the clock times in 24 hours (the test device may use 12). */
    private fun text(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text]
        .joinToString { it.text }.replace(Regex("(\\d{1,2}):(\\d{2})([\\s\\u202f]?[AP]M)?")) { m ->
            val h = m.groupValues[1].toInt() % 12 + if (m.groupValues[3].trim() == "PM") 12 else 0
            "%02d:%s".format(if (m.groupValues[3].isEmpty()) m.groupValues[1].toInt() else h, m.groupValues[2])
        }

    @Test fun theCardNamesItsNumbers() {
        show(SampleNight.night)
        rule.onNodeWithText("asleep").assertExists()
        assertEquals("Night 01:41 to 07:29 (5 h 48)", text("sleep-span"))
        rule.onNodeWithText("Average breathing").assertExists()
        rule.onNodeWithText("Average heart rate").assertExists()
    }

    @Test fun theHeartRateAverageSitsInTheChartsLabel() {
        val n = SampleNight.night
        val slots = (30 until 340 step 2).map { m -> HrSlotRow(n.date, 1 * 60 + 41 + m, 60) }
        show(n, slots)
        rule.onNodeWithText("Average 57").assertExists()
        assertEquals("not twice", 0, rule.onAllNodesWithText("Average heart rate").fetchSemanticsNodes().size)
    }
    @Test fun anOlderNightIsSaidSoAndNamedByItsDate() {
        val n = NightRow("2026-11-26", score = 63, fellAsleep = "2026-11-26T04:31:00", wokeUp = "2026-11-26T08:15:00", totalMin = 251)
        rule.setContent { PulseSquaredTheme(darkTheme = false) { SleepContent(listOf(n), LocalDate.of(2026, 11, 29), now = LocalDate.of(2026, 11, 29).atTime(20, 0)) } }
        rule.onNodeWithText("No night from the watch since Wed, Nov 25").assertExists()
        assertEquals("not as last night", 0, rule.onAllNodesWithText("LAST NIGHT").fetchSemanticsNodes().size)
        rule.onNodeWithTag("sleep-advice").assertDoesNotExist()
        rule.onNodeWithTag("compare-2026-11-26").performScrollTo().performClick()
        rule.onNodeWithText("WED, NOV 25, PICKED FROM HISTORY").assertExists()
        rule.onNodeWithText("Close").performScrollTo().performClick()
        rule.onNodeWithTag("sleep-picked").assertDoesNotExist()
    }

    @Test fun lastNightHasNoSuchLine() {
        show(SampleNight.night)
        rule.onNodeWithText("LAST NIGHT").assertExists()
        rule.onNodeWithTag("sleep-no-night-since").assertDoesNotExist()
    }
    @Test fun aPickedNightIsNamedSoWithTheWayBack() {
        val last = NightRow("2026-11-29", score = 70, fellAsleep = "2026-11-28T23:10:00", wokeUp = "2026-11-29T07:05:00", totalMin = 455)
        val wed = NightRow("2026-11-26", score = 63, fellAsleep = "2026-11-26T04:31:00", wokeUp = "2026-11-26T08:15:00", totalMin = 251)
        rule.setContent { PulseSquaredTheme(darkTheme = false) { SleepContent(listOf(last, wed), LocalDate.of(2026, 11, 29)) } }
        rule.onNodeWithText("LAST NIGHT").assertExists()
        rule.onNodeWithTag("sleep-picked").assertDoesNotExist()
        rule.onNodeWithTag("compare-2026-11-26").performScrollTo().performClick()
        rule.onNodeWithText("WED, NOV 25, PICKED FROM HISTORY").assertExists()
        rule.onNodeWithTag("compare-2026-11-26").assertIsSelected()
        rule.onNodeWithText("Back to last night").performScrollTo().performClick()
        rule.onNodeWithTag("sleep-picked").assertDoesNotExist()
        rule.onNodeWithText("LAST NIGHT").assertExists()
    }

    @Test fun withoutLastNightTheWayBackIsToTheNewest() {
        val fri = NightRow("2026-11-28", fellAsleep = "2026-11-28T02:47:00", wokeUp = "2026-11-28T07:12:00", totalMin = 251)
        val wed = NightRow("2026-11-26", fellAsleep = "2026-11-26T04:31:00", wokeUp = "2026-11-26T08:15:00", totalMin = 300)
        rule.setContent { PulseSquaredTheme(darkTheme = false) { SleepContent(listOf(fri, wed), LocalDate.of(2026, 11, 29), now = LocalDate.of(2026, 11, 29).atTime(20, 0)) } }
        rule.onNodeWithText("No night from the watch since Fri, Nov 27").assertExists()
        rule.onNodeWithTag("compare-2026-11-26").performScrollTo().performClick()
        rule.onNodeWithText("Close").assertExists()
    }
}
