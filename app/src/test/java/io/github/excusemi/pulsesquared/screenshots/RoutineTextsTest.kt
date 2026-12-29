package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.material3.Text
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.assertIsNotEnabled
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.conditions.rowSentence
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingTimeRow
import io.github.excusemi.pulsesquared.ui.design.TIME_DIALOG_TITLE_TAG
import io.github.excusemi.pulsesquared.ui.routine.ParamPicker
import io.github.excusemi.pulsesquared.ui.routine.ROUTINE_HELP_TAG
import io.github.excusemi.pulsesquared.ui.routine.ROUTINE_PICKER_DONE
import io.github.excusemi.pulsesquared.ui.routine.ROUTINE_PICKER_QUICK
import io.github.excusemi.pulsesquared.ui.routine.ROUTINE_TRIGGER_ABOUT_TAG
import io.github.excusemi.pulsesquared.ui.routine.RoutineFixtures
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageContent
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageUi
import io.github.excusemi.pulsesquared.ui.routine.RoutineSay
import io.github.excusemi.pulsesquared.ui.routines.SettingValueRow
import io.github.excusemi.pulsesquared.ui.routines.TIMER_ROW_TAG
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Audit 12-18 (routine texts and pickers), in Dutch as the owner reads it: no "Niet" before a phrase, the sun named in
 * day and night, an all-day event's 00:00, a calendar lead at the start or "vooraf", the skip words' comma, how often
 * a health signal fires, how long "later" waits; the timer in minutes and seconds, a titled time picker, the day picks
 * and a number's range with its unit before any error.
 */
@Config(qualifiers = "+nl")
class RoutineTextsTest : ScreenshotTest() {
    private val f = RoutineFixtures
    private val ui = WhenUi(WhenFeature.ROUTINE, WhenChoice(on = true), connected = true)
    private val res get() = RuntimeEnvironment.getApplication().resources

    private fun sentences(vararg c: Condition): List<String> {
        val out = mutableListOf<String>()
        composeRule.setContent { c.forEach { x -> rowSentence(x, ui).also { s -> if (out.size < c.size) out += s; Text(s) } } }
        composeRule.waitForIdle()
        return out
    }

    @Test fun whileConditionsTurnedAroundSayItInTheirOwnWords() {
        assertEquals(listOf(
            "'s Avonds nog minstens 7 u slaap over tot je wekker",
            "Buiten je slaapuren en de 30 min ervoor",
            "Stapdoel nog niet gehaald",
            "Slaap van afgelopen nacht is nog niet binnen",
            "Hartslag niet hoog",
            "Later dan 1 u na het wakker worden",
            "Licht, tot 30 min na zonsondergang",
            "Overdag (zon op)",
            "Na het wakker worden, tot je weer slaapt (hooguit 20 u)",
        ), sentences(
            Condition.SleepLeft(420, Mode.NOT_WHEN),
            Condition.NightWindow(beforeMin = 30, mode = Mode.NOT_WHEN),
            Condition.StepGoal(Mode.NOT_WHEN),
            Condition.NightRead(Mode.NOT_WHEN),
            Condition.HeartRateHigh(mode = Mode.NOT_WHEN),
            Condition.AfterWaking(60, Mode.NOT_WHEN),
            Condition.Dark(Mode.NOT_WHEN, 30),
            Condition.Dark(Mode.NOT_WHEN),
            Condition.AfterWaking(0, Mode.ONLY_WHEN),
        ))
    }

    @Test fun calendarLeadSaysTheStartAndWholeDays() {
        val say = RoutineSay(res)
        val r = f.calendar.copy(trigger = f.calendar.trigger.copy(args = f.calendar.trigger.args + (B.BEFORE to Arg.Ids(listOf("0", "10", "2880")))))
        assertEquals("Als een afspraak in Werk begint (bij het begin, 10 min en 2 dagen vooraf)", say.trigger(r, f.catalog))
        assertEquals("Hele dag", str(io.github.excusemi.pulsesquared.R.string.rt_p_kind_all_day))
        assertEquals("Tijd voor een hele dag", str(io.github.excusemi.pulsesquared.R.string.rt_p_all_day_time))
    }

    private fun page(r: Routine) = composeRule.setContent {
        val env = f.env()
        RoutinePageContent(RoutinePageUi(r, RoutineHealth.of(r, env.catalog, env.refs)), env, onChange = {})
    }

