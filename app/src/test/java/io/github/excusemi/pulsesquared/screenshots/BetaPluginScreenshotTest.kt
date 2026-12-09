package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginCard
import io.github.excusemi.pulsesquared.plugin.api.UiBlock
import io.github.excusemi.pulsesquared.plugin.api.UserPluginRow
import io.github.excusemi.pulsesquared.plugin.jsruntime.CatalogEntry
import io.github.excusemi.pulsesquared.plugin.jsruntime.DocsExample
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginPreview
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginView
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestParser
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginFiles
import io.github.excusemi.pulsesquared.plugins.ui.AvailableList
import io.github.excusemi.pulsesquared.plugins.ui.OwnRow
import io.github.excusemi.pulsesquared.plugins.ui.PluginsContent
import io.github.excusemi.pulsesquared.plugins.ui.UserRow
import io.github.excusemi.pulsesquared.ui.plugins.PluginTodayCard
import org.junit.Test
import org.robolectric.annotation.Config

/** A plugin marked beta (made up: Breath pace): its mark in the lists, on its page with the one line, and on its Today card. 360 dp. */
@Config(qualifiers = "w360dp-h800dp-420dpi")
class BetaPluginScreenshotTest : ScreenshotTest() {
    private fun manifest(id: String, name: String, beta: Boolean) =
        (ManifestParser.parse("id: $id\nname: $name\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\ndescription: Counts your slow breaths after a stressful hour.\n" + (if (beta) "beta: true\n" else "")) as ManifestResult.Ok).manifest
    private val users = listOf(
        UserRow("jsruntime", UserPluginRow("breath_pace", "Breath pace", "On", true, beta = true)),
        UserRow("jsruntime", UserPluginRow("button_note", "Button note", "On", true)),
    )
    private val available = AvailableList(listOf(
        CatalogEntry("sleep_debt", manifest("sleep_debt", "Sleep debt", beta = true), PluginFiles(emptyMap()), "sleep_debt").texts("en"),
        CatalogEntry("tide_alarm", manifest("tide_alarm", "Tide alarm", beta = false), PluginFiles(emptyMap()), "tide_alarm").texts("en"),
    ))
    private val view = JsPluginView(DocsExample.plugin.copy(id = "breath_pace", on = true), manifest("breath_pace", "Breath pace", beta = true), status = "On", stats = "Not run today")
    private val card = PluginCard("breath_pace", "Breath pace", listOf(UiBlock.Value("Slow breaths", "12", sub = "since 14:00")), userPlugin = "breath_pace", beta = true)

    private val list = @androidx.compose.runtime.Composable { PluginsContent(emptyList(), users = users, own = listOf(OwnRow("jsruntime")), host = "jsruntime", available = available) }
    private val page = @androidx.compose.runtime.Composable { JsPluginPreview(view) }
    private val today = @androidx.compose.runtime.Composable { Column(Modifier.padding(16.dp)) { PluginTodayCard(card) {} } }

    @Test fun listLight() = snap("beta_plugins_list", dark = false) { list() }
    @Test @Config(qualifiers = "+nl") fun listDutchLight() = snap("beta_plugins_list_nl", dark = false) { list() }
    @Test fun pageLight() = snap("beta_plugin_page", dark = false) { page() }
    @Test @Config(qualifiers = "+nl") fun pageDutchLight() = snap("beta_plugin_page_nl", dark = false) { page() }
    @Test fun todayLight() = snap("beta_plugin_today", dark = false) { today() }
    @Test @Config(qualifiers = "+nl") fun todayDutchLight() = snap("beta_plugin_today_nl", dark = false) { today() }

    /** Beta shows by the beta plugins only: the installed one and the available one, not the others. */
    @Test fun onlyBetaPluginsCarryTheMark() {
        composeRule.setContent { list() }
        composeRule.onAllNodesWithTag("beta-mark", useUnmergedTree = true).fetchSemanticsNodes().size.let { assert(it == 2) { "beta marks: $it" } }
    }

    @Test fun theBetaPageSaysItsNumbersMayChange() {
        composeRule.setContent { page() }
        composeRule.onNodeWithTag("beta-line", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("beta-mark", useUnmergedTree = true).assertExists()
    }
}
