package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginPreview
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginView
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestParser
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginFiles
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginSettings
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.SettingField
import io.github.excusemi.pulsesquared.plugin.jsruntime.StoredPlugin
import org.junit.Assert.assertEquals
import org.junit.Test

/** A JS plugin's page with its settings and its pack's variables: typed fields, and a switch only for a true on/off. */
class JsPluginSettingsScreenshotTest : ScreenshotTest() {
    private val manifest = """
        id: arrive
        name: Arrive
        version: 0.2.0
        spi: ${io.github.excusemi.pulsesquared.plugin.api.PluginApi.VERSION}
        permissions:
          events: [HOME_ENTERED]
          actions: [watch.notify]
    """.trimIndent()
    private val m = (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest
    private val own = listOf(
        SettingField("greeting", SettingField.Type.TEXT, "Greeting", "Welcome home"),
        SettingField("goal", SettingField.Type.NUMBER, "Step goal", 8000, min = 1000.0, max = 20000.0),
        SettingField("loud", SettingField.Type.BOOLEAN, "Vibrate as well", false),
        SettingField("style", SettingField.Type.CHOICE, "Message", "short", options = listOf("short", "long"), description = "How much the watch shows"),
    )
    private val vars = listOf(SettingField("city", SettingField.Type.TEXT, "Home town", "Oakvale"))
    private val view = JsPluginView(
        StoredPlugin("trip__arrive", PluginFiles(mapOf("manifest.yaml" to manifest, "index.js" to "")), on = true, approved = setOf("event:HOME_ENTERED", "watch.notify"), source = PluginSource.folder("trip/arrive")),
        m, status = "On", stats = "No runs today",
        settings = PluginSettings(own, "trip", "Trip", vars),
        values = mapOf("greeting" to "Welcome home", "goal" to 9000, "loud" to true, "style" to "long", "city" to "Bruges"),
    )

    // Calendar settings: picked from the shared calendars, by name, with where each comes from and the Work mark.
    private val shared = listOf(
        io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo("phone:1", "Family", io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource.PHONE),
        io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo("phone:2", "Office", io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource.PHONE, work = true),
        io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo("link:l1", "Bins", io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource.LINK),
    )
    private val calendarFields = listOf(
        SettingField("only", SettingField.Type.CALENDARS, "Only these calendars", emptyList<String>(), description = "None picked means all shared calendars."),
        SettingField("main", SettingField.Type.CALENDAR, "Calendar for the day's first event", ""),
    )
    private val calendarView = view.copy(
        settings = PluginSettings(calendarFields, null, null, emptyList()),
        values = mapOf("only" to listOf("phone:2", "link:l1"), "main" to "phone:1"),
    )
    private fun toPicker() { composeRule.onAllNodesWithTag("setting:main=link:l1")[0].performScrollTo() }

    @Test fun calendarsLight() = snap("js_plugin_settings_calendars", dark = false, ::toPicker) { JsPluginPreview(calendarView, shared) }
    @Test fun calendarsDark() = snap("js_plugin_settings_calendars", dark = true, ::toPicker) { JsPluginPreview(calendarView, shared) }
    @Test fun calendarsNoneSharedLight() = snap("js_plugin_settings_calendars_none", dark = false, { composeRule.onAllNodesWithTag("setting:main-empty")[0].performScrollTo() }) {
        JsPluginPreview(calendarView.copy(values = mapOf("only" to emptyList<String>(), "main" to "")))
    }

    @Test fun severalCalendarsAreCheckBoxesOneIsARadioButtonWithNone() {
        composeRule.setContent { JsPluginPreview(calendarView, shared) }
        val checked = { tag: String -> composeRule.onAllNodesWithTag(tag)[0].fetchSemanticsNode().config[SemanticsProperties.Selected] }
        assertEquals(listOf(false, true, true), listOf("phone:1", "phone:2", "link:l1").map { checked("setting:only=$it") })
        assertEquals(listOf(false, true, false, false), listOf("", "phone:1", "phone:2", "link:l1").map { checked("setting:main=$it") })
        val role = { tag: String -> composeRule.onAllNodesWithTag(tag)[0].fetchSemanticsNode().config[SemanticsProperties.Role] }
        assertEquals(Role.Checkbox, role("setting:only=phone:1"))
        assertEquals(Role.RadioButton, role("setting:main=phone:1"))
    }

    private fun scrolled() { composeRule.onAllNodesWithTag("setting:city")[0].performScrollTo() }

    @Test fun light() = snap("js_plugin_settings", dark = false, ::scrolled) { JsPluginPreview(view) }
    @Test fun dark() = snap("js_plugin_settings", dark = true, ::scrolled) { JsPluginPreview(view) }

    @Test fun onlyTheBooleanIsASwitchAChoiceShowsItsValues() {
        composeRule.setContent { JsPluginPreview(view) }
        // The plugin's own on/off switch and the boolean setting: no other switch on the page.
        val switch = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        val switches = composeRule.onAllNodes(switch).fetchSemanticsNodes().map { n -> n.config.firstOrNull { it.key == SemanticsProperties.TestTag }?.value as String? }
        assertEquals(listOf("js-switch", "setting:loud"), switches)
        // A choice is one row with its value; a tap opens its options as radio buttons.
        val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        composeRule.onAllNodes(radio).assertCountEquals(0)
        composeRule.onAllNodesWithTag("setting:style")[0].performScrollTo().performClick()
        composeRule.onAllNodes(radio).assertCountEquals(2)
        composeRule.onAllNodesWithTag("setting:style=short").assertCountEquals(1)
        composeRule.onAllNodesWithTag("setting:style=long").assertCountEquals(1)
        composeRule.onAllNodesWithTag("setting:greeting").assertCountEquals(1)
        composeRule.onAllNodesWithTag("setting:goal").assertCountEquals(1)
    }
}
