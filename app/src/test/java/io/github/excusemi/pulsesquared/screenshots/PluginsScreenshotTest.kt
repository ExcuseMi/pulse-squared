package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.plugins.FakePlugin
import io.github.excusemi.pulsesquared.plugins.ui.PluginDetails
import io.github.excusemi.pulsesquared.plugins.ui.PluginPage
import io.github.excusemi.pulsesquared.ui.design.SaveState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.plugins.ui.PluginRow
import io.github.excusemi.pulsesquared.plugins.ui.PluginsContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings > Plugins: the list (rows only, two sections, other apps) and a plugin's page (switch first, its content). */
class PluginsScreenshotTest : ScreenshotTest() {
    private val ha = io.github.excusemi.pulsesquared.plugin.homeassistant.HomeAssistantPlugin()
    private val other = object : io.github.excusemi.pulsesquared.plugin.api.WatchPlugin by FakePlugin(id = "trmnl", name = "TRMNL") {
        override val icon: io.github.excusemi.pulsesquared.plugin.api.PluginIcon? = null
    }

    private val missing = io.github.excusemi.pulsesquared.plugins.Unmet(
        "Needs Tasker, MacroDroid or Automate", io.github.excusemi.pulsesquared.plugins.DependencyAction.Install("https://play.google.com/store/apps/details?id=x"),
    )

    private val rows = listOf(
        PluginRow("home_assistant_mqtt", ha, "On, connected", on = true),
        PluginRow("trmnl", other, "Off", on = false),
        PluginRow("health_connect", FakePlugin(id = "health_connect", name = "Health Connect"), "Turned off: turned off after 5 failures in a row", on = false),
        PluginRow("tasker", FakePlugin(id = "tasker", name = "Tasker"), missing.reason, on = false, unmet = missing),
    )

    private val list = @androidx.compose.runtime.Composable { PluginsContent(rows, leftOver = setOf("webhook")) }
    private val connections = @androidx.compose.runtime.Composable {
        io.github.excusemi.pulsesquared.ui.design.SwScreen("Connections") { io.github.excusemi.pulsesquared.plugins.ui.ConnectionsCard(rows, {}) }
    }

    private fun details(on: Boolean, save: SaveState = SaveState.Idle, onSwitch: (Boolean) -> Unit = {}, unmet: io.github.excusemi.pulsesquared.plugins.Unmet? = null,
                        onAction: (io.github.excusemi.pulsesquared.plugins.DependencyAction) -> Unit = {}) = @androidx.compose.runtime.Composable {
        PluginPage(
            PluginRow("home_assistant_mqtt", ha, if (on) "On, connected" else unmet?.reason ?: "Off", on, unmet = unmet),
            worksWith = listOf("GBX-H5600 (all features)", "OCW-S7000 (without health log, steps)"),
            save = save, onSwitch = onSwitch, onOpenScreen = null, onDeleteData = {}, onBack = {}, onAction = onAction,
            content = { androidx.compose.material3.Text("The plugin's own settings") },
        )
    }