    @Test fun skipWordsSayTheComma() {
        page(f.calendar)
        composeRule.onNodeWithText("Overslaan als de titel bevat").performScrollTo().assertExists()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.rt_p_skip_words_help)).performScrollTo().assertExists()
        composeRule.onNodeWithText("Later alsnog, zodra alles klopt (tot het moment voorbij is)").performScrollTo().assertExists()
    }

    @Test fun healthSignalSaysHowOften() {
        page(Routine("rh", on = true, trigger = Call(B.HEALTH_RHR), steps = listOf(StepCall("s1", Call(B.MESSAGE, mapOf(B.TITLE to Arg.Scalar("x")))))))
        composeRule.onNodeWithTag(ROUTINE_TRIGGER_ABOUT_TAG).assertExists()
        composeRule.onNodeWithText("Hoogstens één keer per dag, niet opnieuw binnen 3 dagen").assertExists()
    }

    @Test fun timerStepIsMinutesAndSeconds() {
        var got: String? = null
        composeRule.setContent { SettingValueRow(SettingsCatalog.find("countdown_timer")!!, "600", { got = it }) }
        composeRule.onNodeWithText("10:00").assertExists()
        composeRule.onNodeWithTag(TIMER_ROW_TAG).performClick()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.ok)).performClick()
        assertEquals("600", got)
    }

    /** Review of e3300f36: OK right after a spin keeps where the wheels stand, not the value a second later; 0:00 turns OK off. */
    @Test fun timerOkRightAfterASpinKeepsTheWheels() {
        var got: String? = null
        composeRule.setContent { SettingValueRow(SettingsCatalog.find("countdown_timer")!!, "600", { got = it }) }
        composeRule.onNodeWithTag(TIMER_ROW_TAG).performClick()
        composeRule.waitForIdle()
        // The clock held: the wheels' delayed pick (a second after they stop) never comes before OK.
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.alarms.TIMER_MINUTES_TAG).performScrollToIndex(3)
        composeRule.mainClock.advanceTimeBy(100)
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.ok)).performClick()
        composeRule.mainClock.advanceTimeBy(50)
        assertEquals("180", got)
    }

    /** The wheel's middle value as it shows now (its TalkBack state, "03"). */
    private fun wheelShows(tag: String): Int = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
        .config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription].toInt()

    /** Emulator 12-18: OK tapped mid-fling or mid-snap kept the old value; it takes what the wheels show at the tap. */
    @Test fun timerOkDuringAFlingKeepsWhatTheWheelsShow() {
        var got: String? = null
        composeRule.setContent { SettingValueRow(SettingsCatalog.find("countdown_timer")!!, "600", { got = it }) }
        composeRule.onNodeWithTag(TIMER_ROW_TAG).performClick()
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false
        val minutes = io.github.excusemi.pulsesquared.ui.alarms.TIMER_MINUTES_TAG
        composeRule.onNodeWithTag(minutes).performTouchInput { swipeUp(startY = bottom, endY = top, durationMillis = 80) }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        val shown = wheelShows(minutes)
        org.junit.Assert.assertNotEquals("the fling has moved the wheel", 10, shown)
        // The tap's own down and up take a frame or two, in which the fling goes on: a few rows on at most, never 10:00.
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.ok)).performClick()
        val v = got!!.toInt()
        assertEquals(0, v % 60)
        assert(v / 60 in shown..shown + 3) { "OK kept $v, the wheel showed $shown min" }
    }

    /** A slow drag let go: OK during the snap takes the row it snaps to, the one in the middle. */
    @Test fun timerOkDuringTheSnapKeepsTheNewValue() {
        var got: String? = null
        composeRule.setContent { SettingValueRow(SettingsCatalog.find("countdown_timer")!!, "600", { got = it }) }
        composeRule.onNodeWithTag(TIMER_ROW_TAG).performClick()
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false
        val seconds = io.github.excusemi.pulsesquared.ui.alarms.TIMER_SECONDS_TAG
        composeRule.onNodeWithTag(seconds).performTouchInput {
            val row = height / 5f
            down(center)
            repeat(20) { moveBy(androidx.compose.ui.geometry.Offset(0f, -row * 3.1f / 20), delayMillis = 40) }
            // Held still before the lift: no fling, only the snap to the middle row.
            repeat(5) { moveBy(androidx.compose.ui.geometry.Offset.Zero, delayMillis = 40) }
            up()
        }
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals(3, wheelShows(seconds))
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.ok)).performClick()
        assertEquals("603", got)
    }

    /** The settings picker names the two "Tijd" settings as their steps do. */
    @Test fun settingsPickerNamesBothTimesApart() {
        val ids = listOf("smart_alarm_time", "monthly_run_hours")
        val choices = io.github.excusemi.pulsesquared.routines.SettingChoices.any().filter { it.setting.id in ids }
        assertEquals(2, choices.size)
        composeRule.setContent { io.github.excusemi.pulsesquared.ui.routines.SettingsPickerContent(choices, ids, emptyMap(), {}, null) }
        composeRule.onNodeWithText("Tijd slimme wekker").assertExists()
        composeRule.onNodeWithText("Doel looptijd").assertExists()
        composeRule.onAllNodesWithText("Tijd").assertCountEquals(0)
    }

    @Test fun timerOkIsOffAtZero() {
        composeRule.setContent { SettingValueRow(SettingsCatalog.find("countdown_timer")!!, "60", {}) }
        composeRule.onNodeWithTag(TIMER_ROW_TAG).performClick()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.alarms.TIMER_MINUTES_TAG).performScrollToIndex(0)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.ok)).assertIsNotEnabled()
    }

    /** "Later" says the engine's own limit per start: ntfy and email 6 h, the app's other starts 12 h, a plugin's while it holds. */
    @Test fun laterSaysItsLimitPerStart() {
        val c = f.catalog
        fun w(key: String) = io.github.excusemi.pulsesquared.ui.routine.WaitLimit.of(c.trigger(key))
        assertEquals(io.github.excusemi.pulsesquared.ui.routine.WaitLimit.Hours(6), w(B.NTFY))
        assertEquals(io.github.excusemi.pulsesquared.ui.routine.WaitLimit.Hours(6), w(B.EMAIL))
        assertEquals(io.github.excusemi.pulsesquared.ui.routine.WaitLimit.Hours(12), w(B.BUTTON))
        assertEquals(io.github.excusemi.pulsesquared.ui.routine.WaitLimit.Moment, w(B.CAL_EVENT))
        assertEquals(io.github.excusemi.pulsesquared.ui.routine.WaitLimit.Notification, w(B.NOTIFICATION))
        assertEquals(io.github.excusemi.pulsesquared.ui.routine.WaitLimit.Call, w(B.CALL))
        val plugin = io.github.excusemi.pulsesquared.routine.model.TriggerDef("js:door/rang", "Door", "the door rings",
            io.github.excusemi.pulsesquared.routine.model.Group.OTHER, io.github.excusemi.pulsesquared.routine.model.Shape.EVENT)
        assertEquals(io.github.excusemi.pulsesquared.ui.routine.WaitLimit.WhileItHolds, io.github.excusemi.pulsesquared.ui.routine.WaitLimit.of(plugin))
        assertEquals("Later alsnog, zodra alles klopt (hooguit 6 uur)", res.getQuantityString(io.github.excusemi.pulsesquared.R.plurals.rp_otherwise_wait_h, 6, 6))
    }

    @Test fun timePickerHasItsTitle() {
        composeRule.setContent { SettingTimeRow(RowText("Van"), 8 to 0) { _, _ -> } }
        composeRule.onNodeWithText("Van").performClick()
        composeRule.onNodeWithTag(TIME_DIALOG_TITLE_TAG).assertExists()
    }

    @Test fun daysHaveWeekdayPicks() {
        var got: Arg? = null
        val spec = f.catalog.trigger(B.TIME_AT)!!.param(B.DAYS)!!
        composeRule.setContent { ParamPicker(spec, Arg.Ids(listOf("sat")), B.TIME_AT, f.env(), emptyList(), { got = it }, {}) }
        composeRule.onNodeWithTag(ROUTINE_PICKER_QUICK + "Werkdagen").performClick()
        composeRule.onNodeWithTag(ROUTINE_PICKER_DONE).performClick()
        assertEquals(Arg.Ids(B.DAY_IDS.take(5)), got)
    }

    /** The number dialog's quiet line, as ParamPicker builds it (a dialog with a text field does not settle under Robolectric). */
    @Test fun numberSaysItsRangeAndUnit() {
        val t = ParamType.Number(30.0, 220.0, unit = "bpm")
        val (a, b) = io.github.excusemi.pulsesquared.ui.routine.NumberRange.text(t, java.util.Locale.forLanguageTag("nl"))!!
        assertEquals("30 tot 220 bpm", str(io.github.excusemi.pulsesquared.R.string.range_text, a, b) + " " + t.unit)
    }
}
