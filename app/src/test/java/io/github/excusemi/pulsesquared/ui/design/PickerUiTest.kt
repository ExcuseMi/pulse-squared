package io.github.excusemi.pulsesquared.ui.design

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.github.excusemi.pulsesquared.providers.builtin.automations.FactChoice
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerChoice
import io.github.excusemi.pulsesquared.providers.core.Binding
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.providers.ui.BINDING_PARAM_TAG
import io.github.excusemi.pulsesquared.providers.ui.BINDING_TRIGGER_TAG
import io.github.excusemi.pulsesquared.providers.ui.BindingContent
import io.github.excusemi.pulsesquared.providers.ui.BindingEdits
import io.github.excusemi.pulsesquared.providers.ui.BindingUi
import io.github.excusemi.pulsesquared.providers.ui.BindingsUi
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The one picker: a short list stays a radio dialog, a long one is the searchable sheet and still gives the position
 * of the option; the trigger picker asks for the place, condition or calendar after and stores the same trigger.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class PickerUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val ten = listOf("One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten")
    private val pick = PickerTags("picker")

    @Test fun aShortListStaysADialog() {
        var got = -1
        rule.setContent { PulseSquaredTheme { ChoiceDialog("Pick", ten.take(6), 0, { got = it }, {}) } }
        rule.onNodeWithTag(pick.search).assertDoesNotExist()
        rule.onNodeWithText("Four").performClick()
        assertEquals(3, got)
    }

    @Test fun aLongListIsTheSheetAndASearchKeepsThePosition() {
        var got = -1
        rule.setContent { PulseSquaredTheme { ChoiceDialog("Pick", ten, 1, { got = it }, {}) } }
        rule.onNodeWithTag(pick.search).performTextInput("sev")
        rule.onNodeWithTag(pick.pick + "1").assertDoesNotExist()
        rule.onNodeWithTag(pick.pick + "6").performClick()
        assertEquals(6, got)
    }

    @Test fun aSettingRowWithALongListSetsTheSameValue() {
        val values = (1..12).map { "v$it" }
        var got: String? = null
        rule.setContent { PulseSquaredTheme { SettingChoiceRow(RowText("Face"), values.map { it.uppercase() }, 2) { got = values[it] } } }
        rule.onNodeWithTag("setting:Face").performClick()
        rule.onNodeWithTag(pick.pick + "9").performScrollTo().performClick()
        assertEquals("v10", got)
    }

    @Test fun pureSearchAndGroups() {
        val items = listOf(PickItem("a", "Café", group = "g1", groupName = "Drinks"), PickItem("b", "Tea", group = "g1", groupName = "Drinks"),
            PickItem("c", "Bread", "baked", group = "g2", groupName = "Food", keywords = "toast"))
        assertEquals(listOf("a"), Picker.search(items, "CAFE").map { it.id })
        assertEquals(listOf("c"), Picker.search(items, "toast").map { it.id })
        assertEquals(listOf("c"), Picker.search(items, "food baked").map { it.id })
        assertEquals(listOf("g1", "g2"), Picker.groups(items).map { it.first })
        assertTrue(Picker.closable("", 5, named = true, groups = 2))
        assertTrue(!Picker.closable("x", 5, named = true, groups = 2) && !Picker.closable("", 5, named = false, groups = 2) && !Picker.closable("", 5, true, 1))
        assertTrue(!Picker.long(6) && Picker.long(7))
    }

    private val choices = TriggerKind.PICKABLE.map { TriggerChoice(Trigger(it), it.key) } + listOf(
        TriggerChoice(Trigger(TriggerKind.PROVIDER, "app:calendar/starts:work"), "An event of Work starts", "Calendars", calendar = "Work"),
    ) + (1..6).map { TriggerChoice(Trigger(TriggerKind.PROVIDER, "plugin:tasker/t$it"), "Tasker $it", "Tasker") }
    private val facts = listOf(FactChoice("js:weather/windy", "Windy", "Weather"), FactChoice("plugin:home_assistant/door", "Door open", "Home Assistant"))
    private val t = io.github.excusemi.pulsesquared.providers.ui.TRIGGER_TAGS
    private val step = io.github.excusemi.pulsesquared.providers.ui.TRIGGER_STEP_TAGS

    private val w = io.github.excusemi.pulsesquared.ui.routines.NEW_WHEN_TAGS
    private val buzz = io.github.excusemi.pulsesquared.ui.routines.NewWhat.Action(io.github.excusemi.pulsesquared.providers.ui.ActionChoice("app:automations/buzz_watch", "Buzz the watch", "Automations"))
    private fun whenList(onTrigger: (Trigger) -> Unit) = rule.setContent {
        PulseSquaredTheme { io.github.excusemi.pulsesquared.ui.routines.NewWhenList(BindingsUi(triggers = choices, areas = listOf("Work", "Gym"), facts = facts), buzz, {}, onTrigger) }
    }

    /** A new routine's "When?": the moments open, a place asked for after. */
    @Test fun aNewRoutineAsksForThePlaceAfter() {
        var got: Trigger? = null
        whenList { got = it }
        rule.onNodeWithTag(w.group + io.github.excusemi.pulsesquared.ui.routines.NEW_MOMENT_GROUP).assertExists()
        rule.onNodeWithTag(w.pick + "moment:arrive").performScrollTo()
        // The places are found by their names.
        rule.onNodeWithTag(w.search).performTextInput("gym")
        rule.onNodeWithTag(w.pick + "moment:leave").performClick()
        rule.onNodeWithTag(w.pick + "area:Gym").performClick()
        assertEquals(Trigger(TriggerKind.AREA_LEFT, "Gym"), got)
    }

    /** Something to do "as long as" a condition runs when it turns so; no "condition becomes yes or no" entry. */
    @Test fun aNewRoutineOnAConditionAndOnHome() {
        var got: Trigger? = null
        whenList { got = it }
        rule.onNodeWithTag(w.pick + "moment:turns_yes").assertDoesNotExist()
        rule.onNodeWithTag(w.pick + "moment:turns_no").assertDoesNotExist()
        rule.onNodeWithTag(w.pick + "while:plugin:home_assistant/door").performScrollTo().performClick()
        assertEquals(Trigger(TriggerKind.FACT_TRUE, "plugin:home_assistant/door"), got)
    }

    @Test fun aNewRoutineAtHome() {
        var got: Trigger? = null
        whenList { got = it }
        rule.onNodeWithTag(w.pick + "moment:arrive").performScrollTo().performClick()
        rule.onNodeWithTag(w.pick + "home").performClick()
        assertEquals(Trigger(TriggerKind.HOME_ENTERED), got)
    }

    @Test fun aRoutinesPlaceRowOpensThePlacesAndHomeChangesTheKind() {
        var got: Trigger? = null
        rule.setContent {
            PulseSquaredTheme {
                BindingContent(BindingUi(Binding("b1", Trigger(TriggerKind.AREA_ENTERED, "Work")), "Arrived at Work", choices, emptyList(), emptyList(),
                    areas = listOf("Work", "Gym"), facts = facts), onBack = {}, edits = BindingEdits(trigger = { got = it }))
            }
        }
        rule.onNodeWithText("Work", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag(BINDING_PARAM_TAG).performClick()
        rule.onNodeWithTag(step.pick + "home").performClick()
        assertEquals(Trigger(TriggerKind.HOME_ENTERED), got)
        // The trigger row opens the whole picker; the same trigger again changes nothing.
        got = null
        rule.onNodeWithTag(BINDING_TRIGGER_TAG).performClick()
        rule.onNodeWithTag(t.pick + "arrive").performClick()
        rule.onNodeWithTag(step.pick + "area:Work").performClick()
        assertEquals(null, got)
    }
}
