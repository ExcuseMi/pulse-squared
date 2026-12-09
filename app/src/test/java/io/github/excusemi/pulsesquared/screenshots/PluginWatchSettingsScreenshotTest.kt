package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginPreview
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginView
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestParser
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginFiles
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginSettings
import io.github.excusemi.pulsesquared.plugin.jsruntime.SettingField
import io.github.excusemi.pulsesquared.plugin.jsruntime.StoredPlugin
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * A plugin's settings that each watch has its own of (the Stress plugin with several watches): one group per watch,
 * named after it, with each setting as a row of its own (its title and line, its switch or value) under it.
 */
class PluginWatchSettingsScreenshotTest : ScreenshotTest() {
    private val manifest = "id: stress\nname: Stress\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\nbeta: true\npermissions:\n  actions: [watch.notify]\n"
    private val m = (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest
    private val own = listOf(
        SettingField("energy", SettingField.Type.BOOLEAN, "energy_setting", true, description = "energy_setting_description"),
        SettingField("prompt", SettingField.Type.BOOLEAN, "prompt_setting", false, description = "prompt_setting_description"),
        SettingField("prompt_minutes", SettingField.Type.CHOICE, "prompt_minutes_setting", "20", options = listOf("10", "15", "20", "30", "45"), description = "prompt_minutes_description"),
    )
    private val en = mapOf(
        "energy_setting" to "Energy level",
        "energy_setting_description" to "A level from 0 to 100 that a good night fills and activity and stress use",
        "prompt_setting" to "Breathing prompt on the watch",
        "prompt_setting_description" to "After a while of high stress while you sit still. Not at night, while driving or asleep, at most once every 2 hours",
        "prompt_minutes_setting" to "Minutes of high stress first",
        "prompt_minutes_description" to "How long the stress lasts before the prompt",
    )
    private val nl = mapOf(
        "energy_setting" to "Energie",
        "energy_setting_description" to "Een niveau van 0 tot 100 dat een goede nacht aanvult en dat beweging en stress verbruiken",
        "prompt_setting" to "Ademhalingsmelding op het horloge",
        "prompt_setting_description" to "Na een tijd hoge stress terwijl je stilzit. Niet 's nachts, tijdens het rijden of als je slaapt, hooguit eens per 2 uur",
        "prompt_minutes_setting" to "Eerst zoveel minuten hoge stress",
        "prompt_minutes_description" to "Hoe lang de stress duurt voor de melding",
    )
    private val a = "gshock-aaaaaaaaaaaa"
    private val b = "gshock-bbbbbbbbbbbb"

    private fun view(watches: List<Pair<String, String>>, dutch: Boolean = false, settings: PluginSettings = PluginSettings(own, null, null, emptyList()).forInstances()) = JsPluginView(
        StoredPlugin("stress", PluginFiles(mapOf("manifest.yaml" to manifest, "index.js" to "")), on = true, approved = setOf("watch.notify")),
        m, status = "On", stats = "3 runs today",
        settings = settings,
        values = mapOf(
            "energy" to watches.associate { it.first to true },
            "prompt" to watches.associate { it.first to (it.first == a) },
            "prompt_minutes" to watches.associate { it.first to (if (it.first == a) "20" else "30") },
        ),
        label = { k -> (if (dutch) nl else en)[k] ?: k },
        watches = watches,
    )
    private val one = listOf(a to "GBX-H5600")
    private val two = listOf(a to "GBX-H5600", b to "DW-H5600")

    private fun toSettings() { composeRule.onAllNodesWithTag("setting:prompt@$a")[0].performScrollTo() }
    private fun toSecond() { composeRule.onAllNodesWithTag("setting:prompt@$b")[0].performScrollTo() }

    @Test fun oneWatchLight() = snap("plugin_watch_settings_one", dark = false, ::toSettings) { JsPluginPreview(view(one)) }
    @Test fun oneWatchDark() = snap("plugin_watch_settings_one", dark = true, ::toSettings) { JsPluginPreview(view(one)) }
    @Test @Config(qualifiers = "+nl") fun oneWatchDutch() = snap("plugin_watch_settings_one_nl", dark = false, ::toSettings) { JsPluginPreview(view(one, dutch = true)) }
    @Test fun twoWatchesLight() = snap("plugin_watch_settings_two", dark = false, ::toSecond) { JsPluginPreview(view(two)) }
    @Test @Config(qualifiers = "+nl") fun twoWatchesDutch() = snap("plugin_watch_settings_two_nl", dark = false, ::toSecond) { JsPluginPreview(view(two, dutch = true)) }

    /** One watch: one group named after it; each row is the setting itself, not the watch. */
    @Test fun oneWatchIsOneGroupOfSettingRows() {
        composeRule.setContent { JsPluginPreview(view(one)) }
        composeRule.onAllNodesWithTag("watch-settings:$a").assertCountEquals(1)
        composeRule.onAllNodesWithText("SETTINGS FOR GBX-H5600").assertCountEquals(1)
        // The watch's name only in the group's label, never as a row.
        composeRule.onAllNodesWithText("GBX-H5600").assertCountEquals(0)
        composeRule.onAllNodesWithText("Breathing prompt on the watch").assertCountEquals(1)
        // A choice is one row with its value; its options only in the list a tap opens.
        composeRule.onAllNodesWithTag("setting:prompt_minutes@$a=45").assertCountEquals(0)
        composeRule.onNodeWithTag("setting:prompt_minutes@$a").performScrollTo().performClick()
        composeRule.onNodeWithTag("setting:prompt_minutes@$a=45").assertIsDisplayed()
    }

    /** Two watches: a group each, the same settings under both. */
    @Test fun twoWatchesAreAGroupEach() {
        composeRule.setContent { JsPluginPreview(view(two)) }
        composeRule.onAllNodesWithText("SETTINGS FOR GBX-H5600").assertCountEquals(1)
        composeRule.onAllNodesWithText("SETTINGS FOR DW-H5600").assertCountEquals(1)
        composeRule.onAllNodesWithText("Breathing prompt on the watch").assertCountEquals(2)
        composeRule.onAllNodesWithTag("setting:prompt@$a").assertCountEquals(1)
        composeRule.onAllNodesWithTag("setting:prompt@$b").assertCountEquals(1)
    }

    /** A setting shared by all watches stays in the plain Settings group above the watches' groups. */
    @Test fun aSharedSettingStaysInThePlainGroup() {
        val shared = SettingField("units", SettingField.Type.CHOICE, "Units", "min", options = listOf("min", "h"), shared = true)
        composeRule.setContent { JsPluginPreview(view(two, settings = PluginSettings(listOf(shared) + own, null, null, emptyList()).forInstances())) }
        composeRule.onAllNodesWithTag("plain-settings").assertCountEquals(1)
        composeRule.onAllNodesWithText("Units").assertCountEquals(1)
        composeRule.onAllNodesWithText("SETTINGS").assertCountEquals(1)
    }
}
