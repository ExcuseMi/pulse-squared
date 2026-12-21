package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChildAt
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.durationText
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The minutes editor with an hour-scale range types hours and minutes ("Sleep left": 9 h, not 540), starts at the value
 * and shows its picks and range as durations; a short range keeps the one minutes field.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MinutesDialogHoursTest {
    @get:Rule val rule = createComposeRule()

    /** As the routine page opens "Sleep left" (SLEEP_LEFT: 60..720, one value). */
    private val sleep = MinutesSpec(60..720, max = 1, quick = io.github.excusemi.pulsesquared.sleepleft.SleepLeftTrigger.PICKS)
    private var saved: List<Int>? = null
    /** As the routine page opens a calendar trigger's "Hoe lang vooraf" (0..7 days, several values). */
    private val lead = MinutesSpec(0..10080, max = 5, quick = listOf(0, 5, 10, 15, 30, 60, 120, 1440))

    private fun show(spec: MinutesSpec, value: Int) = rule.setContent {
        PulseSquaredTheme(darkTheme = false) { Surface {
            MinutesDialog("Sleep left", listOf(value), spec, label = { durationText(it) }, addTitle = "Add",
                onConfirm = { list, _ -> saved = list }, onDismiss = {})
        } }
    }

    private fun str(id: Int) = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)
    private fun other() = rule.onNodeWithTag(MinutesTags.OTHER, useUnmergedTree = true).onChildAt(0).performSemanticsAction(SemanticsActions.OnClick)

    /** One value: no Add, OK saves what the fields hold. */
    @Test fun nineHoursThroughTheHoursFieldSaves540() {
        show(sleep, 420)
        rule.onNodeWithText("Add").assertDoesNotExist()
        other()
        rule.onNodeWithTag(MinutesTags.HOURS).assertTextContains("7")
        rule.onNodeWithTag(MinutesTags.HOURS).performTextReplacement("9")
        rule.onNodeWithTag(MinutesTags.ADD).assertDoesNotExist()
        rule.onNodeWithTag(MinutesTags.VALUE + 540).assertExists()
        rule.onNodeWithText(str(R.string.ok)).performClick()
        assertEquals(listOf(540), saved)
    }

    /** Done on the keyboard saves as OK does. */
    @Test fun hoursAndMinutesThenDone() {
        show(sleep, 420)
        other()
        rule.onNodeWithTag(MinutesTags.HOURS).performTextReplacement("6")
        rule.onNodeWithTag(MinutesTags.HOUR_MINUTES).performTextReplacement("45")
        rule.onNodeWithTag(MinutesTags.HOUR_MINUTES).performImeAction()
        assertEquals(listOf(405), saved)
    }

    @Test fun aQuickPickIsTheValue() {
        show(sleep, 420)
        rule.onNodeWithTag(MinutesTags.QUICK + 540, useUnmergedTree = true).onChildAt(0).performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText(str(R.string.ok)).performClick()
        assertEquals(listOf(540), saved)
    }

    /** The routine dialog: whole hours 5 to 10 h and Other; the While row (no free entry) keeps half hours. */
    @Test fun sleepLeftPickLists() {
        assertEquals(listOf(300, 360, 420, 480, 540, 600), io.github.excusemi.pulsesquared.sleepleft.SleepLeftTrigger.PICKS)
        assertEquals((240..600 step 30).toList(), io.github.excusemi.pulsesquared.sleepleft.SleepLeftTrigger.CHOICES)
        show(sleep, 420)
        listOf("5 h", "6 h", "7 h", "8 h", "9 h", "10 h").forEach { org.junit.Assert.assertTrue(it, rule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty()) }
        rule.onNodeWithText("7 h 30 min").assertDoesNotExist()
        rule.onNodeWithTag(MinutesTags.OTHER).assertExists()
    }

    @Test fun outsideTheRangeTurnsOkOff() {
        show(sleep, 420)
        other()
        rule.onNodeWithTag(MinutesTags.HOURS).performTextReplacement("13")
        rule.onNodeWithText(str(R.string.ok)).assertIsNotEnabled()
        rule.onNodeWithTag(MinutesTags.RANGE).assertTextEquals("1 h to 12 h")
        rule.onNodeWithText(str(R.string.ok)).performClick()
        assertEquals(null, saved)
    }

    /** TalkBack reads the range with the field, and what is wrong once it is wrong. */
    @Test fun theFieldCarriesTheRangeAndTheError() {
        show(sleep, 420)
        other()
        rule.onNodeWithTag(MinutesTags.HOURS).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "1 h to 12 h"))
        rule.onNodeWithTag(MinutesTags.HOURS).performTextReplacement("13")
        rule.onNodeWithTag(MinutesTags.HOURS).assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "1 h to 12 h"))
    }

    /** One value, the fields emptied: OK is off, the old value is not saved behind the person's back. */
    @Test fun emptiedFieldsTurnOkOff() {
        show(sleep, 420)
        other()
        rule.onNodeWithTag(MinutesTags.HOURS).performTextReplacement("")
        rule.onNodeWithText(str(R.string.ok)).assertIsNotEnabled()
        rule.onNodeWithText(str(R.string.ok)).performClick()
        assertEquals(null, saved)
    }

    private fun showLead(values: List<Int>, spec: MinutesSpec = lead) = rule.setContent { PulseSquaredTheme(darkTheme = false) { Surface {
        MinutesDialog("Before", values, spec, label = { durationText(it) }, addTitle = "Add", onConfirm = { list, _ -> saved = list }, onDismiss = {})
    } } }

    /** Several values, a wrong value typed: OK is off and the field says why, nothing is dropped silently. */
    @Test fun severalValuesWithAWrongTypedValueTurnOkOff() {
        showLead(listOf(10))
        other()
        rule.onNodeWithTag(MinutesTags.HOUR_MINUTES).performTextReplacement("75")
        rule.onNodeWithText(str(R.string.ok)).assertIsNotEnabled()
        rule.onNodeWithTag(MinutesTags.RANGE).assertTextEquals("Minutes 0 to 59")
        rule.onNodeWithTag(MinutesTags.HOUR_MINUTES).assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "Minutes 0 to 59"))
    }

    /** Beside a days field, hours past 23 are wrong even with no days typed, and the error says so. */
    @Test fun hoursPast23BesideDaysAreWrong() {
        showLead(listOf(10))
        other()
        rule.onNodeWithTag(MinutesTags.HOURS).performTextReplacement("24")
        rule.onNodeWithTag(MinutesTags.ADD).assertIsNotEnabled()
        rule.onNodeWithText(str(R.string.ok)).assertIsNotEnabled()
        rule.onNodeWithTag(MinutesTags.RANGE).assertTextEquals("Hours 0 to 23")
    }

    /** One below the most: OK adds the typed value as the last one. */
    @Test fun oneBelowMaxTakesTheTypedValue() {
        showLead(listOf(5, 10, 15, 30))
        other()
        rule.onNodeWithTag(MinutesTags.HOURS).performTextReplacement("3")
        rule.onNodeWithText(str(R.string.ok)).performClick()
        assertEquals(listOf(180, 30, 15, 10, 5), saved)
    }

    /** A typed value already in the list: kept once. */
    @Test fun aTypedDuplicateIsKeptOnce() {
        showLead(listOf(10, 60))
        other()
        rule.onNodeWithTag(MinutesTags.HOURS).performTextReplacement("1")
        rule.onNodeWithText(str(R.string.ok)).performClick()
        assertEquals(listOf(60, 10), saved)
    }

    /** One value in a range of days: the fields start at it, 1 day 3 h. */
    @Test fun prefillWithDays() {
        showLead(listOf(1440 + 180), MinutesSpec(0..10080, max = 1))
        rule.onNodeWithText("1 day 3 h").assertExists()
        other()
        rule.onNodeWithTag(MinutesTags.DAYS).assertTextContains("1")
        rule.onNodeWithTag(MinutesTags.HOURS).assertTextContains("3")
        rule.onNodeWithText(str(R.string.ok)).performClick()
        assertEquals(listOf(1440 + 180), saved)
    }

    /** Durations of a day or more read as days, in the app's one duration text (also the routine's sentence). */
    @Test fun durationsInDays() {
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        assertEquals("1 day", durationText(res, 1440))
        assertEquals("2 days", durationText(res, 2880))
        assertEquals("1 day 3 h", durationText(res, 1440 + 180))
        assertEquals("23 h 30 min", durationText(res, 1410))
        assertEquals("2 days", io.github.excusemi.pulsesquared.ui.routine.RoutineSay(res).duration(2880))
    }

    @Test @Config(qualifiers = "nl") fun durationsInDaysDutch() {
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        assertEquals("1 dag", durationText(res, 1440))
        assertEquals("2 dagen 1 u", durationText(res, 2940))
    }

    /** "Hoe lang vooraf" (calendar lead, several values): 20 typed and OK keeps it, no Add needed. */
    @Test fun leadTypedTwentyKeptOnOk() {
        rule.setContent { PulseSquaredTheme(darkTheme = false) { Surface {
            MinutesDialog("Before", listOf(10), lead, label = { durationText(it) }, addTitle = "Add",
                onConfirm = { list, _ -> saved = list }, onDismiss = {})
        } } }
        other()
        rule.onNodeWithTag(MinutesTags.HOUR_MINUTES).performTextReplacement("20")
        rule.onNodeWithText(str(R.string.ok)).performClick()
        assertEquals(listOf(20, 10), saved)
    }

    /** A range of days: 2 days typed in the days field is 2880, the range and picks read as days. */
    @Test fun twoDaysBeforeThroughTheDaysField() {
        rule.setContent { PulseSquaredTheme(darkTheme = false) { Surface {
            MinutesDialog("Before", listOf(10), lead, label = { durationText(it) }, addTitle = "Add",
                onConfirm = { list, _ -> saved = list }, onDismiss = {})
        } } }
        rule.onNodeWithText("1 day").assertExists()
        other()
        rule.onNodeWithTag(MinutesTags.RANGE).assertTextEquals("0 min to 7 days")
        rule.onNodeWithTag(MinutesTags.DAYS).performTextReplacement("2")
        rule.onNodeWithTag(MinutesTags.ADD).performClick()
        rule.onNodeWithText(str(R.string.ok)).performClick()
        assertEquals(listOf(2880, 10), saved)
    }

    /** Several values keep Add; OK also takes a typed value that was not added, so nothing typed is lost. */
    @Test fun severalValuesTakeATypedValueOnOk() {
        rule.setContent { PulseSquaredTheme(darkTheme = false) { Surface {
            MinutesDialog("Before", listOf(10), MinutesSpec(0..10080, max = 5, quick = listOf(0, 5, 10, 60)), label = { durationText(it) }, addTitle = "Add",
                onConfirm = { list, _ -> saved = list }, onDismiss = {})
        } } }
        other()
        rule.onNodeWithTag(MinutesTags.ADD).assertExists()
        rule.onNodeWithTag(MinutesTags.HOURS).performTextReplacement("2")
        rule.onNodeWithText(str(R.string.ok)).performClick()
        assertEquals(listOf(120, 10), saved)
    }

    @Test fun aShortRangeKeepsTheMinutesField() {
        show(MinutesSpec(0..60, max = 1, quick = listOf(5, 10, 15)), 10)
        other()
        rule.onNodeWithTag(MinutesTags.FIELD).assertExists()
        rule.onNodeWithTag(MinutesTags.HOURS).assertDoesNotExist()
        rule.onNodeWithTag(MinutesTags.FIELD).performTextReplacement("25")
        rule.onNodeWithText(str(R.string.ok)).performClick()
        assertEquals(listOf(25), saved)
    }

    @Test @Config(qualifiers = "nl") fun dutchWords() {
        show(sleep, 420)
        rule.onNodeWithText("9 u").assertExists()
        rule.onNodeWithText("10 u").assertExists()
        other()
        rule.onNodeWithText("Uren").assertExists()
        rule.onNodeWithText("Minuten").assertExists()
        rule.onNodeWithText("u").assertExists()
        rule.onNodeWithText("1 u tot 12 u").assertExists()
        assertEquals("Tot je wekker (of je gewone wektijd als er geen wekker aan staat).", str(R.string.rt_p_sleep_left_help))
        // "Slaap over" says what it counts to.
        assertEquals("er minder dan {minutes} slaap over is tot je wekker", str(R.string.rt_t_sleep_left_s))
        assertEquals("Minder dan 9 u slaap over tot je wekker",
            androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(R.string.rules_s_sleep_left, "9 u"))
    }

    @Test @Config(qualifiers = "en") fun englishWords() {
        show(sleep, 420)
        rule.onNodeWithText("9 h").assertExists()
        rule.onNodeWithText("10 h").assertExists()
        other()
        rule.onNodeWithText("Hours").assertExists()
        rule.onNodeWithText("Minutes").assertExists()
        rule.onNodeWithText("h").assertExists()
        rule.onNodeWithText("1 h to 12 h").assertExists()
        assertEquals("there is less than {minutes} of sleep left before your alarm", str(R.string.rt_t_sleep_left_s))
        assertEquals("Less than 9 h of sleep left before your alarm",
            androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(R.string.rules_s_sleep_left, "9 h"))
    }
}
