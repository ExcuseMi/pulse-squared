package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.notifications.DndChoice
import io.github.excusemi.pulsesquared.ui.patterns.BuzzPatternsContent
import io.github.excusemi.pulsesquared.ui.patterns.LocalOpenPatterns
import io.github.excusemi.pulsesquared.ui.patterns.PatternActions
import io.github.excusemi.pulsesquared.ui.patterns.PatternChoiceRow
import io.github.excusemi.pulsesquared.ui.patterns.PatternText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** The Alerts page (what each of the three does, Do Not Disturb, try on the watch) and the choice of one of the three. */
class BuzzPatternsScreenshotTest : ScreenshotTest() {
    private val list = BuzzPattern.DEFAULTS

    @Composable private fun Page(note: String? = null) = io.github.excusemi.pulsesquared.ui.design.SwScreen(str(R.string.bz_title), onBack = {}) {
        BuzzPatternsContent(DndChoice.ALWAYS, PatternActions(connected = true), ringNote = note)
    }

    @Test fun page() = snapBoth("alerts_page_en") { Page() }
    @Test @Config(qualifiers = "+nl") fun pageDutch() = snap("alerts_page_nl", false) { Page() }
    @Test @Config(qualifiers = "+nl") fun pageDutchDark() = snap("alerts_page_nl", true) { Page() }
    @Test @Config(qualifiers = "+de") fun pageGerman() = snap("alerts_page_de", false) { Page() }
    @Test fun pageUnchecked() = snap("alerts_page_unchecked_en", false) { Page(str(R.string.bz_ring_unchecked)) }

    /** The choice an update made quieter says so under it. */
    @Composable private fun Quieter() = io.github.excusemi.pulsesquared.ui.design.SwScreen(str(R.string.bz_title), onBack = {}) {
        BuzzPatternsContent(DndChoice.LIST, PatternActions(connected = true, dndQuieter = true), ringNote = null)
    }
    private val toDnd: () -> Unit = { composeRule.onNodeWithText(str(R.string.bz_dnd_quieter)).performScrollTo() }

    @Test fun quieter() = snapBoth("alerts_dnd_quieter_en", before = toDnd) { Quieter() }
    @Test @Config(qualifiers = "+nl") fun quieterDutch() = snapBoth("alerts_dnd_quieter_nl", before = toDnd) { Quieter() }
    @Test @Config(qualifiers = "+de") fun quieterGerman() = snap("alerts_dnd_quieter_de", false, before = toDnd) { Quieter() }

    @Test fun otherwiseNothingIsSaid() {
        show { Page() }
        composeRule.onNodeWithText(str(R.string.bz_dnd_quieter)).assertDoesNotExist()
    }

    private fun shot(name: String) { composeRule.waitForIdle(); com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/$name.png") }

    private fun show(dark: Boolean = false, content: @Composable () -> Unit) = composeRule.setContent {
        io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = dark) { androidx.compose.material3.Surface { content() } }
    }

    /** All of it in view, nothing to open: what each does, the calls' sound, the icon, the list. */
    @Test fun thePageSaysWhatEachDoes() {
        show { Page(str(R.string.bz_ring_as_buzz)) }
        for (id in listOf(R.string.bz_how_list, R.string.bz_how_normal, R.string.bz_how_beep, R.string.bz_how_icon, R.string.bz_how_stays))
            composeRule.onNodeWithText(str(id)).assertExists()
        composeRule.onNodeWithText(str(R.string.bz_how_ring) + " " + str(R.string.bz_ring_as_buzz) + ".").assertExists()
    }

    @Test fun oneChoiceForDoNotDisturb() {
        var set: DndChoice? = null
        show { BuzzPatternsContent(DndChoice.BUZZ, PatternActions(setDnd = { set = it }), ringNote = null) }
        composeRule.onNodeWithText(str(R.string.bz_dnd_buzz)).performClick()
        shot("alerts_dnd_pick_en_light")
        composeRule.onNodeWithText(str(R.string.bz_dnd_always)).assertExists()
        composeRule.onNodeWithText(str(R.string.bz_list)).performClick()
        assertEquals(DndChoice.LIST, set)
    }

