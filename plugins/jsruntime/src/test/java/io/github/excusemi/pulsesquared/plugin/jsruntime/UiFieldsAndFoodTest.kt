package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.ChartRange
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.FoodRecord
import io.github.excusemi.pulsesquared.plugin.api.InputType
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginFormat
import io.github.excusemi.pulsesquared.plugin.api.PluginLocale
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.ScanFormat
import io.github.excusemi.pulsesquared.plugin.api.UiBlock
import io.github.excusemi.pulsesquared.plugin.api.UiEvent
import io.github.excusemi.pulsesquared.plugin.api.UiOption
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Plugin interface 0.4.27: the field blocks (input, choice, toggle, scan, list rows with ids and actions), the chart's
 * series, goal and ranges, their ui:* events through the runtime, food.add / update / remove, format.energy and the
 * default User-Agent.
 */
class UiFieldsAndFoodTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val press = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private fun refusal(json: String): String? = runCatching { JsUi.parse(json) }.exceptionOrNull()?.also { assertTrue(it is JsRefused) }?.message

    @Test fun theFieldBlocksAreRead() {
        val blocks = JsUi.parse(
            """
            [
              { "type": "input", "id": "kcal", "label": "Quick add", "kind": "number", "unit": "kcal", "min": 1, "max": 5000, "step": 1, "button": "Add" },
              { "type": "input", "id": "day", "label": "Day", "kind": "date", "value": "2026-12-08" },
              { "type": "input", "id": "at", "label": "At", "kind": "time", "value": "20:00" },
              { "type": "input", "id": "name", "label": "Name", "kind": "text", "placeholder": "Apple" },
              { "type": "choice", "id": "mode", "label": "Goal", "options": [{ "id": "fixed", "label": "Fixed" }, { "id": "minus", "label": "Burned minus" }], "value": "fixed" },
              { "type": "toggle", "id": "remind", "label": "Remind me", "value": true },
              { "type": "scan", "id": "code", "label": "Scan", "formats": ["ean13", "qr"] },
              { "type": "list", "id": "today", "items": [{ "id": "f1", "title": "Apple", "trailing": "52 kcal", "actions": [{ "id": "remove", "label": "Remove" }] }] }
            ]
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                UiBlock.Input("kcal", "Quick add", InputType.NUMBER, null, "kcal", 1.0, 5000.0, 1.0, null, "Add"),
                UiBlock.Input("day", "Day", InputType.DATE, "2026-12-08"),
                UiBlock.Input("at", "At", InputType.TIME, "20:00"),
                UiBlock.Input("name", "Name", InputType.TEXT, placeholder = "Apple"),
                UiBlock.Choice("mode", "Goal", listOf(UiOption("fixed", "Fixed"), UiOption("minus", "Burned minus")), "fixed"),
                UiBlock.Toggle("remind", "Remind me", true),
                UiBlock.Scan("code", "Scan", setOf(ScanFormat.EAN13, ScanFormat.QR)),
                UiBlock.Rows(null, listOf(UiBlock.Rows.Item("Apple", null, "52 kcal", "f1", listOf(UiOption("remove", "Remove")))), "today"),
            ),
            blocks,
        )
    }

    @Test fun aChartTakesTwoSeriesAGoalAndRanges() {
        val chart = JsUi.parse(
            """[{ "type": "chart", "label": "Energy", "kind": "bar", "yUnit": "kcal", "goal": { "y": 2000, "label": "Goal" }, "ranges": ["week", "month"], "range": "week",
                 "series": [{ "label": "Eaten", "points": [{ "t": 1000, "y": 1800 }, { "t": 2000, "y": null }] }, { "label": "Burned", "points": [{ "t": 1000, "y": 2300 }, { "t": 2000, "y": 2100 }] }] }]""",
        ).single() as UiBlock.Chart
        assertEquals(listOf("Eaten", "Burned"), chart.series.map { it.label })
        assertEquals(UiBlock.Chart.Goal(2000.0, "Goal"), chart.goal)
        assertEquals(listOf(ChartRange.WEEK, ChartRange.MONTH), chart.ranges)
        assertEquals(ChartRange.WEEK, chart.range)
        assertEquals(listOf(null, 2100.0), chart.series.flatMap { it.points }.drop(1).map { it.y }.let { listOf(it[0], it[2]) })
    }

    @Test fun aBadFieldIsRefusedWithTheBlockAndTheField() {
        val series = """{ "label": "A", "points": [{ "t": 1, "y": 1 }] }"""
        val cases = mapOf(
            """[{"type":"input","id":"a","label":"A","kind":"colour"}]""" to "kind",
            """[{"type":"input","id":"a","label":"A","kind":"number","value":"x"}]""" to "value",
            """[{"type":"input","id":"a","label":"A","kind":"number","pattern":"x"}]""" to "unknown field pattern",
            """[{"type":"choice","id":"a","label":"A","options":[]}]""" to "options",
            """[{"type":"toggle","id":"a","label":"A","value":"yes"}]""" to "value",
            """[{"type":"scan","id":"a","label":"A","formats":["pdf417"]}]""" to "formats",
            """[{"type":"list","id":"l","items":[{"title":"a","id":"x","actions":[{"id":"r"}]}]}]""" to "actions",
            """[{"type":"chart","label":"C","kind":"bar","series":[$series,$series,$series]}]""" to "series",
            """[{"type":"chart","label":"C","kind":"bar","points":[{"t":1,"y":1}],"series":[$series]}]""" to "series",
            """[{"type":"chart","label":"C","kind":"bar","series":[$series,{ "label": "B", "points": [] }]}]""" to "series",
            """[{"type":"chart","label":"C","kind":"bar","points":[{"x":1,"y":1}],"ranges":["week"]}]""" to "ranges",
            """[{"type":"button","id":"a","label":"A"},{"type":"toggle","id":"a","label":"B"}]""" to "two blocks with the id a",
        )
        for ((json, field) in cases) {
            val why = refusal(json)
            assertTrue("$json: $why", why != null && field in why && "block" in why)
        }
        assertTrue(refusal("""[{"type":"gauge"}]""").orEmpty().contains("input, choice, toggle, scan"))
    }

    @Test fun aValueIsCheckedBeforeItIsDelivered() {
        val blocks = JsUi.parse(
            """[{ "type": "input", "id": "kcal", "label": "K", "kind": "number", "min": 1, "max": 5000 }, { "type": "input", "id": "day", "label": "D", "kind": "date" },
                { "type": "choice", "id": "mode", "label": "M", "options": [{ "id": "fixed", "label": "F" }] },
                { "type": "scan", "id": "code", "label": "S", "formats": ["ean13"] },
                { "type": "list", "id": "today", "items": [{ "id": "f1", "title": "Apple", "actions": [{ "id": "remove", "label": "Remove" }] }] }]""",
        )
        fun ok(e: UiEvent) = JsUi.eventOf(blocks, e, 5L).getOrThrow()
        fun no(e: UiEvent) = JsUi.eventOf(blocks, e, 5L).exceptionOrNull()?.message
        assertEquals(JsUi.INPUT_KIND, ok(UiEvent.Input("kcal", 250.0)).first)
        assertTrue(ok(UiEvent.Input("kcal", 250.0)).second.contains("\"value\":250.0"))
        assertEquals("kcal: above 5000", no(UiEvent.Input("kcal", 5001.0)))
        assertEquals("kcal: below 1", no(UiEvent.Input("kcal", 0.5)))
        assertTrue(ok(UiEvent.Input("day", "2026-12-08")).second.contains("2026-12-08"))
        assertTrue(no(UiEvent.Input("day", "8 Dec")).orEmpty().startsWith("day: not a date"))
        assertEquals("mode: no option minus", no(UiEvent.Choice("mode", "minus")))
        assertEquals("code: format QR", no(UiEvent.Scan("code", "x", ScanFormat.QR)))
        assertTrue(ok(UiEvent.Scan("code", "5449000000996", ScanFormat.EAN13)).second.contains("\"format\":\"ean13\""))
        assertEquals("today: row f1 has no action edit", no(UiEvent.Item("today", "f1", "edit")))
        assertTrue(ok(UiEvent.Item("today", "f1", "remove")).second.let { "\"list\":\"today\"" in it && "\"action\":\"remove\"" in it })
        assertEquals("no toggle t", no(UiEvent.Toggle("t", true)))
    }

    // Through the runtime: each kind reaches its handler with its fields.

    private fun stored(code: String, extra: String = "", approved: Set<String> = emptySet()) = StoredPlugin(
        "meal",
        PluginFiles(
            mapOf(
                Manifest.FILE to "id: meal\nname: Meal\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_BUTTON_PRESSED]\n$extra",
                "index.js" to code,
            ),
        ),
        on = true, approved = setOf("event:WATCH_BUTTON_PRESSED") + approved,
    )

    private fun runtime(host: FakeHost, p: StoredPlugin): JsRuntimePlugin = runBlocking {
        UserPluginStore(host.storage()).save(p)
        JsRuntimePlugin(QuickJsEngine()) { 5_000L }.also { it.activate(host) }
    }

    private fun JsRuntimePlugin.logs(until: (List<String>) -> Boolean = { true }): List<String> {
        val end = System.currentTimeMillis() + 5_000
        while (true) {
            val all = views["meal"]?.runs.orEmpty().reversed().flatMap { r -> r.lines.filter { it.startsWith("log: ") }.map { it.removePrefix("log: ") } + listOfNotNull(r.error?.let { "error: $it" }) }
            if (until(all) || System.currentTimeMillis() > end) return all
            Thread.sleep(20)
        }
    }

    @Test fun eachEventReachesItsHandler() = runBlocking {
        val code = """
            on('WATCH_BUTTON_PRESSED', () => ui.show([
              { type: 'input', id: 'kcal', label: 'K', kind: 'number', min: 1, max: 5000 },
              { type: 'choice', id: 'mode', label: 'M', options: [{ id: 'fixed', label: 'F' }, { id: 'minus', label: 'B' }] },
              { type: 'toggle', id: 'remind', label: 'R', value: false },
              { type: 'list', id: 'today', items: [{ id: 'f1', title: 'Apple', actions: [{ id: 'remove', label: 'Remove' }] }] },
              { type: 'scan', id: 'code', label: 'S' },
            ]));
            on('ui:input', (e) => log('input ' + e.id + ' ' + e.value + ' ' + typeof e.value));
            on('ui:choice', (e) => log('choice ' + e.id + ' ' + e.value));
            on('ui:toggle', (e) => log('toggle ' + e.id + ' ' + e.value));
            on('ui:item', (e) => log('item ' + e.list + ' ' + e.id + ' ' + e.action));
            on('ui:scan', (e) => log('scan ' + e.id + ' ' + e.value + ' ' + e.format));
        """.trimIndent()
        val rt = runtime(FakeHost(), stored(code))
        rt.onEvent(press)
        rt.uiEvent("meal", UiEvent.Input("kcal", 250.0))
        rt.uiEvent("meal", UiEvent.Input("kcal", 9000.0))
        rt.uiEvent("meal", UiEvent.Choice("mode", "minus"))
        rt.uiEvent("meal", UiEvent.Toggle("remind", true))
        rt.uiEvent("meal", UiEvent.Item("today", "f1"))
        rt.uiEvent("meal", UiEvent.Item("today", "f1", "remove"))
        rt.uiEvent("meal", UiEvent.Scan("code", "5449000000996", ScanFormat.EAN13))
        assertEquals(
            listOf("input kcal 250 number", "choice mode minus", "toggle remind true", "item today f1 undefined", "item today f1 remove", "scan code 5449000000996 ean13"),
            rt.logs(),
        )
    }

    @Test fun foodIsWrittenAsThePluginsOwnAndReadBack() = runBlocking {
        val host = FakeHost()
        host.historyAnswer = { _, kind, _ -> if (kind == DataKind.Food) PluginResult.Ok(host.food.values.sortedBy { it.id }) else PluginResult.Ok(emptyList()) }
        host.food["x1"] = FoodRecord("x1", Instant.ofEpochMilli(1_000), 300.0, "Soup", plugin = "js:other")
        val code = """
            on('WATCH_BUTTON_PRESSED', async () => {
              const id = await food.add({ time: new Date(2_000), kcal: 250, name: 'Apple', amount: 1, unit: 'piece' });
              await food.update(id, { time: 2_000, kcal: 260, name: 'Apple' });
              try { await food.remove('x1'); } catch (e) { log(e.message); }
              const all = await history('food', { from: '2026-12-01', to: '2026-12-08' });
              log(all.map((f) => f.id + ' ' + f.kcal + ' ' + f.plugin + ' ' + f.time).join(', '));
              await food.remove(id);
              log('left ' + (await history('food', { from: '2026-12-01', to: '2026-12-08' })).length);
            });
        """.trimIndent()
        val rt = runtime(host, stored(code, "  history: [food]\n  food: write\n", setOf("history:food", "food:write")))
        rt.onEvent(press)
        assertEquals(
            listOf("food: no food entry x1 of this plugin", "f2 260 js:meal 2000, x1 300 js:other 1000", "left 1"),
            rt.logs { it.size >= 3 },
        )
    }

    @Test fun foodNeedsItsPermission() = runBlocking {
        val code = "on('WATCH_BUTTON_PRESSED', async () => { try { await food.add({ time: Date.now(), kcal: 1 }); } catch (e) { log(e.message); } });"
        val notDeclared = runtime(FakeHost(), stored(code))
        notDeclared.onEvent(press)
        assertEquals(listOf("not in manifest.yaml: permissions.food: write"), notDeclared.logs { it.isNotEmpty() })
        val notApproved = runtime(FakeHost(), stored(code, "  food: write\n"))
        notApproved.onEvent(press)
        assertEquals(listOf("not approved: food:write"), notApproved.logs { it.isNotEmpty() })
        val bad = (ManifestParser.parse("id: a\nname: A\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  food: read\n") as ManifestResult.Invalid).errors.single().toString()
        assertTrue(bad, "permissions.food" in bad)
        assertEquals(listOf("food:write"), (ManifestParser.parse("id: a\nname: A\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  food: write\n") as ManifestResult.Ok).manifest.permissions)
    }

    @Test fun energyInTheAppsUnitAndTheDefaultAgent() {
        val kcal = PluginLocale(listOf("en-GB"), units = mapOf("energy" to "kcal"))
        val kj = PluginLocale(listOf("en-GB"), units = mapOf("energy" to "kj"))
        assertTrue(PluginFormat.energy(kcal, 250.0).startsWith("250"))
        assertTrue(PluginFormat.energy(kj, 250.0).startsWith("1,046") || PluginFormat.energy(kj, 250.0).startsWith("1046"))
        val r = FetchRequest("https://world.openfoodfacts.org/x", "world.openfoodfacts.org", "GET", emptyMap(), null)
        assertEquals("PulseSquared-plugin/calories 0.1.0", JsFetch.withAgent(r, "calories", "0.1.0").headers["User-Agent"])
        val own = r.copy(headers = mapOf("User-Agent" to "Mine/1.0"))
        assertEquals("Mine/1.0", JsFetch.withAgent(own, "calories", "0.1.0").headers["User-Agent"])
    }
}
