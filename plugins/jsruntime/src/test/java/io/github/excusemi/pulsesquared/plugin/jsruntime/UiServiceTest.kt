package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.UiBlock
import io.github.excusemi.pulsesquared.plugin.api.UiTone
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ui.show / ui.clear: the blocks are checked (each type, the bad cases, the caps), kept across a restart, a tapped
 * button reaches the plugin, the card on Today needs its permission, and more than 2 shows a second become the last.
 */
class UiServiceTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val press = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private fun refusal(json: String): String? = runCatching { JsUi.parse(json) }.exceptionOrNull()?.also { assertTrue(it is JsRefused) }?.message

    // The checks.

    @Test fun eachBlockTypeIsRead() {
        val blocks = JsUi.parse(
            """
            [
              { "type": "value", "label": "Stress", "value": 42, "unit": "of 100", "sub": "higher than usual", "tone": "warn" },
              { "type": "value", "label": "State", "value": "calm" },
              { "type": "meter", "label": "Battery", "value": 7.5, "max": 10, "sub": "full by noon" },
              { "type": "chart", "label": "Today", "kind": "line", "yUnit": "bpm", "points": [{ "t": 1000, "y": 61 }, { "t": 2000, "y": null }, { "t": 3000, "y": 64.5 }] },
              { "type": "chart", "label": "Rounds", "kind": "bar", "points": [{ "x": 1, "y": 3 }, { "x": 2, "y": 5 }] },
              { "type": "list", "label": "Moments", "items": [{ "title": "Meeting", "sub": "still, 96 bpm", "trailing": "09:40" }, { "title": "Commute" }] },
              { "type": "text", "text": "A plain line." },
              { "type": "note", "text": "Heart rate only", "tone": "bad" },
              { "type": "button", "id": "new_game", "label": "New game" }
            ]
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                UiBlock.Value("Stress", "42", "of 100", "higher than usual", UiTone.WARN),
                UiBlock.Value("State", "calm"),
                UiBlock.Meter("Battery", 7.5, 10.0, "full by noon"),
                UiBlock.Chart("Today", false, listOf(UiBlock.Chart.Point(1000.0, true, 61.0), UiBlock.Chart.Point(2000.0, true, null), UiBlock.Chart.Point(3000.0, true, 64.5)), "bpm"),
                UiBlock.Chart("Rounds", true, listOf(UiBlock.Chart.Point(1.0, false, 3.0), UiBlock.Chart.Point(2.0, false, 5.0))),
                UiBlock.Rows("Moments", listOf(UiBlock.Rows.Item("Meeting", "still, 96 bpm", "09:40"), UiBlock.Rows.Item("Commute"))),
                UiBlock.Text("A plain line."),
                UiBlock.Note("Heart rate only", UiTone.BAD),
                UiBlock.Button("new_game", "New game"),
            ),
            blocks,
        )
        assertEquals(emptyList<UiBlock>(), JsUi.parse("[]"))
    }

    @Test fun aBadBlockIsRefusedWithTheBlockAndTheField() {
        val cases = mapOf(
            """{"a":1}""" to "ui.show(blocks): a list of blocks",
            """[3]""" to "ui.show: block 1: an object with a type",
            """[{"type":"text","text":"ok"},{"type":"html","text":"<b>"}]""" to "ui.show: block 2: unknown type html (value, meter, chart, list, text, note, button, input, choice, toggle, scan)",
            """[{"label":"x"}]""" to "ui.show: block 1: unknown type null (value, meter, chart, list, text, note, button, input, choice, toggle, scan)",
            """[{"type":"value","label":"Stress","value":42,"colour":"red"}]""" to "ui.show: block 1 (value): unknown field colour (label, value, unit, sub, tone)",
            """[{"type":"value","value":42}]""" to "ui.show: block 1 (value): label a text",
            """[{"type":"value","label":"Stress","value":true}]""" to "ui.show: block 1 (value): value a text or a number",
            """[{"type":"value","label":"Stress","value":1,"tone":"red"}]""" to "ui.show: block 1 (value): tone one of normal, good, warn, bad",
            """[{"type":"meter","label":"M","value":"3","max":10}]""" to "ui.show: block 1 (meter): value a number",
            """[{"type":"meter","label":"M","value":3,"max":0}]""" to "ui.show: block 1 (meter): max a number above 0",
            """[{"type":"chart","label":"C","kind":"pie","points":[]}]""" to "ui.show: block 1 (chart): kind line or bar",
            """[{"type":"chart","label":"C","kind":"line","points":{}}]""" to "ui.show: block 1 (chart): points a list",
            """[{"type":"chart","label":"C","kind":"line","points":[{"y":1}]}]""" to "ui.show: block 1 (chart): points[0] one of t (epoch milliseconds) and x (a number)",
            """[{"type":"chart","label":"C","kind":"line","points":[{"t":1,"x":1,"y":1}]}]""" to "ui.show: block 1 (chart): points[0] one of t (epoch milliseconds) and x (a number)",
            """[{"type":"chart","label":"C","kind":"line","points":[{"t":1,"y":1},{"x":2,"y":1}]}]""" to "ui.show: block 1 (chart): points all with t or all with x",
            """[{"type":"chart","label":"C","kind":"line","points":[{"t":1,"y":"high"}]}]""" to "ui.show: block 1 (chart): points[0].y a number",
            """[{"type":"list","items":[{"sub":"no title"}]}]""" to "ui.show: block 1 (list): items[0].title a text",
            """[{"type":"list","items":[{"title":"a","icon":"x"}]}]""" to "ui.show: block 1 (list): items[0] unknown field icon (title, sub, trailing, id, actions)",
            """[{"type":"text"}]""" to "ui.show: block 1 (text): text a text",
            """[{"type":"note","text":"  "}]""" to "ui.show: block 1 (note): text a text",
            """[{"type":"button","id":"new game","label":"New"}]""" to "ui.show: block 1 (button): id 1 to 40 letters, digits, _ . or -",
            """[{"type":"button","id":"a","label":"A"},{"type":"button","id":"a","label":"B"}]""" to "ui.show: two buttons with the id a",
        )
        cases.forEach { (json, message) -> assertEquals(json, message, refusal(json)) }
    }

    @Test fun theCapsOnSizePointsRowsAndBlocks() {
        fun points(n: Int) = (1..n).joinToString(",") { """{"x":$it,"y":$it}""" }
        fun chart(n: Int) = """[{"type":"chart","label":"C","kind":"line","points":[${points(n)}]}]"""
        assertNull(refusal(chart(JsUi.MAX_POINTS)))
        assertEquals("ui.show: block 1 (chart): points at most 500", refusal(chart(JsUi.MAX_POINTS + 1)))
        fun list(n: Int) = """[{"type":"list","items":[${(1..n).joinToString(",") { """{"title":"row $it"}""" }}]}]"""
        assertNull(refusal(list(JsUi.MAX_ITEMS)))
        assertEquals("ui.show: block 1 (list): items at most 50", refusal(list(JsUi.MAX_ITEMS + 1)))
        fun texts(n: Int) = (1..n).joinToString(",", "[", "]") { """{"type":"text","text":"t"}""" }
        assertNull(refusal(texts(JsUi.MAX_BLOCKS)))
        assertEquals("ui.show: more than 30 blocks", refusal(texts(JsUi.MAX_BLOCKS + 1)))
        fun big(bytes: Int) = """[{"type":"text","text":"${"x".repeat(bytes - 27)}"}]""".also { assertEquals(bytes, it.toByteArray().size) }
        assertNull(refusal(big(JsUi.MAX_BYTES)))
        assertEquals("ui.show: more than 256 KB of blocks", refusal(big(JsUi.MAX_BYTES + 1)))
    }

    @Test fun aNumberTooLargeToDrawIsRefusedAndAStoredOneIsNotLoaded() {
        fun chart(point: String) = """[{"type":"chart","label":"C","kind":"line","points":[{"x":1,"y":1},$point]}]"""
        fun meter(value: String, max: String) = """[{"type":"meter","label":"M","value":$value,"max":$max}]"""
        // 1e39 is finite as a Double and infinite as the Float the chart draws with.
        assertEquals("ui.show: block 1 (chart): points[1].y a number of at most 1e15", refusal(chart("""{"x":2,"y":1e39}""")))
        assertEquals("ui.show: block 1 (chart): points[1].y a number of at most 1e15", refusal(chart("""{"x":2,"y":-1.1e15}""")))
        assertEquals("ui.show: block 1 (chart): points[1].x a number of at most 1e15", refusal(chart("""{"x":1e300,"y":2}""")))
        assertEquals("ui.show: block 1 (chart): points[1].t a number of at most 1e15", refusal("""[{"type":"chart","label":"C","kind":"bar","points":[{"t":1,"y":1},{"t":1e16,"y":2}]}]"""))
        assertEquals("ui.show: block 1 (meter): value a number of at most 1e15", refusal(meter("1e39", "10")))
        assertEquals("ui.show: block 1 (meter): max a number of at most 1e15", refusal(meter("1", "1e39")))
        assertNull(refusal(chart("""{"x":2,"y":1e15}""")))
        assertNull(refusal(chart("""{"x":2,"y":-1e15}""")))
        assertNull(refusal(meter("1e15", "1e15")))
        // Blocks kept before this check (a Today card would be drawn at every start): not loaded.
        val storage = MemStorage()
        storage.put("stress.ui", """{"today":true,"blocks":${chart("""{"x":2,"y":1e39}""")}}""")
        assertNull(JsUi.load(storage, "stress"))
        storage.put("stress.ui", """{"today":true,"blocks":${chart("""{"x":2,"y":3}""")}}""")
        assertEquals(1, JsUi.load(storage, "stress")?.blocks?.size)
    }

    @Test fun twoChangesASecondThenTheNextWaits() {
        val t = UiThrottle()
        assertEquals(listOf(0L, 0L, 1000L, 600L), listOf(t.take(10_000), t.take(10_000), t.take(10_000), t.take(10_400)))
        // The first two are a second old: one more shows at once.
        assertEquals(0L, t.take(11_000))
        t.shown(11_100)
        assertEquals(900L, t.take(11_100))
    }

    @Test fun theManifestTakesThePlacesAndTodayIsAPermission() {
        fun parse(ui: String) = ManifestParser.parse("id: stress\nname: Stress\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  ui: $ui\n")
        assertEquals(listOf("ui:today"), (parse("[page, today]") as ManifestResult.Ok).manifest.permissions)
        assertEquals(emptyList<String>(), (parse("[page]") as ManifestResult.Ok).manifest.permissions)
        assertEquals(listOf("manifest.yaml:6 permissions.ui: where its blocks show (page, today): watch"), (parse("[watch]") as ManifestResult.Invalid).errors.map { it.toString() })
    }

    // Through the runtime.

    private val stress = """[{ type: 'value', label: 'Stress', value: 42, tone: 'warn' }, { type: 'button', id: 'again', label: 'Measure again' }]"""

    private fun store(host: FakeHost, code: String, ui: String? = "[today]", approved: Set<String> = setOf("ui:today"), on: Boolean = true) {
        UserPluginStore(host.storage()).save(
            StoredPlugin(
                "stress",
                PluginFiles(
                    mapOf(
                        Manifest.FILE to "id: stress\nname: Stress\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_BUTTON_PRESSED]\n" + (ui?.let { "  ui: $it\n" } ?: ""),
                        "index.js" to code,
                    ),
                ),
                on = on, approved = setOf("event:WATCH_BUTTON_PRESSED") + approved,
            ),
        )
    }

    private fun runtime(host: FakeHost): JsRuntimePlugin = runBlocking { JsRuntimePlugin(QuickJsEngine()) { 5_000L }.also { it.activate(host) } }

    private fun JsRuntimePlugin.lines(): List<String> = views["stress"]?.runs.orEmpty().reversed().flatMap { it.lines + listOfNotNull(it.error) }

    private fun onPress(body: String) = "on('WATCH_BUTTON_PRESSED', () => { try { $body } catch (e) { log(e.message); } });"

    @Test fun theBlocksShowOnThePageAndAreKeptAcrossARestart() = runBlocking {
        val host = FakeHost()
        store(host, onPress("ui.show($stress);"))
        val rt = runtime(host)
        assertNull(rt.views["stress"]?.ui)
        rt.onEvent(press)
        val shown = rt.views["stress"]?.ui
        assertEquals(listOf(UiBlock.Value("Stress", "42", tone = UiTone.WARN), UiBlock.Button("again", "Measure again")), shown?.blocks)
        assertEquals(listOf("show 2 blocks (also on Today)"), rt.lines())
        rt.deactivate()

        // The app started again and the plugin is off: its last blocks are on its page all the same, and not on Today.
        store(host, onPress("ui.show($stress);"), on = false)
        val again = runtime(host)
        assertEquals(shown?.blocks, again.views["stress"]?.ui?.blocks)
        assertEquals(true, again.views["stress"]?.ui?.today)
        assertEquals(emptyList<Any>(), again.ui.todayCards())
        again.deactivate()

        // ui.clear() takes them away, also from the storage.
        store(host, onPress("ui.clear();"))
        val cleared = runtime(host)
        assertEquals(shown?.blocks, cleared.views["stress"]?.ui?.blocks)
        cleared.onEvent(press)
        assertNull(cleared.views["stress"]?.ui)
        assertNull(host.storage().get("stress.ui"))
    }

    @Test fun aTappedButtonReachesThePlugin() = runBlocking {
        val host = FakeHost()
        store(host, onPress("ui.show($stress);") + " on('ui:button', (e) => { log('tapped ' + e.id + ' ' + e.kind); ui.show([{ type: 'text', text: 'measuring' }]); });")
        val rt = runtime(host)
        rt.onEvent(press)
        // A button it does not show is not delivered.
        rt.uiButton("stress", "other")
        rt.uiButton("stress", "again")
        assertEquals(listOf("show 2 blocks (also on Today)", "show 1 block (also on Today)", "log: tapped again ui:button"), rt.lines())
        assertEquals(listOf(UiBlock.Text("measuring")), rt.views["stress"]?.ui?.blocks)
        // No button any more: a late tap does nothing.
        rt.uiButton("stress", "again")
        assertEquals(3, rt.lines().size)
    }

    @Test fun theCardOnTodayNeedsThePermission() = runBlocking {
        val ask = onPress("ui.show($stress, { today: true });")
        fun after(code: String, ui: String?, approved: Set<String>): Pair<JsRuntimePlugin, List<String>> = runBlocking {
            val host = FakeHost()
            store(host, code, ui, approved)
            val rt = runtime(host)
            rt.onEvent(press)
            rt to rt.lines()
        }
        // Not declared, or declared and not approved: asking for it is refused and nothing shows.
        after(ask, null, emptySet()).let { (rt, lines) ->
            assertEquals(listOf("log: not in manifest.yaml: ui:today"), lines)
            assertNull(rt.views["stress"]?.ui)
        }
        after(ask, "[page]", setOf("ui:today")).let { (_, lines) -> assertEquals(listOf("log: not in manifest.yaml: ui:today"), lines) }
        after(ask, "[today]", emptySet()).let { (rt, lines) ->
            assertEquals(listOf("log: not approved: ui:today"), lines)
            assertEquals(emptyList<Any>(), rt.ui.todayCards())
        }
        // Without asking, the blocks are on the page only.
        after(onPress("ui.show($stress);"), null, emptySet()).let { (rt, lines) ->
            assertEquals(listOf("show 2 blocks"), lines)
            assertEquals(false, rt.views["stress"]?.ui?.today)
            assertEquals(emptyList<Any>(), rt.ui.todayCards())
        }
        // Declared and approved: one card, by the plugin's name, that opens its page.
        after(onPress("ui.show($stress);"), "[today]", setOf("ui:today")).let { (rt, _) ->
            val card = rt.ui.todayCards().single()
            assertEquals(listOf("stress", "Stress", "stress"), listOf(card.id, card.title, card.userPlugin))
            assertEquals(2, card.blocks.size)
        }
        // today: false keeps it off Today.
        after(onPress("ui.show($stress, { today: false });"), "[today]", setOf("ui:today")).let { (rt, lines) ->
            assertEquals(listOf("show 2 blocks"), lines)
            assertEquals(emptyList<Any>(), rt.ui.todayCards())
        }
    }

    @Test fun aBadBlockThrowsInThePluginAndKeepsWhatWasShown() = runBlocking {
        val host = FakeHost()
        store(host, onPress("ui.show([{ type: 'text', text: 'first' }]); ui.show([{ type: 'gauge', label: 'x' }]);"))
        val rt = runtime(host)
        rt.onEvent(press)
        assertEquals(listOf("show 1 block (also on Today)", "log: ui.show: block 1: unknown type gauge (value, meter, chart, list, text, note, button, input, choice, toggle, scan)"), rt.lines())
        assertEquals(listOf(UiBlock.Text("first")), rt.views["stress"]?.ui?.blocks)
    }

    @Test fun notAtTheTopLevelAndADryRunShowsNothing() = runBlocking {
        val host = FakeHost()
        store(host, onPress("ui.show($stress);"))
        val rt = runtime(host)
        rt.dryRun("stress")
        assertEquals(listOf("would show 2 blocks (also on Today)"), rt.lines())
        assertNull(rt.views["stress"]?.ui)
        assertNull(host.storage().get("stress.ui"))
        val m = (ManifestParser.parse("id: a\nname: A\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\n") as ManifestResult.Ok).manifest
        for (call in listOf("ui.show([])", "ui.clear()")) {
            val error = UserPluginRunner(m, "$call;", emptySet(), QuickJsEngine()).start()?.message.orEmpty()
            assertTrue(error, "${call.substringBefore('(')}(): only inside a handler or timer, not at the top level" in error)
        }
    }

    @Test fun moreThanTwoShowsASecondBecomeTheLast() = runBlocking {
        val host = FakeHost()
        store(host, "let n = 0; " + onPress("n++; ui.show([{ type: 'value', label: 'Count', value: n }]);"))
        val rt = runtime(host)
        val gate = CompletableDeferred<Unit>()
        rt.waitFor = { gate.await() }
        fun count() = (rt.views["stress"]?.ui?.blocks?.single() as? UiBlock.Value)?.value
        repeat(5) { rt.onEvent(press) }
        // Two reached the page; the third, fourth and fifth wait as one.
        assertEquals("2", count())
        gate.complete(Unit)
        withTimeout(5_000) { while (count() != "5") delay(10) }
        assertTrue(host.storage().get("stress.ui")!!.contains("\"value\":5"))
    }
}
