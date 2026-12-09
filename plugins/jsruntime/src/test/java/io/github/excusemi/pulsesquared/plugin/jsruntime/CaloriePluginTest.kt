package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.DayRecord
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.ScanFormat
import io.github.excusemi.pulsesquared.plugin.api.UiBlock
import io.github.excusemi.pulsesquared.plugin.api.UiEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * The example calorie plugin (test resources calorie-plugin/calories, plugin interface 0.4.27) runs: quick add, a
 * barcode looked up at Open Food Facts (a made-up product) and added as one portion, a QR code with an energy, a row
 * removed; what was eaten is the app's food, the chart has eaten and burned (the watch's total, nothing added) with the
 * goal, the Today card its first 3.
 */
class CaloriePluginTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val changed = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_VALUES_CHANGED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    companion object {
        private fun resource(name: String): String =
            CaloriePluginTest::class.java.classLoader!!.getResource("calorie-plugin/calories/$name")!!.readText()

        /** The example as a stored plugin, every permission it asks for approved. */
        fun stored(): StoredPlugin {
            val manifest = resource(Manifest.FILE)
            val m = (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest
            return StoredPlugin(m.id, PluginFiles(mapOf(Manifest.FILE to manifest, "index.js" to resource("index.js"))), on = true, approved = m.permissions.toSet())
        }

        /** A made-up product of Open Food Facts: 42 kcal per 100 g, a 330 g serving. */
        const val PRODUCT = """{"status":1,"product":{"product_name":"Sparkling lemon","serving_quantity":330,"nutriments":{"energy-kcal_100g":42}}}"""
    }

    @Test fun theExampleRuns() = runBlocking {
        val host = FakeHost()
        val today = LocalDate.now()
        host.historyAnswer = { _, kind, _ ->
            when (kind) {
                DataKind.Food -> PluginResult.Ok(host.food.values.sortedBy { it.time })
                DataKind.Days -> PluginResult.Ok((1..29).map { DayRecord(today.minusDays(it.toLong()), kcal = 600 + it * 10, eatenKcal = 1800 + it * 5) })
                else -> PluginResult.Ok(emptyList())
            }
        }
        val asked = java.util.concurrent.CopyOnWriteArrayList<FetchRequest>()
        UserPluginStore(host.storage()).save(stored())
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.services = JsServices({ r -> asked += r; FetchResponse(200, mapOf("content-type" to "application/json"), PRODUCT) })
        rt.activate(host)

        fun blocks(): List<UiBlock> = rt.views["calories"]?.ui?.blocks.orEmpty()
        fun waitFor(what: String, ok: () -> Boolean) {
            val end = System.currentTimeMillis() + 5_000
            while (!ok()) {
                assertTrue("$what; status: ${rt.views["calories"]?.status}; runs: ${rt.views["calories"]?.runs?.map { it.lines + listOfNotNull(it.error) }}", System.currentTimeMillis() < end)
                Thread.sleep(20)
            }
        }

        rt.onEvent(changed)
        waitFor("the first show") { blocks().any { it is UiBlock.Chart } }
        val chart = blocks().filterIsInstance<UiBlock.Chart>().single()
        assertEquals(2, chart.series.size)
        assertEquals(30, chart.series[0].points.size)
        assertEquals(2000.0, chart.goal?.y)
        // Burned is the watch's total as it is: yesterday's 610 with no resting estimate added on top.
        assertEquals(610.0, chart.series[1].points[28].y)
        assertEquals(listOf("value", "meter", "chart"), rt.ui.todayCards().single().blocks.take(3).map { it.javaClass.simpleName.lowercase() })

        rt.uiEvent("calories", UiEvent.Input("quick", 250.0))
        waitFor("the quick add") { host.food.size == 1 }

        rt.uiEvent("calories", UiEvent.Scan("barcode", "5400000000001", ScanFormat.EAN13))
        waitFor("the product") { blocks().any { it is UiBlock.Choice && it.id == "portion" } }
        assertEquals("PulseSquared-calories/0.1.0 (example plugin)", asked.single().headers["User-Agent"])
        assertTrue(asked.single().url.startsWith("https://world.openfoodfacts.org/api/v2/product/5400000000001.json"))
        rt.uiEvent("calories", UiEvent.Choice("portion", "portion"))
        waitFor("the portion") { host.food.size == 2 }
        assertEquals(listOf(250.0, 139.0), host.food.values.sortedBy { it.time }.map { it.kcal })
        assertEquals("Sparkling lemon", host.food.values.maxBy { it.time }.name)

        // Looked up once: the second scan is the cached product.
        rt.uiEvent("calories", UiEvent.Scan("barcode", "5400000000001", ScanFormat.EAN13))
        waitFor("the cached product") { blocks().any { it is UiBlock.Choice && it.id == "portion" } }
        assertEquals(1, asked.size)

        rt.uiEvent("calories", UiEvent.Scan("barcode", "kcal:120", ScanFormat.QR))
        waitFor("the QR code") { host.food.size == 3 }

        val recent = { blocks().filterIsInstance<UiBlock.Rows>().firstOrNull { it.id == "recent" } }
        waitFor("the recent list") { recent()?.items?.any { it.title == "Sparkling lemon" } == true }
        val first = host.food.values.minBy { it.time }.id
        waitFor("today's list") { blocks().filterIsInstance<UiBlock.Rows>().any { it.id == "today" && it.items.size == 3 } }
        rt.uiEvent("calories", UiEvent.Item("today", first, "remove"))
        waitFor("the removal") { host.food.size == 2 && first !in host.food }
        assertTrue(host.food.values.all { it.plugin == "js:calories" })
        assertTrue(rt.views["calories"]?.runs.orEmpty().none { it.error != null })
    }
}
