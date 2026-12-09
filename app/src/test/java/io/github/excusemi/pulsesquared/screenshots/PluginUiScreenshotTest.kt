package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.google.gson.Gson
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginCard
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginPreview
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginView
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsUi
import io.github.excusemi.pulsesquared.plugin.jsruntime.Manifest
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestParser
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginFiles
import io.github.excusemi.pulsesquared.plugin.jsruntime.StoredPlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.UiShown
import io.github.excusemi.pulsesquared.ui.plugins.PluginBlocks
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayPluginCard
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * A JS plugin's own blocks (ui.show), drawn by the app: a stress plugin's page (a value, the day's chart, a list of
 * moments, a note), a game's page (its last games and a button), and Today with one plugin's card. The texts are the
 * plugin's, so the test gives them in the run's language as a plugin's t() would.
 */
class PluginUiScreenshotTest : ScreenshotTest() {
    private val nl = System.getProperty("shots.locale").orEmpty() == "nl"
    private fun tr(en: String, dutch: String) = if (nl) dutch else en
    private val day = LocalDate.of(2026, 11, 24)
    private fun at(hour: Int, minute: Int = 0): Long = day.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** A day from 07:00 to 21:00, a point every half hour: calm, a peak in the morning and one in the afternoon, a hole at lunch. */
    private val stressDay = (0..28).map { i ->
        val minutes = 7 * 60 + i * 30
        val y: Int? = when (i) {
            in 5..7 -> 55 + (i - 5) * 12
            in 10..11 -> null
            in 18..20 -> 48 + (20 - i) * 9
            else -> 22 + (i * 7) % 13
        }
        mapOf("t" to at(minutes / 60, minutes % 60), "y" to y)
    }

    private val stressBlocks = listOf(
        mapOf("type" to "value", "label" to "Stress", "value" to 42, "unit" to tr("of 100", "van 100"), "sub" to tr("Higher than your usual 31", "Hoger dan je gewone 31"), "tone" to "warn"),
        mapOf("type" to "chart", "label" to tr("Today", "Vandaag"), "kind" to "line", "points" to stressDay),
        mapOf(
            "type" to "list", "label" to tr("Moments", "Momenten"),
            "items" to listOf(
                mapOf("title" to "09:40", "sub" to tr("Sitting still, 96 bpm for 25 min", "Stilgezeten, 96 bpm gedurende 25 min"), "trailing" to "79"),
                mapOf("title" to "16:10", "sub" to tr("Sitting still, 91 bpm for 40 min", "Stilgezeten, 91 bpm gedurende 40 min"), "trailing" to "66"),
                mapOf("title" to "19:30", "sub" to tr("Sitting still, 88 bpm for 15 min", "Stilgezeten, 88 bpm gedurende 15 min"), "trailing" to "54"),
            ),
        ),
        mapOf("type" to "note", "text" to tr("From your heart rate above resting while the phone was still. Not a medical value.", "Uit je hartslag boven je rusthartslag terwijl de telefoon stillag. Geen medische waarde.")),
    )

    private val gameBlocks = listOf(
        mapOf("type" to "value", "label" to tr("Record", "Record"), "value" to "1:48", "unit" to "min", "sub" to tr("Fastest on 21 November", "Snelst op 21 november"), "tone" to "good"),
        mapOf("type" to "meter", "label" to tr("Wins this week", "Gewonnen deze week"), "value" to 3, "max" to 5),
        mapOf(
            "type" to "list", "label" to tr("Last games", "Laatste spellen"),
            "items" to listOf(
                mapOf("title" to tr("Today, 15:20", "Vandaag, 15:20"), "sub" to tr("12 of 15 right", "12 van 15 juist"), "trailing" to "2:31"),
                mapOf("title" to tr("Yesterday, 19:05", "Gisteren, 19:05"), "sub" to tr("7 of 15 right", "7 van 15 juist"), "trailing" to "1:52"),
                mapOf("title" to tr("Saturday, 11:40", "Zaterdag, 11:40"), "sub" to tr("Not finished", "Niet afgemaakt"), "trailing" to "5:00"),
            ),
        ),
        mapOf("type" to "button", "id" to "new_game", "label" to tr("New game", "Nieuw spel")),
    )

