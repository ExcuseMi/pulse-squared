package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.gson.GsonBuilder
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginPreview
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginView
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsUi
import io.github.excusemi.pulsesquared.plugin.jsruntime.Manifest
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestParser
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginFiles
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginSettings
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.SettingField
import io.github.excusemi.pulsesquared.plugin.jsruntime.StoredPlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.UiShown
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A JS plugin's page in Dutch: the switch, then its settings, then what it shows, its data credit as the small last
 * line of that. Weather and Stress as the official ones draw them (their manifest strings), with made-up values.
 */
@Config(qualifiers = "w360dp-h1800dp-420dpi")
class PluginPageOrderScreenshotTest : ScreenshotTest() {
    private fun dutch() {
        RuntimeEnvironment.setQualifiers("+nl")
        io.github.excusemi.pulsesquared.i18n.AppLocale.current = io.github.excusemi.pulsesquared.plugin.api.PluginLocale.DEFAULT.copy(languageTags = listOf("nl"), appLanguage = "nl")
    }

    private fun view(id: String, name: String, fields: List<SettingField>, values: Map<String, Any?>, blocks: List<Map<String, Any?>>): JsPluginView {
        val text = "id: $id\nname: $name\nversion: 0.1.2\nspi: ${PluginApi.VERSION}\npermissions:\n  storage: true\n"
        val json = GsonBuilder().serializeNulls().create().toJson(blocks)
        return JsPluginView(
            StoredPlugin(id, PluginFiles(mapOf(Manifest.FILE to text, "index.js" to "")), on = true, approved = setOf("storage"), source = PluginSource(PluginSource.Kind.CHANNEL, channelUrl = io.github.excusemi.pulsesquared.plugin.jsruntime.Channels.OFFICIAL_ID)),
            (ManifestParser.parse(text) as ManifestResult.Ok).manifest,
            status = "Aan", stats = "Vandaag 12 keer gedraaid",
            settings = PluginSettings(fields, null, null, emptyList()), values = values,
            ui = UiShown(json, JsUi.parse(json), today = false),
        )
    }

    private val weather = view(
        "weather", "Weer",
        listOf(
            SettingField("morning", SettingField.Type.CHOICE, "Ochtendcheck om", "08:00", options = listOf("06:00", "07:00", "08:00", "09:00", "10:00"),
                description = "De regen of sneeuw van de rest van de dag, tot 22:00"),
            SettingField("say_dry", SettingField.Type.BOOLEAN, "Ook melden als het droog blijft", false,
                description = "In de ochtendcheck Droog de hele dag als er geen regen of sneeuw komt"),
            SettingField("how_early", SettingField.Type.CHOICE, "Hoe vroeg voor regen", "60 min", options = listOf("15 min", "30 min", "60 min"),
                description = "Regen op komst meldt regen of sneeuw zo lang voordat het begint (08:00 tot 22:00), en Het gaat zo regenen gaat dan af"),
        ),
        mapOf("morning" to "08:00", "say_dry" to false, "how_early" to "30 min"),
        listOf(
            mapOf("type" to "value", "label" to "Nu", "value" to "7°", "sub" to "Verwachting van 14:05"),
            mapOf("type" to "list", "label" to "Voorwaarden", "items" to listOf(
                "Regen binnen 15 min" to "Nee", "Regen binnen 30 min" to "Nee", "Regen binnen 60 min" to "Ja", "Kouder dan 5 °C (41 °F)" to "Nee",
                "Winderig (windstoten vanaf 50 km/u)" to "Nee", "Luchtkwaliteit slecht of erger" to "Nee", "Veel pollen (elke soort)" to "Onbekend",
            ).map { (t, v) -> mapOf("title" to t, "trailing" to v) }),
            mapOf("type" to "note", "text" to "Weergegevens van Open-Meteo.com"),
        ),
    )

    private val stress = view(
        "stress", "Stress",
        listOf(
            SettingField("energy", SettingField.Type.BOOLEAN, "Energie", true, description = "Een niveau van 0 tot 100 dat een goede nacht aanvult en dat beweging en stress verbruiken"),
            SettingField("prompt", SettingField.Type.BOOLEAN, "Ademhalingsmelding op het horloge", false,
                description = "Na een tijd hoge stress terwijl je stilzit. Niet 's nachts, tijdens het rijden of als je slaapt, hooguit eens per 2 uur"),
            SettingField("prompt_minutes", SettingField.Type.CHOICE, "Eerst zoveel minuten hoge stress", "20", options = listOf("10", "15", "20", "30", "45"),
                description = "Hoe lang de stress duurt voor de melding"),
        ),
        mapOf("energy" to true, "prompt" to false, "prompt_minutes" to "20"),
        listOf(
            mapOf("type" to "value", "label" to "Energie", "value" to 64, "sub" to "Begon op 82 · stress vandaag 38 min"),
            mapOf("type" to "value", "label" to "Stress vandaag", "value" to 38, "unit" to "min", "sub" to "Nu: rustig"),
            mapOf("type" to "note", "text" to "Geschat uit je hartslag als je stilzit: hoe ver die boven je rusthartslag ligt. Bewegen en de 15 min erna tellen niet mee. Geen medische meting."),
            mapOf("type" to "note", "text" to "Energie is een schatting uit je hartslag, beweging en nacht, geen meting. Slaap en rustige momenten vullen het aan; beweging en stress kosten energie."),
        ),
    )

    private fun top(text: String): Float = composeRule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top

    @Test fun weatherDutch() {
        dutch()
        snap("plugin_page_weather_nl", dark = false) { JsPluginPreview(weather) }
        // The switch, then its settings, then what it shows, the credit last of that.
        assertTrue(top("Aan") < top("Ochtendcheck om"))
        assertTrue(top("Hoe vroeg voor regen") < top("Verwachting van 14:05"))
        assertTrue(top("Veel pollen (elke soort)") < top("Weergegevens van Open-Meteo.com"))
    }

    /** After a restore: off and not approved, it says it waits for approval (no error), and the switch asks for it. */
    @Test fun weatherRestoredDutch() {
        dutch()
        val waits = "Uit: wacht opnieuw op je toestemming, zet hem aan om toe te staan"
        val restored = weather.copy(stored = weather.stored.copy(on = false, approved = emptySet()), status = waits, note = waits, offLine = waits)
        snap("plugin_page_weather_restored_nl", dark = false) { JsPluginPreview(restored) }
        composeRule.onNodeWithText(waits).assertExists()
        composeRule.onNodeWithTag("js-switch").performClick()
        composeRule.onNodeWithText("Toestaan en aanzetten").assertExists()
    }

    @Test fun stressDutch() {
        dutch()
        snap("plugin_page_stress_nl", dark = false) { JsPluginPreview(stress) }
        assertTrue(top("Eerst zoveel minuten hoge stress") < top("Nu: rustig"))
    }
}