    private fun openDetails() {
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.detail_reads)).performScrollTo().performClick()
    }

    /** Workout routes is part of the app: never in the list, and its page (reached by a link of before) has no switch. */
    private val routes = io.github.excusemi.pulsesquared.plugin.workoutroutes.WorkoutRoutesPlugin()
    private val withRoutes = @androidx.compose.runtime.Composable {
        PluginsContent(listOf(PluginRow(routes.id, routes, "On", on = true)) + rows, leftOver = emptySet())
    }
    private val routesPage = @androidx.compose.runtime.Composable {
        PluginPage(PluginRow(routes.id, routes, "On", on = true), worksWith = emptyList(), onSwitch = {}, onOpenScreen = null, onDeleteData = {}, onBack = {})
    }

    @Test fun corePluginNotListed() = snap("settings_plugins_core", false, before = {
        composeRule.onAllNodesWithText("Workout routes").assertCountEquals(0)
    }, content = withRoutes)
    @Test fun corePluginPageNoSwitch() = snap("plugin_details_core", false, before = {
        composeRule.onAllNodes(isToggleable()).assertCountEquals(0)
    }, content = routesPage)

    @Test fun pluginsLight() = snap("settings_plugins", false, content = list)
    @Test fun pluginsDark() = snap("settings_plugins", true, content = list)
    @Test fun detailsLight() = snap("plugin_details", false, content = details(on = true))
    @Test fun detailsDark() = snap("plugin_details", true, content = details(on = true))
    @Test fun detailsOpenLight() = snap("plugin_details_open", false, before = ::openDetails, content = details(on = true))
    @Test fun detailsOpenDark() = snap("plugin_details_open", true, before = ::openDetails, content = details(on = true))
    @Test fun detailsOffLight() = snap("plugin_details_off", false, content = details(on = false))
    @Test fun detailsOffDark() = snap("plugin_details_off", true, content = details(on = false))
    @Test fun detailsNeedsAppLight() = snap("plugin_details_needs_app", false, content = details(on = false, unmet = missing))
    @Test fun detailsNeedsAppDark() = snap("plugin_details_needs_app", true, content = details(on = false, unmet = missing))
    @Test fun detailsNotSavedLight() = snap("plugin_details_not_saved", false, content = details(on = false, save = SaveState.Failed("It did not start")))
    @Test fun detailsNotSavedDark() = snap("plugin_details_not_saved", true, content = details(on = false, save = SaveState.Failed("It did not start")))
    @Test fun connectionsLight() = snap("settings_connections", false, content = connections)
    @Test fun connectionsDark() = snap("settings_connections", true, content = connections)

    // Guard: the list is rows only; the switch lives on the plugin's page.
    @Test fun theListHasNoSwitchAndNoButtonPerRow() {
        composeRule.setContent { connections() }
        composeRule.onAllNodes(isToggleable()).assertCountEquals(0)
        composeRule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button) and !hasContentDescription(str(io.github.excusemi.pulsesquared.R.string.back))).assertCountEquals(0)
        composeRule.onNodeWithText("Open").assertDoesNotExist()
        composeRule.onNodeWithText("Home Assistant").assertExists()
    }

    @Test fun aTapOnARowOpensThatPluginsPage() {
        val opened = mutableListOf<String>()
        composeRule.setContent { io.github.excusemi.pulsesquared.plugins.ui.ConnectionsCard(rows, { opened += it }) }
        composeRule.onNodeWithText("TRMNL").performClick()
        composeRule.onNodeWithText("Home Assistant").performClick()
        assertEquals(listOf("trmnl", "home_assistant_mqtt"), opened)
    }

    /** Health Connect has its own row in App settings: Connections does not list it twice. */
    @Test fun connectionsLeaveOutHealthConnect() {
        composeRule.setContent { connections() }
        composeRule.onNodeWithText("Health Connect").assertDoesNotExist()
        composeRule.onNodeWithText("TRMNL").assertExists()
    }

    /** The reason and the action as the screen shows them in the language of the run. */
    private val needsText get() = str(io.github.excusemi.pulsesquared.R.string.plugin_reason_needs, missing.reason.removePrefix("Needs "))
    private val installText get() = str(io.github.excusemi.pulsesquared.R.string.plugin_action_install)

    /** A built-in plugin whose app is missing is a connection like the others, with what it needs; its page has Install. */
    @Test fun aPluginWhoseAppIsMissingIsAConnectionWithItsReason() {
        composeRule.setContent { connections() }
        composeRule.onNodeWithText("Tasker").assertExists()
        composeRule.onNodeWithText(needsText).assertExists()
    }

    /** The built-in plugins are Connections in App settings: My plugins lists none of them. */
    @Test fun myPluginsHasNoBuiltInPlugin() {
        composeRule.setContent { list() }
        listOf("Home Assistant", "TRMNL", "Tasker").forEach { composeRule.onNodeWithText(it).assertDoesNotExist() }
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.misc_user_empty)).assertExists()
    }

    @Test fun theSwitchOnThePageMakesOneWrite() {
        val writes = mutableListOf<Boolean>()
        composeRule.setContent { details(on = false, onSwitch = { writes += it })() }
        composeRule.onNode(isToggleable()).performClick()
        assertEquals(listOf(true), writes)
    }

    @Test fun anUnmetDependencyShowsTheSwitchDisabledWithTheReasonAndOneAction() {
        val actions = mutableListOf<String>()
        var writes = 0
        composeRule.setContent { details(on = false, unmet = missing, onSwitch = { writes++ }, onAction = { actions += it.label })() }
        composeRule.onNode(isToggleable()).assertIsOff().assertIsNotEnabled().performClick()
        assertEquals(0, writes)
        composeRule.onAllNodesWithText(needsText).onFirst().assertExists()
        composeRule.onNodeWithText(installText).performClick()
        assertEquals(listOf("Install"), actions)
    }

    @Test fun anInstalledDependencyLeavesTheSwitchEnabled() {
        composeRule.setContent { details(on = false)() }
        composeRule.onNode(isToggleable()).assertIsEnabled()
        composeRule.onNodeWithText(installText).assertDoesNotExist()
    }

    @Test fun aSwitchThatDidNotTakeSaysWhyInline() {
        composeRule.setContent { details(on = false, save = SaveState.Failed("It did not start"))() }
        composeRule.onNodeWithText("It did not start").assertExists()
        // The header's indicator says it was not saved, with the reason.
        composeRule.onNodeWithTag("work-failed").assertExists()
    }

    // What it does, whether it is on, what it needs and the guide; under it "Data and permissions", always shown (no fold).
    @Test fun thePageReadsInSecondsAndTheRestIsOneTapAway() {
        composeRule.setContent { details(on = true)() }
        listOf(PluginDetails.description(ha), str(io.github.excusemi.pulsesquared.R.string.on) + ", connected", str(io.github.excusemi.pulsesquared.R.string.plugin_needs, PluginDetails.needs(ha)!!), str(io.github.excusemi.pulsesquared.R.string.misc_guide), str(io.github.excusemi.pulsesquared.R.string.misc_delete_data), "The plugin's own settings").forEach { composeRule.onNodeWithText(it).assertExists() }
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.misc_details)).assertDoesNotExist()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.misc_data_permissions), ignoreCase = true).performScrollTo().assertExists()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.detail_reads)).performScrollTo().assertExists()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.detail_everything), substring = true).assertExists()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.detail_all_controls)).assertExists()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.detail_about)).assertExists()
        composeRule.onNodeWithText("ExcuseMi", substring = true).assertExists()
        // A tap on the row opens the section, a second tap folds it.
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.detail_use_heart_rate)).assertDoesNotExist()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.detail_reads)).performScrollTo().performClick()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.detail_use_heart_rate)).assertExists()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.detail_reads)).performScrollTo().performClick()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.detail_use_heart_rate)).assertDoesNotExist()
    }

    @Test fun theGuideLinkOpensTheInfoUrl() {
        val opened = mutableListOf<String>()
        val handler = object : UriHandler { override fun openUri(uri: String) { opened += uri } }
        composeRule.setContent { CompositionLocalProvider(LocalUriHandler provides handler) { details(on = true)() } }
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.misc_guide)).performScrollTo().performClick()
        assertEquals(listOf(ha.infoUrl), opened)
    }

    // The short-text rule: every line on the page is one short line, except the description (2 or 3 sentences).
    @Test fun everyLineIsShort() {
        composeRule.setContent { details(on = true)() }
        openDetails()
        val texts = composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
            .flatMap { n -> n.config[SemanticsProperties.Text].map { it.text } }
            .filter { it != PluginDetails.description(ha) }
        assertTrue(texts.isNotEmpty())
        val long = texts.filter { t -> t.lines().any { it.length > 80 || Regex("""[.!?] [A-Z]""").containsMatchIn(it) } }
        assertEquals("lines over the short-text rule", emptyList<String>(), long)
    }

}
