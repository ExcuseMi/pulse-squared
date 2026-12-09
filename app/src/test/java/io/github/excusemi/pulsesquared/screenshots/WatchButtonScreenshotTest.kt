package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.providers.ui.ActionChoice
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.device.WatchButtonContent
import io.github.excusemi.pulsesquared.ui.device.WatchButtonUi
import io.github.excusemi.pulsesquared.watchbutton.ButtonStep
import io.github.excusemi.pulsesquared.watchbutton.PressPlugin
import org.junit.Test
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.robolectric.annotation.Config

/** The Watch button row on the Watch tab (scrolled to it), and its page. */
class WatchButtonScreenshotTest : ScreenshotTest() {
    private val plugins = listOf(PressPlugin("home_assistant_mqtt", "Home Assistant"), PressPlugin("tasker", "Tasker"))
    // The providers' actions as on a phone with Home Assistant and Tasker on; the app's own in the test's language.
    private val actions get() = (io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.provider(
        io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.ResWords(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources),
        messages = true, channels = listOf("email:a1" to "Email"),
    ).let { p -> p.actions.filter { it.id != io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.RING }.map { ActionChoice.of(io.github.excusemi.pulsesquared.providers.core.ActionRef(p, it)) } } + listOf(
        ActionChoice("plugin:home_assistant_mqtt/scene", ha("action_scene"), "Home Assistant"), ActionChoice("plugin:home_assistant_mqtt/script", ha("action_script"), "Home Assistant"),
        ActionChoice("plugin:tasker/run_task", tasker("action.run_task"), "Tasker"),
    )).associateBy { it.key }
    // The plugins' action names from their own texts, in the test's language.
    private fun pluginText(table: Map<String, Map<String, String>>, key: String) = io.github.excusemi.pulsesquared.plugin.api.PluginStrings(table,
        listOf(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources.configuration.locales[0].language, "en")).t(key)
    private fun ha(key: String) = pluginText(io.github.excusemi.pulsesquared.plugin.homeassistant.HomeAssistantPlugin().strings, key)
    private fun tasker(key: String) = pluginText(io.github.excusemi.pulsesquared.plugin.tasker.TaskerPlugin().strings, key)
    private val js = PressPlugin("lap_timer", "Lap timer")
    private val ui = WatchButtonUi(listOf(ButtonStep.Ring, ButtonStep.Plugin("home_assistant_mqtt"), ButtonStep.UserPlugin("lap_timer")), plugins + js, listOf(ButtonStep.Plugin("tasker")))
    // Nothing but the ring in the list yet: everything else can be added, each under who carries it out.
    private val all get() = WatchButtonUi(listOf(ButtonStep.Ring), plugins + js, ButtonStep.OWN.drop(1) + plugins.map { ButtonStep.Plugin(it.id) } + ButtonStep.UserPlugin(js.id), actions = actions)
    private val held = ui.copy(heldBy = js.name)
    // The button's row is on Watch settings now.
    private val device = @androidx.compose.runtime.Composable {
        io.github.excusemi.pulsesquared.ui.device.WatchSettingsContent(io.github.excusemi.pulsesquared.ui.catalog.CategoryUi(io.github.excusemi.pulsesquared.catalog.SettingsCatalog.WATCH), null, null,
            button = io.github.excusemi.pulsesquared.ui.device.buttonSummary(ui))
    }
    private val page = @androidx.compose.runtime.Composable { WatchButtonContent(ui, onBack = {}) }
    private val heldPage = @androidx.compose.runtime.Composable { WatchButtonContent(held, onBack = {}) }
    private val empty = @androidx.compose.runtime.Composable { WatchButtonContent(WatchButtonUi(plugins = plugins, addable = listOf(ButtonStep.Ring) + plugins.map { ButtonStep.Plugin(it.id) }), onBack = {}) }

