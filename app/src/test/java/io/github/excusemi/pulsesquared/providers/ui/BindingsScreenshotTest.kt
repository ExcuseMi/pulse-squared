package io.github.excusemi.pulsesquared.providers.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenContent
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerChoice
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import io.github.excusemi.pulsesquared.providers.core.Binding
import io.github.excusemi.pulsesquared.providers.core.BindingProblem
import io.github.excusemi.pulsesquared.providers.core.BindingRun
import io.github.excusemi.pulsesquared.providers.core.FieldSpec
import io.github.excusemi.pulsesquared.providers.core.FieldType
import io.github.excusemi.pulsesquared.providers.core.OnFail
import io.github.excusemi.pulsesquared.providers.core.RunEnd
import io.github.excusemi.pulsesquared.providers.core.StepRecord
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.screenshots.ScreenshotTest
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Watch tab > Automations: the row, the list (with the watch button first, and empty), a binding's page (trigger,
 * ordered actions with their fields, When, last run) and one refused because nothing is on the watch.
 */
class BindingsScreenshotTest : ScreenshotTest() {
    private val t0 = 1_764_684_000_000L
    private val triggers = TriggerKind.PICKABLE.map { TriggerChoice(Trigger(it), if (it == TriggerKind.HOME_ENTERED) "Arrived home" else it.key.replace('_', ' ').replaceFirstChar { c -> c.uppercase() }) } + listOf(
        TriggerChoice(Trigger(TriggerKind.PROVIDER, "js:weather/rain_soon"), "Rain starts within 15 min", "Weather"),
        TriggerChoice(Trigger(TriggerKind.PROVIDER, "app:calendar/starts:work"), "An event of Work starts", "Calendars", listOf("title", "location")),
        TriggerChoice(Trigger(TriggerKind.PROVIDER, "plugin:home_assistant/doorbell"), "Doorbell", "Home Assistant", listOf("who")),
        TriggerChoice(Trigger(TriggerKind.PROVIDER, "plugin:tasker/washer_done"), "Washer done", "Tasker"),
    )
    private val areas = listOf("Work", "Gym", "Parents")
    private val facts = listOf(
        io.github.excusemi.pulsesquared.providers.builtin.automations.FactChoice("js:weather/windy", "Windy", "Weather"),
        io.github.excusemi.pulsesquared.providers.builtin.automations.FactChoice("app:calendar/in:work", "In an event of Work", "Calendars"),
        io.github.excusemi.pulsesquared.providers.builtin.automations.FactChoice("plugin:home_assistant/door", "Someone at the door", "Home Assistant"),
        io.github.excusemi.pulsesquared.providers.builtin.automations.FactChoice("plugin:home_assistant/washer", "Washer running", "Home Assistant"),
    )
    private val buzz = ActionChoice("app:automations/buzz_watch", "Buzz the watch", "Automations",
        listOf(FieldSpec("buzzes", "Buzzes", FieldType.CHOICE, "2", choices = (1..4).map { "$it" to "$it" })), watch = true)
    private val scene = ActionChoice("plugin:home_assistant_mqtt/scene", "Turn on a Home Assistant scene", "Home Assistant", listOf(FieldSpec("entity", "Scene")))
    private val addable = listOf(buzz, ActionChoice("app:automations/message", "Send a message to the watch", "Automations"), scene,
        ActionChoice("plugin:home_assistant_mqtt/script", "Run a Home Assistant script", "Home Assistant"), ActionChoice("plugin:tasker/run_task", "Run a Tasker task", "Tasker"))
    private val list = @Composable {
        RoutineListHost(BindingsUi("Press: find my phone", listOf(
            BindingRow("b1", "Arrived home", listOf("Turn on a Home Assistant scene", "Buzz the watch")),
            BindingRow("b2", "Someone at the door: yes", listOf("Turn on a Home Assistant scene"), BindingProblem.NO_WATCH),
            BindingRow("b3", "Woke up", emptyList(), BindingProblem.NO_ACTIONS),
        ), triggers, areas, facts))
    }
    private val empty = @Composable { RoutineListHost(BindingsUi("Press: find my phone", triggers = triggers)) }
    private val run = BindingRun(t0, "Arrived home", "W1", RunEnd.RAN, "1 of 2 failed", listOf(
        StepRecord(scene.key, scene.name, false, "Home Assistant: Entity not found"), StepRecord(buzz.key, buzz.name, true, "2 of 2 buzzes"),
    ))
    private val ui = BindingUi(
        Binding("b1", Trigger(TriggerKind.HOME_ENTERED), listOf(ActionStep(scene.key, mapOf("entity" to "scene.evening"), OnFail.STOP), ActionStep(buzz.key, mapOf("buzzes" to "2")))),
        "Arrived home", triggers, listOf(scene, buzz), addable, areas = areas, facts = facts, lastRun = run,
    )
    private val page = @Composable {
        BindingContent(ui, onBack = {}) { WhenContent(WhenUi(WhenFeature.BINDING, WhenChoice(on = true, preset = "awake"), connected = true)) }
    }
    private val refused = @Composable {
        BindingContent(ui.copy(binding = ui.binding.copy(trigger = Trigger(TriggerKind.FACT_TRUE, "plugin:homeassistant/door"), actions = ui.binding.actions.take(1)),
            trigger = "Someone at the door: yes", steps = listOf(scene), problem = BindingProblem.NO_WATCH, lastRun = null), onBack = {})
    }
    private val message = ActionChoice("app:automations/watch_message", "Send a message to the watch", "Automations",
        listOf(FieldSpec("title", "Title"), FieldSpec("text", "Text")), watch = true)
    private val doorbell = @Composable {
        BindingContent(BindingUi(
            Binding("b5", Trigger(TriggerKind.PROVIDER, "plugin:home_assistant/doorbell"), listOf(ActionStep(message.key, mapOf("title" to "Door", "text" to "{who} is at the door")), ActionStep(buzz.key, mapOf("buzzes" to "2")))),
            "Doorbell (Home Assistant)", triggers, listOf(message, buzz), listOf(buzz, message), fields = listOf("who"),
        ), onBack = {})
    }
    private val toFields = { composeRule.onNodeWithTag(BINDING_FIELDS_TAG).performScrollTo(); Unit }
    private fun picker(name: String, dark: Boolean, then: String? = null) {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = dark) { androidx.compose.material3.Surface {
            BindingContent(BindingUi(Binding("b1", Trigger(TriggerKind.HOME_ENTERED)), "Arrive home", triggers, emptyList(), emptyList()), onBack = {})
        } } }
        composeRule.onNodeWithTag(BINDING_TRIGGER_TAG).performScrollTo().performClick()
        then?.let { composeRule.onNodeWithTag(TRIGGER_TAGS.pick + it).performScrollTo().performClick() }
        composeRule.waitForIdle()
        val locale = System.getProperty("shots.locale").orEmpty()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_${if (dark) "dark" else "light"}${if (locale.isEmpty()) "" else "_$locale"}.png")
    }
    // My routines is a row of Routines now.
    private val device = @Composable { io.github.excusemi.pulsesquared.ui.routines.RoutinesContent(io.github.excusemi.pulsesquared.ui.routines.RoutinesUi(model = "GBX-H5600")) }
    private val toRow = { composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routines.ROUTINES_MINE_TAG).performScrollTo(); Unit }
    private val toAdd = { composeRule.onNodeWithTag(STEP_ADD_TAG).performScrollTo(); Unit }
    private val toLastRun = { composeRule.onNodeWithTag(BINDING_LAST_RUN_TAG).performScrollTo(); Unit }

    @Test fun deviceRowLight() = snap("bindings_device", false, before = toRow, content = device)
    @Test fun listLight() = snap("bindings", false, content = list)
    @Test fun listDark() = snap("bindings", true, content = list)
    @Test @Config(qualifiers = "+nl") fun listDutch() = snap("bindings_nl", false, content = list)
    @Test fun emptyLight() = snap("bindings_empty", false, content = empty)
    @Test @Config(qualifiers = "+nl") fun emptyDutch() = snap("bindings_empty_nl", false, content = empty)
    @Test fun pageLight() = snap("binding_page", false, content = page)
    @Test fun pageDark() = snap("binding_page", true, content = page)
    @Test @Config(qualifiers = "+nl") fun pageDutch() = snap("binding_page_nl", false, content = page)
    @Test fun pageAddLight() = snap("binding_page_add", false, before = toAdd, content = page)
    @Test fun pageAddDark() = snap("binding_page_add", true, before = toAdd, content = page)
    @Test @Config(qualifiers = "+nl") fun pageAddDutch() = snap("binding_page_add_nl", false, before = toAdd, content = page)
    /** A tap on a row: the step's page over the routine; "Add a step": the list of what can be added. */
    private fun over(name: String, tag: String) {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme { androidx.compose.material3.Surface { page() } } }
        composeRule.onNodeWithTag(tag).performScrollTo().performClick()
        composeRule.waitForIdle()
        val locale = System.getProperty("shots.locale").orEmpty()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_light${if (locale.isEmpty()) "" else "_$locale"}.png")
    }
    @Test fun stepPageLight() = over("binding_step_page", bindingStepTag(0))
    @Test fun addStepLight() = over("binding_add_step", STEP_ADD_TAG)
    @Test fun aStepOpensItsPageAndAddAddsFromTheList() {
        val added = mutableListOf<String>()
        composeRule.setContent { BindingContent(ui, onBack = {}, edits = BindingEdits(add = { added += it.key })) }
        composeRule.onNodeWithTag(bindingStepTag(0)).performScrollTo().performClick()
        composeRule.onNodeWithTag(STEP_PAGE_TAG).assertExists()
        composeRule.onNodeWithTag(STEP_REMOVE_TAG).assertExists()
    }
    @Test fun pageLastRunLight() = snap("binding_page_last_run", false, before = toLastRun, content = page)
    @Test fun refusedLight() = snap("binding_refused", false, content = refused)
    @Test fun pluginTriggerLight() = snap("binding_plugin_trigger", false, before = toFields, content = doorbell)
    @Test fun pluginTriggerDark() = snap("binding_plugin_trigger", true, before = toFields, content = doorbell)
    @Test @Config(qualifiers = "+nl") fun pluginTriggerDutch() = snap("binding_plugin_trigger_nl", false, before = toFields, content = doorbell)
    @Test fun pickerLight() = picker("binding_trigger_picker", false)
    @Test fun pickerDark() = picker("binding_trigger_picker", true)
    @Test @Config(qualifiers = "+nl") fun pickerDutch() = picker("binding_trigger_picker_nl", false)
    @Test fun pickerPlaceLight() = picker("binding_trigger_place", false, "arrive")
    @Test fun pickerPlaceDark() = picker("binding_trigger_place", true, "arrive")
    @Test @Config(qualifiers = "+nl") fun pickerPlaceDutch() = picker("binding_trigger_place_nl", false, "arrive")
    @Test @Config(qualifiers = "+nl") fun refusedDutch() = snap("binding_refused_nl", false, content = refused)
}