    @Test fun buzzAndRingAreTriedOnTheWatch() {
        val tried = mutableListOf<String>()
        show { BuzzPatternsContent(DndChoice.ALWAYS, PatternActions(tryOn = { tried += it.id }, connected = true), ringNote = null) }
        for (id in listOf("normal", "ring")) composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.patterns.TRY_TAG + id).performClick()
        assertEquals(listOf("normal", "ring"), tried)
    }

    private fun picker(name: String, dark: Boolean) {
        var picked: String? = null
        show(dark) {
            CompositionLocalProvider(LocalOpenPatterns provides {}) {
                Column(Modifier.padding(16.dp)) { PatternChoiceRow(str(R.string.bz_pattern), list, BuzzPattern.IMPORTANT, Modifier) { picked = it } }
            }
        }
        // Saved as Important: it reads as Buzz, on the row and in the list.
        composeRule.onNodeWithText(str(R.string.bz_normal)).performClick()
        shot(name)
        for (id in listOf(R.string.bz_list_line, R.string.bz_normal_line, R.string.bz_ring_line)) composeRule.onNode(hasText(str(id), substring = true)).assertExists()
        composeRule.onNodeWithText(str(R.string.bz_ring)).performClick()
        assertEquals(BuzzPattern.RING, picked)
    }

    @Test fun thePicker() = picker("alerts_picker_en_light", dark = false)
    @Test fun thePickerDark() = picker("alerts_picker_en_dark", dark = true)
    @Test @Config(qualifiers = "+nl") fun thePickerDutch() = picker("alerts_picker_nl_light", dark = false)
    @Test @Config(qualifiers = "+nl") fun thePickerDutchDark() = picker("alerts_picker_nl_dark", dark = true)
    @Test @Config(qualifiers = "+de") fun thePickerGerman() = picker("alerts_picker_de_light", dark = false)

    /** A routine step's own picker and its row: a step of before says Buzz, one with nothing picked too, and never an id. */
    private fun step(name: String, dark: Boolean) {
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        val env = io.github.excusemi.pulsesquared.ui.routine.RoutinePageEnv(io.github.excusemi.pulsesquared.ui.routine.RoutineFixtures.catalog, patterns = PatternText.options(res, list))
        val spec = env.catalog.step(io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.FORWARD)!!.params.single { it.id == io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.PATTERN }
        val say = io.github.excusemi.pulsesquared.ui.routine.RoutineSay(res, patterns = env.patterns)
        for (id in listOf("normal", "important", "urgent")) assertEquals(str(R.string.bz_normal), say.arg(spec, io.github.excusemi.pulsesquared.routine.model.Arg.Scalar(id)))
        assertEquals("not picked", str(R.string.bz_normal), say.arg(spec, spec.default))
        var got: io.github.excusemi.pulsesquared.routine.model.Arg? = null
        show(dark) { io.github.excusemi.pulsesquared.ui.routine.ParamPicker(spec, io.github.excusemi.pulsesquared.routine.model.Arg.Scalar("urgent"), "app:phone/forward", env, emptyList(), { got = it }, {}) }
        shot(name)
        composeRule.onNode(hasText(str(R.string.bz_ring_line), substring = true)).assertExists()
        composeRule.onNodeWithText(str(R.string.bz_ring)).performClick()
        assertEquals(io.github.excusemi.pulsesquared.routine.model.Arg.Scalar("ring"), got)
    }
    @Test fun aStepsPicker() = step("alerts_step_picker_en_light", dark = false)
    @Test @Config(qualifiers = "+nl") fun aStepsPickerDutchDark() = step("alerts_step_picker_nl_dark", dark = true)

    /** The picker for calls: the same three, a ring chosen, and what the watch's own Calls choice does to it. */
    private fun calls(name: String) {
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        val env = io.github.excusemi.pulsesquared.ui.routine.RoutinePageEnv(io.github.excusemi.pulsesquared.ui.routine.RoutineFixtures.catalog, patterns = PatternText.options(res, list, str(R.string.bz_ring_as_buzz)),
            callPatterns = PatternText.options(res, list, str(R.string.bz_ring_call_still)))
        val spec = env.catalog.step(io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.FORWARD)!!.params.single { it.id == io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.CALLS }
        assertEquals("not picked", str(R.string.bz_ring), io.github.excusemi.pulsesquared.ui.routine.RoutineSay(res, patterns = env.patterns).arg(spec, spec.default))
        var got: io.github.excusemi.pulsesquared.routine.model.Arg? = null
        show(false) { io.github.excusemi.pulsesquared.ui.routine.ParamPicker(spec, null, "app:phone/forward", env, emptyList(), { got = it }, {}) }
        shot(name)
        composeRule.onNode(hasText(str(R.string.bz_ring_call_still), substring = true)).assertExists()
        composeRule.onNode(hasText(str(R.string.bz_ring_as_buzz), substring = true)).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.bz_normal)).performClick()
        assertEquals(io.github.excusemi.pulsesquared.routine.model.Arg.Scalar("normal"), got)
    }
    @Test fun theCallsPicker() = calls("alerts_calls_picker_en_light")
    @Test @Config(qualifiers = "+nl") fun theCallsPickerDutch() = calls("alerts_calls_picker_nl_light")
    @Test @Config(qualifiers = "+de") fun theCallsPickerGerman() = calls("alerts_calls_picker_de_light")

    /** Every place that picks one (routine steps, plugins' inputs, the send step) offers the same three, the older ids as Buzz. */
    @Test fun everyChoiceOffersTheSameThree() {
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        assertEquals(listOf("list" to "Only in the list", "normal" to "Buzz", "ring" to "Ring like a call"), PatternText.choices(res, list))
        val o = PatternText.options(res, list, "Note")
        assertEquals(PatternText.choices(res, list), o.map { it.id to it.label })
        for (old in listOf("important", "urgent")) assertEquals(listOf("normal"), o.filter { it.means(old) }.map { it.id })
        assertTrue(o.last().line.endsWith(". Note"))
        assertTrue(o.none { "Note" in it.line && it.id != "ring" })
    }

    private fun namesTheCallsRow() = assertTrue(str(R.string.bz_how_beep), str(R.string.notify_how_calls) in str(R.string.bz_how_beep))
    @Test fun theExplanationNamesTheCallsRow() = namesTheCallsRow()
    @Test @Config(qualifiers = "+nl") fun theExplanationNamesTheCallsRowDutch() = namesTheCallsRow()
    @Test @Config(qualifiers = "+de") fun theExplanationNamesTheCallsRowGerman() = namesTheCallsRow()

    @Test fun theVibrateOnlySwitchIsOffUntilTurnedOn() {
        var on: Boolean? = null
        show { Column { BuzzPatternsContent(DndChoice.ALWAYS, PatternActions(setVibrateOnly = { on = it }), ringNote = null) } }
        composeRule.onNodeWithText(str(R.string.bz_dnd_vibrate)).performClick()
        assertEquals(true, on)
    }
}
