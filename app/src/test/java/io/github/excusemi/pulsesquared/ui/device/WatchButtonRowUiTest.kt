package io.github.excusemi.pulsesquared.ui.device

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import io.github.excusemi.pulsesquared.providers.ui.ActionChoice
import io.github.excusemi.pulsesquared.providers.ui.ActionGroups
import io.github.excusemi.pulsesquared.providers.ui.AddItem
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.watchbutton.ButtonStep
import io.github.excusemi.pulsesquared.watchbutton.PressPlugin
import io.github.excusemi.pulsesquared.watchbutton.WatchButton
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Watch button row: on the Watch tab for a family with the button, absent without; its line; one editor. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class WatchButtonRowUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val ha = PressPlugin("homeassistant", "Home Assistant")
    private val tasker = PressPlugin("tasker", "Tasker")
    private val note = PressPlugin("button_note", "Button note")

    /** The button's row is on Watch settings now (it links to its routine). */
    private fun device(button: WatchButtonUi?, links: DeviceLinks = DeviceLinks()) = rule.setContent {
        PulseSquaredTheme {
            WatchSettingsContent(
                io.github.excusemi.pulsesquared.ui.catalog.CategoryUi(io.github.excusemi.pulsesquared.catalog.SettingsCatalog.WATCH), null, null,
                links = WatchSettingsLinks(button = links.watchButton), button = button?.let { buttonSummary(it) },
            )
        }
    }

    @Test fun noRowForAFamilyWithoutTheButton() {
        device(null)
        rule.onNodeWithTag(BUTTON_ROW_TAG).assertDoesNotExist()
        rule.onNodeWithText("Find my phone").assertDoesNotExist()
        assertTrue(WatchButton.hasButton("CASIO GBX-H5600"))
        assertTrue(WatchButton.hasButton("CASIO DW-H5600"))
        assertFalse(WatchButton.hasButton("CASIO OCW-S7000"))
        assertFalse(WatchButton.hasButton(""))
    }

    @Test fun theSummaryFollowsTheList() {
        val cases = listOf(
            WatchButtonUi() to "Press: nothing",
            WatchButtonUi(listOf(ButtonStep.Ring)) to "Press: Find my phone",
            WatchButtonUi(listOf(ButtonStep.Ring, ButtonStep.Plugin("tasker")), listOf(tasker)) to "Press: Find my phone + Tasker event",
            WatchButtonUi(listOf(ButtonStep.Plugin("homeassistant"), ButtonStep.Ring, ButtonStep.UserPlugin("button_note")), listOf(ha, note)) to "Press: Home Assistant event + 2 more",
            WatchButtonUi(listOf(ButtonStep.UserPlugin("button_note")), listOf(note)) to "Press: Plugin Button note",
        )
        val lines = mutableListOf<String>()
        rule.setContent { PulseSquaredTheme { cases.forEach { (ui, _) -> lines += buttonSummary(ui) } } }
        rule.waitForIdle()
        assertEquals(cases.map { it.second }, lines.take(cases.size))
    }

    @Test fun theRowShowsItsLine() {
        device(WatchButtonUi(listOf(ButtonStep.Ring, ButtonStep.Plugin("tasker"), ButtonStep.Plugin("homeassistant")), listOf(tasker, ha)))
        rule.onNodeWithTag(BUTTON_ROW_TAG).performScrollTo()
        rule.onNodeWithText("Watch button").assertExists()
        rule.onNodeWithText("Press: Find my phone + 2 more").assertExists()
    }

    /** One row opens the page; no card on top and no second editor exists. */
    @Test fun oneRowOpensThePage() {
        val opened = mutableListOf<String>()
        device(WatchButtonUi(listOf(ButtonStep.Ring)), DeviceLinks(watchButton = { opened += "page" }))
        rule.onNodeWithTag(BUTTON_ROW_TAG).performScrollTo().performClick()
        assertEquals(listOf("page"), opened)
        rule.onAllNodesWithText("Watch button").assertCountEquals(1)
        val users = File("src/main/java").walkTopDown().filter { it.extension == "kt" }
            .filter { "WatchButtonContent(" in it.readText() || "WatchButtonScreen(" in it.readText() }.map { it.name }.toSortedSet()
        assertEquals(sortedSetOf("BottomNavigationBarWithPermissions.kt", "WatchButtonPage.kt"), users)
    }

    @Test fun aBoundJsPluginIsARowThatOpensItsPageAndAHoldIsNoted() {
        val opened = mutableListOf<String>()
        val lap = PressPlugin("lap_timer", "Lap timer")
        val ui = WatchButtonUi(listOf(ButtonStep.Ring, ButtonStep.UserPlugin("lap_timer")), listOf(lap), listOf(ButtonStep.UserPlugin("button_note")), heldBy = "Lap timer")
        rule.setContent { PulseSquaredTheme { WatchButtonContent(ui, onBack = {}, edits = ButtonEdits(openUserPlugin = { opened += it })) } }
        rule.onNodeWithText("Lap timer has the button for now").assertExists()
        rule.onNodeWithText("Plugins that also react").assertDoesNotExist()
        rule.onNodeWithTag(buttonStepTag(1)).performClick()
        rule.onNodeWithTag(STEP_PLUGIN_TAG).performClick()
        assertEquals(listOf("lap_timer"), opened)
    }

    /** Each step has its own condition: "Add a condition" without one (never "Always"), the condition with one; a tap opens that step's, the cross removes it. */
    @Test fun eachStepHasItsOnlyWhen() {
        val opened = mutableListOf<ButtonStep>()
        val rules = mapOf(io.github.excusemi.pulsesquared.watchbutton.ButtonStepRules.scopeOf(ButtonStep.Plugin("tasker")) to io.github.excusemi.pulsesquared.conditions.Rule(listOf(
            io.github.excusemi.pulsesquared.conditions.Condition.InArea(io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.HOME_ID, io.github.excusemi.pulsesquared.conditions.Mode.NOT_WHEN))))
        val ui = WatchButtonUi(listOf(ButtonStep.Ring, ButtonStep.Plugin("tasker")), listOf(tasker), rules = rules)
        val cleared = mutableListOf<ButtonStep>()
        rule.setContent { PulseSquaredTheme { WatchButtonContent(ui, onBack = {}, edits = ButtonEdits(openRule = { opened += it }, clearRule = { cleared += it })) } }
        rule.onNodeWithText("Always").assertDoesNotExist()
        // Said on a step's row only when it has one.
        rule.onNodeWithText("Only when you are not at home", substring = true).assertExists()
        rule.onNodeWithTag(buttonStepTag(0)).performClick()
        rule.onNodeWithText("Add a condition").assertExists()
        rule.onNodeWithText("Always").assertDoesNotExist()
        rule.onNodeWithTag(io.github.excusemi.pulsesquared.providers.ui.STEP_PAGE_TAG).assertExists()
    }

    @Test fun aStepsConditionOpensAndIsRemovedOnItsPage() {
        val opened = mutableListOf<ButtonStep>()
        val rules = mapOf(io.github.excusemi.pulsesquared.watchbutton.ButtonStepRules.scopeOf(ButtonStep.Plugin("tasker")) to io.github.excusemi.pulsesquared.conditions.Rule(listOf(
            io.github.excusemi.pulsesquared.conditions.Condition.InArea(io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.HOME_ID, io.github.excusemi.pulsesquared.conditions.Mode.NOT_WHEN))))
        val ui = WatchButtonUi(listOf(ButtonStep.Ring, ButtonStep.Plugin("tasker")), listOf(tasker), rules = rules)
        val cleared = mutableListOf<ButtonStep>()
        rule.setContent { PulseSquaredTheme { WatchButtonContent(ui, onBack = {}, edits = ButtonEdits(openRule = { opened += it }, clearRule = { cleared += it })) } }
        rule.onNodeWithTag(buttonStepTag(1)).performClick()
        rule.onNodeWithTag(STEP_WHEN_TAG + 1).performScrollTo().performClick()
        assertEquals(listOf<ButtonStep>(ButtonStep.Plugin("tasker")), opened)
        rule.onNodeWithTag(STEP_WHEN_REMOVE_TAG + 1).performClick()
        assertEquals(listOf<ButtonStep>(ButtonStep.Plugin("tasker")), cleared)
    }

    /** One choice first: Find my phone or Something else; the other steps under Also do (Instead without the ring). */
    @Test fun oneChoiceFirstThenAlsoDo() {
        val removed = mutableListOf<ButtonStep>()
        var first = 0
        val edits = ButtonEdits(remove = { removed += it }, ringFirst = { first++ })
        var ui by androidx.compose.runtime.mutableStateOf(WatchButtonUi(listOf(ButtonStep.Ring, ButtonStep.Plugin("tasker")), listOf(tasker)))
        rule.setContent { PulseSquaredTheme { WatchButtonContent(ui, onBack = {}, edits = edits) } }
        rule.onNodeWithText("When you press the button".uppercase()).assertExists()
        rule.onNodeWithText("ALSO DO").assertExists()
        rule.onNodeWithText("Tasker event", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Send the button press to Tasker").assertExists()
        rule.onNodeWithTag(OTHER_CHOICE_TAG).performClick()
        assertEquals(listOf<ButtonStep>(ButtonStep.Ring), removed)
        ui = ui.copy(steps = listOf(ButtonStep.Plugin("tasker")))
        rule.waitForIdle()
        rule.onNodeWithText("INSTEAD").assertExists()
        rule.onNodeWithTag(RING_CHOICE_TAG).performClick()
        assertEquals(1, first)
    }

    /** Something else with nothing else yet: what a press does is picked at once; the ring is never in that list. */
    @Test fun somethingElseAloneOpensTheList() {
        val actions = listOf(ActionChoice("app:automations/buzz_watch", "Buzz the watch", "Automations"))
        val ui = WatchButtonUi(listOf(ButtonStep.Ring), emptyList(), listOf(ButtonStep.Flashlight), actions = actions.associateBy { it.key })
        rule.setContent { PulseSquaredTheme { WatchButtonContent(ui, onBack = {}) } }
        rule.onNodeWithTag(OTHER_CHOICE_TAG).performClick()
        rule.onNodeWithText("Buzz the watch").assertExists()
        rule.onAllNodesWithText("Find my phone").assertCountEquals(1)
    }

    @Test fun noNoteWithoutAHold() {
        rule.setContent { PulseSquaredTheme { WatchButtonContent(WatchButtonUi(listOf(ButtonStep.Ring)), onBack = {}) } }
        rule.onNodeWithTag(HELD_TAG).assertDoesNotExist()
    }

    /** One "Add an action" list, by who carries it out; Home Assistant once, the app's actions without "Automations". */
    @Test fun addAnActionIsOneListGroupedByWhoCarriesItOut() {
        val added = mutableListOf<ButtonStep>()
        val real = PressPlugin("home_assistant_mqtt", "Home Assistant")
        val actions = listOf(
            ActionChoice("app:automations/buzz_watch", "Buzz the watch", "Automations"),
            ActionChoice("plugin:tasker/run_task", "Run a Tasker task", "Tasker"),
            ActionChoice("plugin:home_assistant_mqtt/scene", "Turn on a Home Assistant scene", "Home Assistant"),
        )
        val ui = WatchButtonUi(emptyList(), listOf(real, tasker), listOf(ButtonStep.Ring, ButtonStep.Plugin(real.id), ButtonStep.Plugin("tasker")), actions = actions.associateBy { it.key })
        rule.setContent { PulseSquaredTheme { WatchButtonContent(ui, onBack = {}, edits = ButtonEdits(add = { added += it })) } }
        rule.onNodeWithTag(io.github.excusemi.pulsesquared.providers.ui.STEP_ADD_TAG).performClick()
        rule.onNodeWithText("Automations").assertDoesNotExist()
        rule.onNodeWithText("Runs what you set up in Home Assistant").assertDoesNotExist()
        // The group's name, once: no row repeats it under its title.
        rule.onAllNodesWithText("HOME ASSISTANT").assertCountEquals(1)
        rule.onAllNodesWithText("Home Assistant").assertCountEquals(0)
        rule.onNodeWithText("WATCH AND PHONE").assertExists()
        rule.onNodeWithText("Then Home Assistant decides what happens").assertExists()
        rule.onNodeWithText("Send the button press to Home Assistant").performScrollTo().performClick()
        rule.onNodeWithTag(io.github.excusemi.pulsesquared.providers.ui.STEP_ADD_TAG).performClick()
        rule.onNodeWithText("Buzz the watch").performScrollTo().performClick()
        assertEquals(listOf(ButtonStep.Plugin("home_assistant_mqtt"), ButtonStep.Action(ActionStep("app:automations/buzz_watch"))), added)
        // The order: the app's, Home Assistant's (its actions, then the press), each plugin's.
        val groups = ActionGroups.grouped(ActionGroups.items(actions) {} + AddItem("plugin:home_assistant_mqtt", "Home Assistant", "Send") + AddItem("js:lap", "Lap timer", "Lap timer"))
        assertEquals(listOf(ActionGroups.APP, ActionGroups.HOME_ASSISTANT, "js:lap", "plugin:tasker"), groups.map { it.first })
        assertEquals(listOf("Turn on a Home Assistant scene", "Send"), groups[1].second.map { it.title })
    }

    /** The row names an action step by its name, in the phone's language, never by its key. */
    @Test @Config(qualifiers = "+nl") fun theRowNamesAnActionStep() {
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        val auto = io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
        val p = auto.provider(io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.ResWords(res), channels = listOf("email:a1" to "Email"))
        val send = auto.key(auto.SEND)
        val actions = mapOf(send to ActionChoice.of(io.github.excusemi.pulsesquared.providers.core.ActionRef(p, p.actions.first { it.id == auto.SEND })))
        val ui = WatchButtonUi.of(io.github.excusemi.pulsesquared.watchbutton.ButtonPlan(listOf(ButtonStep.Action(ActionStep(send)))), emptyList(), emptyList(), null, actions)
        var line = ""
        rule.setContent { PulseSquaredTheme { line = buttonSummary(ui) } }
        rule.waitForIdle()
        assertEquals("Indrukken: Een bericht sturen", line)
    }
}
