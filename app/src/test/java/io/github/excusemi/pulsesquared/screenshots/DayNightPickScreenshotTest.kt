package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionPicker
import io.github.excusemi.pulsesquared.conditions.DAY_NIGHT_TAG
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.PICK_TAG
import io.github.excusemi.pulsesquared.conditions.ROW_TAG
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.SEARCH_TAG
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenEditor
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenPicker
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.ui.design.Picker
import io.github.excusemi.pulsesquared.ui.routine.DAY_SUFFIX
import io.github.excusemi.pulsesquared.ui.routine.DayNightWords
import io.github.excusemi.pulsesquared.ui.routine.RoutineSay
import io.github.excusemi.pulsesquared.ui.routine.conditionItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Day or night (sun) in the condition pickers: found by its name and its values ("nacht", "dag", "Overdag", "'s
 * nachts"; "night", "day"), offered as two picks (by day, at night) that store dark with and without its "not", and on
 * the row its value in words with Day and Night one tap away.
 */
class DayNightPickScreenshotTest : ScreenshotTest() {
    private val ui = WhenUi(WhenFeature.ROUTINE, WhenChoice(on = true), connected = true)
    private val day = WhenPicker.darkId(false)
    private val night = WhenPicker.darkId(true)

    private fun search(q: String) {
        composeRule.onNodeWithTag(SEARCH_TAG).performTextInput(q)
        composeRule.waitForIdle()
    }

    private fun bothFound(q: String) {
        composeRule.setContent { ConditionPicker(ui, Rule(emptyList())) }
        search(q)
        composeRule.onNodeWithTag(PICK_TAG + day).assertExists()
        composeRule.onNodeWithTag(PICK_TAG + night).assertExists()
    }

    @Test @Config(qualifiers = "+nl") fun nachtFindsDayAndNight() = bothFound("nacht")
    @Test @Config(qualifiers = "+nl") fun dagFindsDayAndNight() = bothFound("dag")
    @Test @Config(qualifiers = "+nl") fun overdagFindsDayAndNight() = bothFound("Overdag")
    @Test @Config(qualifiers = "+nl") fun nachtsWithAnApostropheFindsIt() = bothFound("’s Nachts")
    @Test @Config(qualifiers = "+nl") fun zonFindsIt() = bothFound("ZON")
    @Test fun nightFindsDayAndNight() = bothFound("night")
    @Test fun dayFindsDayAndNight() = bothFound("Day")

    @Test @Config(qualifiers = "+nl") fun aFreeDayIsFoundByItsValues() {
        composeRule.setContent { ConditionPicker(ui, Rule(emptyList())) }
        search("geen vrije dag")
        composeRule.onNodeWithTag(PICK_TAG + WhenPicker.kindId(io.github.excusemi.pulsesquared.conditions.ConditionKind.FREE_DAY)).assertExists()
    }

    @Test @Config(qualifiers = "+nl") fun theTwoPicksSayTheirValue() {
        composeRule.setContent { ConditionPicker(ui, Rule(emptyList())) }
        search("dag")
        composeRule.onNodeWithText("Overdag (zon op)").assertExists()
        composeRule.onNodeWithText("'s Nachts (zon onder)").assertExists()
        composeRule.onNodeWithText("Van zonsopgang tot zonsondergang").assertExists()
    }

    @Test @Config(qualifiers = "+nl") fun pickingOverdagStoresTheDayVariant() {
        var got: Condition? = null
        composeRule.setContent { ConditionPicker(ui, Rule(emptyList())) { got = it } }
        search("overdag")
        composeRule.onNodeWithTag(PICK_TAG + day).performClick()
        assertEquals(Condition.Dark(Mode.NOT_WHEN), got)
    }

    @Test fun pickingAtNightStoresDark() {
        var got: Condition? = null
        composeRule.setContent { ConditionPicker(ui, Rule(emptyList())) { got = it } }
        search("night")
        composeRule.onNodeWithTag(PICK_TAG + night).performClick()
        assertEquals(Condition.Dark(Mode.ONLY_WHEN), got)
    }

    @Test fun darkInTheRuleIsNotOfferedAgain() {
        composeRule.setContent { ConditionPicker(ui, Rule(listOf(Condition.Dark()))) }
        composeRule.onNodeWithTag(PICK_TAG + day).assertDoesNotExist()
        composeRule.onNodeWithTag(PICK_TAG + night).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "+nl") fun theRowSaysTheValueAndChangesItInOneTap() {
        var choice by mutableStateOf(WhenChoice(on = true, custom = Rule(listOf(Condition.Dark(Mode.NOT_WHEN)))))
        composeRule.setContent { WhenEditor(ui.copy(choice = choice), onChange = { choice = it }, showNow = false) }
        composeRule.onNodeWithTag(ROW_TAG + "0").assertExists()
        composeRule.onNodeWithText("Overdag (zon op)").assertExists()
        composeRule.onNodeWithTag(DAY_NIGHT_TAG + "0:night", useUnmergedTree = true).performClick()
        assertEquals(listOf(Condition.Dark(Mode.ONLY_WHEN)), choice.custom.conditions)
        composeRule.onNodeWithText("'s Nachts (zon onder)").assertExists()
        composeRule.onNodeWithTag(DAY_NIGHT_TAG + "0:day", useUnmergedTree = true).performClick()
        assertEquals(listOf(Condition.Dark(Mode.NOT_WHEN)), choice.custom.conditions)
    }

    /** The routine page's picker: dark as by day (kept "not dark") and at night, found by night and day. */
    @Test @Config(qualifiers = "+nl") fun theRoutinePickerOffersDayAndNight() {
        val res = RuntimeEnvironment.getApplication().resources
        val catalog = BuiltinRoutines({ res.getString(it) })
        val dn = DayNightWords(str(R.string.when_s_not_dark), str(R.string.when_s_dark), str(R.string.when_l_day), str(R.string.when_l_night),
            listOf(R.string.when_e_dark, R.string.when_dark_day, R.string.when_dark_night, R.string.when_c_dark, R.string.when_c_not_dark,
                R.string.when_s_dark, R.string.when_s_not_dark).joinToString(" ") { str(it) })
        val items = catalog.conditions().flatMap { conditionItems(it, RoutineSay(res), dn) }
        listOf("nacht", "dag", "Overdag", "'s nachts", "donker").forEach { q ->
            val found = Picker.search(items, q).map { it.id }
            assertTrue("$q: $found", BuiltinRoutines.DARK in found && BuiltinRoutines.DARK + DAY_SUFFIX in found)
        }
        assertTrue(Picker.search(items, "werkdag").any { it.id == BuiltinRoutines.FREE_DAY })
        assertEquals("Overdag (zon op)", items.first { it.id == BuiltinRoutines.DARK + DAY_SUFFIX }.title)
    }

    /** On the routine page a dark row reads by day or at night, with Day and Night one tap away (night: dark; day: not dark). */
    @Test @Config(qualifiers = "+nl") fun theRoutineRowChangesDayAndNightInOneTap() {
        val f = io.github.excusemi.pulsesquared.ui.routine.RoutineFixtures
        val start = f.calendar.copy(conditions = listOf(io.github.excusemi.pulsesquared.routine.model.ConditionCall(
            io.github.excusemi.pulsesquared.routine.model.Call(BuiltinRoutines.DARK), not = true)))
        var r by mutableStateOf(start)
        composeRule.setContent {
            val env = f.env()
            io.github.excusemi.pulsesquared.ui.routine.RoutinePageContent(io.github.excusemi.pulsesquared.ui.routine.RoutinePageUi(r,
                io.github.excusemi.pulsesquared.routine.model.RoutineHealth.of(r, env.catalog, env.refs)), env, onChange = { r = it })
        }
        composeRule.onNodeWithText("Overdag", substring = true).assertExists()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routine.ROUTINE_DAY_NIGHT_TAG + "0:night", useUnmergedTree = true).performClick()
        assertEquals(false, r.conditions.single().not)
        composeRule.onNodeWithText("Nachts", substring = true).assertExists()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routine.ROUTINE_DAY_NIGHT_TAG + "0:day", useUnmergedTree = true).performClick()
        assertEquals(true, r.conditions.single().not)
    }

    @Test fun foldDropsCaseAccentsAndApostrophes() {
        assertEquals(Picker.fold("s nachts"), Picker.fold("’S Náchts").replace("'", ""))
        assertEquals("s nachts", Picker.fold("'s Nachts"))
    }

    private val searchDag = @androidx.compose.runtime.Composable { ConditionPicker(ui, Rule(emptyList()), initialQuery = "dag") }
    private val row = @androidx.compose.runtime.Composable {
        var choice by remember { mutableStateOf(WhenChoice(on = true, custom = Rule(listOf(Condition.Asleep(), Condition.Dark(Mode.NOT_WHEN))))) }
        androidx.compose.foundation.layout.Column(Modifier.padding(16.dp)) { WhenEditor(ui.copy(choice = choice), onChange = { choice = it }, showNow = false) }
    }

    @Test @Config(qualifiers = "+nl") fun searchDagDutch() = snap("day_night_search_dag", false, content = searchDag)
    @Test fun searchDayLight() = snap("day_night_search_day", false, content = @androidx.compose.runtime.Composable { ConditionPicker(ui, Rule(emptyList()), initialQuery = "day") })
    @Test @Config(qualifiers = "+nl") fun rowDutch() = snap("day_night_row", false, content = row)
    @Test fun rowDark() = snap("day_night_row", true, content = row)
}
