package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginPreview
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginView
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestParser
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginFiles
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginSettings
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.SettingField
import io.github.excusemi.pulsesquared.plugin.jsruntime.StoredPlugin
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * A JS plugin with a required setting that is empty (plugin interface 0.4.23): the switch is disabled and says which
 * field, the field is marked, and a tap on the switch row brings it into view.
 */
class JsPluginRequiredScreenshotTest : ScreenshotTest() {
    private val manifest = """
        id: github_notifications
        name: GitHub notifications
        version: 0.2.1
        spi: ${io.github.excusemi.pulsesquared.plugin.api.PluginApi.VERSION}
        permissions:
          actions: [watch.notify]
    """.trimIndent()
    private val m = (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest
    private val token = SettingField("token", SettingField.Type.SECRET, "GitHub token", "", description = "A fine-grained token, or a classic one with the notifications scope.", required = true)
    private val own = listOf(
        SettingField("participating", SettingField.Type.BOOLEAN, "Only where I take part", true),
        SettingField("skip_repos", SettingField.Type.TEXT, "Skip these repositories", ""),
        token,
    )
    private fun view(line: String) = JsPluginView(
        StoredPlugin("github_notifications", PluginFiles(mapOf("manifest.yaml" to manifest, "index.js" to "")), on = false, approved = setOf("watch.notify"), source = PluginSource.folder("github_notifications")),
        m, status = "Off", stats = "No runs today",
        settings = PluginSettings(own, null, null, emptyList()),
        values = mapOf("participating" to true, "skip_repos" to "", "token" to ""),
        missing = token, missingLine = line,
    )
    private val en = view("Fill in GitHub token first")
    private val nl = view("Vul eerst GitHub token in")

    private fun tapSwitchRow() { composeRule.onNodeWithTag("js-switch-line", useUnmergedTree = true).performClick(); composeRule.waitForIdle() }

    @Test fun light() = snap("js_plugin_required", dark = false) { JsPluginPreview(en) }
    @Test fun dark() = snap("js_plugin_required", dark = true) { JsPluginPreview(en) }
    @Test @Config(qualifiers = "+nl") fun dutch() = snap("js_plugin_required_nl", dark = false) { JsPluginPreview(nl) }
    @Test fun scrolledToTheField() = snap("js_plugin_required_scrolled", dark = false, ::tapSwitchRow) { JsPluginPreview(en) }

    @Test fun theSwitchWaitsAndATapShowsTheField() {
        composeRule.setContent { JsPluginPreview(en) }
        composeRule.onNodeWithTag("js-switch").assertIsNotEnabled()
        tapSwitchRow()
        composeRule.onNodeWithTag("setting-missing:token").assertIsDisplayed()
    }
}