    // Find Phone every time, the message to Sam only when not at home.
    private val send = io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.key(io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.SEND)
    private val sam = ButtonStep.Action(io.github.excusemi.pulsesquared.providers.core.ActionStep(send, mapOf("channel" to "email:a1", "to" to "sam@example.org",
        "subject" to "I need help", "text" to "I pressed the button on my watch.")))
    private val ruled = @androidx.compose.runtime.Composable {
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        val p = io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.provider(
            io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.ResWords(res), channels = listOf("email:a1" to "Email"))
        val choice = ActionChoice.of(io.github.excusemi.pulsesquared.providers.core.ActionRef(p, p.actions.first { it.id == io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.SEND }))
        WatchButtonContent(WatchButtonUi(listOf(ButtonStep.Ring, sam), actions = mapOf(send to choice),
            rules = mapOf(io.github.excusemi.pulsesquared.watchbutton.ButtonStepRules.scopeOf(sam) to io.github.excusemi.pulsesquared.conditions.Rule(listOf(
                io.github.excusemi.pulsesquared.conditions.Condition.InArea(io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.HOME_ID, io.github.excusemi.pulsesquared.conditions.Mode.NOT_WHEN))))), onBack = {})
    }
    // The row on Watch settings with an action step: its name, never its key.
    private val sendRow = @androidx.compose.runtime.Composable {
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        val p = io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.provider(
            io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.ResWords(res), channels = listOf("email:a1" to "Email"))
        val choice = ActionChoice.of(io.github.excusemi.pulsesquared.providers.core.ActionRef(p, p.actions.first { it.id == io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.SEND }))
        io.github.excusemi.pulsesquared.ui.device.WatchSettingsContent(io.github.excusemi.pulsesquared.ui.catalog.CategoryUi(io.github.excusemi.pulsesquared.catalog.SettingsCatalog.WATCH), null, null,
            button = io.github.excusemi.pulsesquared.ui.device.buttonSummary(WatchButtonUi(listOf(sam), actions = mapOf(send to choice))))
    }
    @Test @Config(qualifiers = "+nl") fun deviceActionDutch() = snap("watch_button_device_action_nl", false,
        before = { composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.device.BUTTON_ROW_TAG).performScrollTo(); Unit }, content = sendRow)

    private val toRule = { composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.device.buttonStepTag(1)).performScrollTo(); Unit }
    @Test fun stepRuleLight() = snap("watch_button_step_rule", false, before = toRule, content = ruled)
    @Test fun stepRuleDark() = snap("watch_button_step_rule", true, before = toRule, content = ruled)
    @Test @Config(qualifiers = "+nl") fun stepRuleDutch() = snap("watch_button_step_rule_nl", false, before = toRule, content = ruled)

    private val add = @androidx.compose.runtime.Composable { WatchButtonContent(all, onBack = {}) }
    private val toAdd = { composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.providers.ui.STEP_ADD_TAG).performScrollTo(); Unit }
    @Test fun addLight() = snap("watch_button_add", false, before = toAdd, content = add)
    @Test fun addDark() = snap("watch_button_add", true, before = toAdd, content = add)
    @Test @Config(qualifiers = "+nl") fun addDutch() = snap("watch_button_add_nl", false, before = toAdd, content = add)

    private val toRow = { composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.device.BUTTON_ROW_TAG).performScrollTo(); Unit }
    @Test fun deviceLight() = snap("watch_button_device", false, before = toRow, content = device)
    @Test fun deviceDark() = snap("watch_button_device", true, before = toRow, content = device)
    @Test fun pageLight() = snap("watch_button_page", false, content = page)
    @Test fun pageDark() = snap("watch_button_page", true, content = page)
    @Test @Config(qualifiers = "+nl") fun pageDutch() = snap("watch_button_page_nl", false, content = page)
    @Test fun heldLight() = snap("watch_button_held", false, content = heldPage)
    @Test @Config(qualifiers = "+nl") fun heldDutch() = snap("watch_button_held_nl", false, content = heldPage)
    @Test fun emptyLight() = snap("watch_button_empty", false, content = empty)
    @Test fun emptyDark() = snap("watch_button_empty", true, content = empty)

    /** A tap over the page: the step's page ("Only when" on it), or "Add a step" with everything a press can do. */
    private fun over(name: String, tag: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme { androidx.compose.material3.Surface { content() } } }
        composeRule.onNodeWithTag(tag).performScrollTo().performClick()
        composeRule.waitForIdle()
        val locale = System.getProperty("shots.locale").orEmpty()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_light${if (locale.isEmpty()) "" else "_$locale"}.png")
    }
    @Test fun stepPageLight() = over("watch_button_step_page", io.github.excusemi.pulsesquared.ui.device.buttonStepTag(1), ruled)
    @Test fun addSheetLight() = over("watch_button_add_sheet", io.github.excusemi.pulsesquared.providers.ui.STEP_ADD_TAG, add)
}
