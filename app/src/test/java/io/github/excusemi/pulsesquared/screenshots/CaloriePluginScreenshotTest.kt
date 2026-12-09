package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import com.google.gson.GsonBuilder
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
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayPluginCard
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * The example calorie plugin (plugin interface 0.4.27) as the app draws it, at 360 dp, light, English and Dutch: its
 * page (fields, scan, lists with row menus, the two-series chart with a goal and ranges) and Today with its card under
 * the built-in steps card and its energy. Made-up meals and days; the texts are the plugin's (its manifest strings).
 */
@Config(qualifiers = "w360dp-h2200dp-420dpi")
class CaloriePluginScreenshotTest : ScreenshotTest() {
    private val day = LocalDate.of(2026, 12, 8)
    private fun at(d: LocalDate, hour: Int = 0, minute: Int = 0): Long = d.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun dutch() {
        RuntimeEnvironment.setQualifiers("+nl")
        io.github.excusemi.pulsesquared.i18n.AppLocale.current = io.github.excusemi.pulsesquared.plugin.api.PluginLocale.DEFAULT.copy(languageTags = listOf("nl"), appLanguage = "nl")
    }

    /** 30 made-up days: eaten around 2000 with a weekend bump, burned around 2300; today so far. */
    private fun series(): Pair<List<Map<String, Any?>>, List<Map<String, Any?>>> {
        val eaten = (29 downTo 0).map { i -> val d = day.minusDays(i.toLong()); mapOf("t" to at(d), "y" to if (i == 0) 1360 else 1850 + (i * 37) % 300 + (if (d.dayOfWeek.value >= 6) 350 else 0)) }
        val burned = (29 downTo 0).map { i -> val d = day.minusDays(i.toLong()); mapOf("t" to at(d), "y" to if (i == 0) 1520 else if (i == 12) null else 2180 + (i * 53) % 320) }
        return eaten to burned
    }

    private fun blocks(nl: Boolean): List<Map<String, Any?>> {
        fun tr(en: String, dutch: String) = if (nl) dutch else en
        val (eaten, burned) = series()
        val actions = listOf(mapOf("id" to "forget", "label" to tr("Forget", "Vergeten")))
        return listOf(
            mapOf("type" to "value", "label" to tr("Left today", "Over vandaag"), "value" to "640", "unit" to "kcal", "sub" to tr("Eaten 1,360 kcal · burned 1,520 kcal", "Gegeten 1.360 kcal · verbruikt 1.520 kcal")),
            mapOf("type" to "meter", "label" to tr("Eaten of 2,000 kcal", "Gegeten van 2.000 kcal"), "value" to 1360, "max" to 2000),
            mapOf(
                "type" to "chart", "label" to tr("Eaten and burned", "Gegeten en verbruikt"), "kind" to "bar", "yUnit" to "kcal",
                "series" to listOf(mapOf("label" to tr("Eaten", "Gegeten"), "points" to eaten), mapOf("label" to tr("Burned", "Verbruikt"), "points" to burned)),
                "goal" to mapOf("y" to 2000, "label" to tr("Goal", "Doel")), "ranges" to listOf("week", "month"), "range" to "week",
            ),
            mapOf("type" to "note", "text" to tr("Average this week: 2,045 kcal", "Gemiddeld deze week: 2.045 kcal")),
            mapOf("type" to "input", "id" to "quick", "label" to tr("Quick add", "Snel toevoegen"), "kind" to "number", "unit" to "kcal", "min" to 1, "max" to 5000, "step" to 1, "button" to tr("Add", "Toevoegen")),
            mapOf("type" to "scan", "id" to "barcode", "label" to tr("Scan a barcode", "Barcode scannen"), "formats" to listOf("ean13", "ean8", "upca", "upce", "qr")),
            mapOf(
                "type" to "list", "id" to "today", "label" to tr("Today", "Vandaag"),
                "items" to listOf(
                    mapOf("id" to "f3", "title" to tr("Pasta with vegetables", "Pasta met groenten"), "sub" to "12:40", "trailing" to "620 kcal", "actions" to listOf(mapOf("id" to "remove", "label" to tr("Remove", "Verwijderen")))),
                    mapOf("id" to "f2", "title" to tr("Sparkling lemon", "Bruisende citroen"), "sub" to "10:15", "trailing" to "139 kcal", "actions" to listOf(mapOf("id" to "remove", "label" to tr("Remove", "Verwijderen")))),
                    mapOf("id" to "f1", "title" to tr("Oat porridge", "Havermoutpap"), "sub" to "07:30", "trailing" to "601 kcal", "actions" to listOf(mapOf("id" to "remove", "label" to tr("Remove", "Verwijderen")))),
                ),
            ),
            mapOf(
                "type" to "list", "id" to "often", "label" to tr("Often", "Vaak"),
                "items" to listOf(
                    mapOf("id" to "r1", "title" to tr("Oat porridge", "Havermoutpap"), "sub" to "1 · 601 kcal", "trailing" to "601 kcal", "actions" to actions),
                    mapOf("id" to "r2", "title" to tr("Apple", "Appel"), "sub" to "1 · 52 kcal", "trailing" to "52 kcal", "actions" to actions),
                ),
            ),
            mapOf("type" to "choice", "id" to "mode", "label" to tr("Goal", "Doel"), "options" to listOf(mapOf("id" to "fixed", "label" to tr("Fixed", "Vast")), mapOf("id" to "minus", "label" to tr("Burned minus", "Verbruik min"))), "value" to "fixed"),
            mapOf("type" to "input", "id" to "goal", "label" to tr("Goal per day", "Doel per dag"), "kind" to "number", "unit" to "kcal", "value" to 2000, "min" to 800, "max" to 6000, "step" to 50),
            mapOf("type" to "toggle", "id" to "reminder", "label" to tr("Remind me at 20:00 when nothing is entered", "Herinner me om 20:00 als er niets is ingevuld"), "value" to false),
        )
    }