    private fun shown(blocks: List<Map<String, Any?>>): UiShown = Gson().newBuilder().serializeNulls().create().toJson(blocks).let { UiShown(it, JsUi.parse(it), today = true) }

    private fun view(id: String, name: String, blocks: List<Map<String, Any?>>, on: Boolean = true): JsPluginView {
        val text = "id: $id\nname: $name\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_VALUES_CHANGED]\n  timers: true\n  ui: [today]\n"
        return JsPluginView(
            StoredPlugin(id, PluginFiles(mapOf(Manifest.FILE to text, "index.js" to "on('WATCH_VALUES_CHANGED', () => {});")), on = on, approved = setOf("event:WATCH_VALUES_CHANGED", "timers", "ui:today")),
            (ManifestParser.parse(text) as ManifestResult.Ok).manifest,
            status = "On", stats = "12 runs today, 0.4 ms avg, 1.1 ms max", ui = shown(blocks),
        )
    }

    private val stress = view("stress", "Stress", stressBlocks)
    private val game = view("quiz", tr("Quiz", "Quiz"), gameBlocks)
    private val todayUi = TodayUi(steps = 6420, distanceKm = 4.8f, kcal = 310, activeMin = 52, hrNow = 68, hrRest = 54, hrMin = 49, hrMax = 131, battery = 83)
    private val cards = listOf(TodayPluginCard("jsruntime", PluginCard("stress", "Stress", stress.ui!!.blocks, userPlugin = "stress")))
    // Plugin cards start under Add a card: this one is added.
    private val added = io.github.excusemi.pulsesquared.ui.today.TodayCards.add(io.github.excusemi.pulsesquared.ui.today.TodayCards.STANDARD_LAYOUT, io.github.excusemi.pulsesquared.ui.today.TodayCards.plugin("jsruntime", "stress", "stress"))
    private val toTheCard = { composeRule.onNodeWithTag("today-plugin:stress").performScrollTo(); Unit }

    @Test fun stressLight() = snap("plugin_ui_stress", dark = false) { JsPluginPreview(stress) }
    @Test fun stressDark() = snap("plugin_ui_stress", dark = true) { JsPluginPreview(stress) }
    @Test fun gameLight() = snap("plugin_ui_game", dark = false) { JsPluginPreview(game) }
    @Test fun gameDark() = snap("plugin_ui_game", dark = true) { JsPluginPreview(game) }
    @Test fun todayLight() = snap("plugin_ui_today", dark = false, before = toTheCard) { TodayContent(todayUi, today = day, pluginCards = cards, layout = added) }
    @Test fun todayDark() = snap("plugin_ui_today", dark = true, before = toTheCard) { TodayContent(todayUi, today = day, pluginCards = cards, layout = added) }

    /** The card on Today shows the first three blocks (no note, the fourth) and a tap opens the plugin's page. */
    @Test fun theTodayCardOpensThePluginsPage() {
        val opened = mutableListOf<String>()
        composeRule.setContent { TodayContent(todayUi, today = day, pluginCards = cards, layout = added, onOpenPluginCard = { plugin, card -> opened += "$plugin/${card.userPlugin}" }) }
        composeRule.onNodeWithTag("today-plugin:stress").performScrollTo().performClick()
        assertEquals(listOf("jsruntime/stress"), opened)
    }

    /** A button is a tapped row that gives its id; without a listener (the plugin does not run) it cannot be tapped. */
    @Test fun aButtonGivesItsId() {
        val tapped = mutableListOf<String>()
        composeRule.setContent { androidx.compose.foundation.layout.Column { PluginBlocks(game.ui!!.blocks) { tapped += (it as io.github.excusemi.pulsesquared.plugin.api.UiEvent.Button).id } } }
        composeRule.onNodeWithTag("plugin-button:new_game").performClick()
        assertEquals(listOf("new_game"), tapped)
    }

    /** The switch and settings come first on the plugin's page, its blocks under them. */
    @Test fun theBlocksAreUnderTheSwitch() {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme { JsPluginPreview(game) } }
        val top = { tag: String -> composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top }
        org.junit.Assert.assertTrue(top("js-switch") < top("plugin-button:new_game"))
        composeRule.onAllNodesWithTag("plugin-button:new_game").assertCountEquals(1)
    }
}