    private fun view(nl: Boolean): JsPluginView {
        val text = "id: calories\nname: ${if (nl) "Calorieën" else "Calories"}\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_VALUES_CHANGED]\n  ui: [today]\n  food: write\n  history: [days, food]\n"
        val json = GsonBuilder().serializeNulls().create().toJson(blocks(nl))
        return JsPluginView(
            StoredPlugin("calories", PluginFiles(mapOf(Manifest.FILE to text, "index.js" to "on('WATCH_VALUES_CHANGED', () => {});")), on = true,
                approved = setOf("event:WATCH_VALUES_CHANGED", "ui:today", "food:write", "history:days", "history:food")),
            (ManifestParser.parse(text) as ManifestResult.Ok).manifest,
            status = if (nl) "Aan" else "On", stats = "", ui = UiShown(json, JsUi.parse(json), today = true),
        )
    }

    private val todayUi = TodayUi(steps = 7310, distanceKm = 5.4f, kcal = 410, activeMin = 58, hrNow = 66, hrRest = 55, hrMin = 50, hrMax = 128, battery = 78)

    private fun today(nl: Boolean) {
        val v = view(nl)
        val added = io.github.excusemi.pulsesquared.ui.today.TodayCards.add(io.github.excusemi.pulsesquared.ui.today.TodayCards.STANDARD_LAYOUT, io.github.excusemi.pulsesquared.ui.today.TodayCards.plugin("jsruntime", "calories", "calories"))
        val cards = listOf(TodayPluginCard("jsruntime", PluginCard("calories", v.manifest!!.name, v.ui!!.blocks, userPlugin = "calories")))
        snap(if (nl) "calories_today_nl" else "calories_today", dark = false, before = { composeRule.onNodeWithTag("today-plugin:calories").performScrollTo(); Unit }) {
            TodayContent(todayUi, today = day, pluginCards = cards, layout = added)
        }
    }

    @Test fun pageEnglish() = snap("calories_page", dark = false) { JsPluginPreview(view(false)) }
    @Test fun pageDutch() { dutch(); snap("calories_page_nl", dark = false) { JsPluginPreview(view(true)) } }
    @Test fun todayEnglish() = today(false)
    @Test fun todayDutch() { dutch(); today(true) }
}
