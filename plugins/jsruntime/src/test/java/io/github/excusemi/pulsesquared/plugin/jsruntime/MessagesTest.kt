package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plugin-to-plugin messages: `emit(name, data)` and `on("plugin:<name>")`. */
class MessagesTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private var n = 0
    private fun press() = WatchEvent.Logged(
        EventRecord("e${++n}", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private fun plugin(id: String, code: String, emits: List<String> = emptyList(), listens: List<String> = emptyList(), approve: Boolean = true, press: Boolean = false): StoredPlugin {
        val yaml = buildString {
            appendLine("id: $id"); appendLine("name: ${id.uppercase()}"); appendLine("version: 0.1.0"); appendLine("spi: ${PluginApi.VERSION}")
            appendLine("permissions:")
            if (press) appendLine("  events: [WATCH_BUTTON_PRESSED]")
            appendLine("  emits: [${emits.joinToString()}]")
            appendLine("  listens: [${listens.joinToString()}]")
        }
        val approved = if (approve) buildSet {
            if (press) add("event:WATCH_BUTTON_PRESSED")
            emits.forEach { add("emit:$it") }
            listens.forEach { add("listen:$it") }
        } else emptySet()
        return StoredPlugin(id, PluginFiles(mapOf(Manifest.FILE to yaml, "index.js" to code)), on = true, approved = approved)
    }

    private fun start(vararg plugins: StoredPlugin): JsRuntimePlugin {
        val host = FakeHost()
        val store = UserPluginStore(host.storage())
        plugins.forEach(store::save)
        return JsRuntimePlugin(QuickJsEngine()) { 5_000L }.also { runBlocking { it.activate(host) } }
    }

    private fun lines(rt: JsRuntimePlugin, id: String) = rt.views.getValue(id).runs.flatMap { it.lines }

    private fun waitFor(what: String, cond: () -> Boolean) = runBlocking {
        repeat(200) { if (cond()) return@runBlocking; delay(25) }
        assertTrue("timed out: $what", cond())
    }

    private val sender = "on('WATCH_BUTTON_PRESSED', () => emit('stress.detected', { level: 3 }));"
    private val receiver = "on('plugin:stress.detected', (m) => log(JSON.stringify([m.name, m.from, m.data, typeof m.time])));"

    @Test fun anUndeclaredEmitIsRefused() = runBlocking {
        val rt = start(plugin("a", "on('WATCH_BUTTON_PRESSED', () => emit('other.name', 1));", emits = listOf("stress.detected"), press = true), plugin("b", receiver, listens = listOf("other.name")))
        rt.onEvent(press())
        delay(200)
        assertTrue(lines(rt, "a").toString(), lines(rt, "a").none { it.startsWith("emit ") })
        assertTrue(rt.views.getValue("a").runs.first().error.orEmpty().contains("not in manifest.yaml: emit:other.name"))
        assertTrue(lines(rt, "b").isEmpty())
    }

    @Test fun anEmitThePersonDidNotApproveIsRefused() = runBlocking {
        val rt = start(plugin("a", sender, emits = listOf("stress.detected"), approve = false, press = true).copy(approved = setOf("event:WATCH_BUTTON_PRESSED")), plugin("b", receiver, listens = listOf("stress.detected")))
        rt.onEvent(press())
        delay(200)
        assertTrue(rt.views.getValue("a").toString() + rt.views.getValue("a").status, rt.views.getValue("a").runs.firstOrNull()?.error.orEmpty().contains("not approved: emit:stress.detected"))
        assertTrue(lines(rt, "b").isEmpty())
    }

    @Test fun aDeclaredEmitReachesAListenerWithFromAndData() {
        val rt = start(plugin("a", sender, emits = listOf("stress.detected"), press = true), plugin("b", receiver, listens = listOf("stress.detected")))
        runBlocking { rt.onEvent(press()) }
        waitFor("b receives") { lines(rt, "b").any { it.startsWith("log: ") } }
        assertTrue(lines(rt, "b").toString(), lines(rt, "b").contains("log: [\"stress.detected\",\"a\",{\"level\":3},\"number\"]"))
        // One line under the sender.
        assertEquals(1, lines(rt, "a").count { it.startsWith("emit stress.detected") })
    }

    @Test fun aPluginThatDoesNotListenGetsNothing() {
        val rt = start(
            plugin("a", sender, emits = listOf("stress.detected"), press = true),
            plugin("b", receiver, listens = listOf("stress.detected")),
            // Asked for it in code, but its manifest does not list the name.
            plugin("c", receiver, listens = listOf("other.name")),
            // Listens in its manifest, but the person did not approve it.
            plugin("d", receiver, listens = listOf("stress.detected"), approve = false),
        )
        runBlocking { rt.onEvent(press()) }
        waitFor("b receives") { lines(rt, "b").isNotEmpty() }
        runBlocking { delay(200) }
        assertTrue(lines(rt, "c").isEmpty())
        assertTrue(lines(rt, "d").isEmpty())
        assertTrue(lines(rt, "a").none { it.startsWith("log:") })
    }

    @Test fun oversizedDataIsRefused() = runBlocking {
        val big = "on('WATCH_BUTTON_PRESSED', () => emit('stress.detected', 'x'.repeat(9000)));"
        val rt = start(plugin("a", big, emits = listOf("stress.detected"), press = true), plugin("b", receiver, listens = listOf("stress.detected")))
        rt.onEvent(press())
        delay(200)
        assertTrue(rt.views.getValue("a").runs.first().error.orEmpty().contains("data over 8 KB"))
        assertTrue(lines(rt, "b").isEmpty())
    }

    @Test fun dataJustUnderTheLimitGoesThrough() {
        val ok = "on('WATCH_BUTTON_PRESSED', () => emit('stress.detected', 'x'.repeat(8000)));"
        val rt = start(plugin("a", ok, emits = listOf("stress.detected"), press = true), plugin("b", "on('plugin:stress.detected', (m) => log(m.data.length));", listens = listOf("stress.detected")))
        runBlocking { rt.onEvent(press()) }
        waitFor("b receives") { lines(rt, "b").contains("log: 8000") }
    }

    @Test fun theSenderGetsItOnlyWhenItListens() {
        val both = "on('WATCH_BUTTON_PRESSED', () => emit('stress.detected', 1)); on('plugin:stress.detected', (m) => log('self ' + m.from));"
        val rt = start(plugin("a", both, emits = listOf("stress.detected"), listens = listOf("stress.detected"), press = true), plugin("b", sender, emits = listOf("stress.detected"), press = true))
        runBlocking { rt.onEvent(press()) }
        // a hears its own message and b's; b does not listen.
        waitFor("a hears twice") { lines(rt, "a").count { it == "log: self a" } == 1 && lines(rt, "a").count { it == "log: self b" } == 1 }
        assertTrue(lines(rt, "b").none { it.startsWith("log:") })
    }

    @Test fun aChainDeeperThanFiveIsDropped() {
        // A plugin that answers its own message with the same message: every handled message sends the next one.
        val loop = "on('WATCH_BUTTON_PRESSED', () => emit('ping', 0)); on('plugin:ping', (m) => { log('got'); emit('ping', m.data + 1); });"
        val rt = start(plugin("a", loop, emits = listOf("ping"), listens = listOf("ping"), press = true))
        runBlocking { rt.onEvent(press()) }
        waitFor("dropped") { lines(rt, "a").any { it.startsWith("emit dropped") } }
        runBlocking { delay(300) }
        assertEquals(JsMessages.MAX_DEPTH, lines(rt, "a").count { it == "log: got" })
        assertEquals(1, lines(rt, "a").count { it.startsWith("emit dropped") })
    }

    @Test fun moreThanThirtyEmitsAMinuteAreDroppedAndLoggedOnce() = runBlocking {
        val m = (ManifestParser.parse("id: a\nname: A\nversion: 1\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_BUTTON_PRESSED]\n  emits: [x]\n") as ManifestResult.Ok).manifest
        val r = UserPluginRunner(m, "on('WATCH_BUTTON_PRESSED', () => emit('x', 1));", setOf("event:WATCH_BUTTON_PRESSED", "emit:x"), QuickJsEngine())
        assertEquals(null, r.start())
        val sent = (1..40).map { r.handle("WATCH_BUTTON_PRESSED", """{"kind":"WATCH_BUTTON_PRESSED"}""")!! }
        assertEquals(sent.mapNotNull { it.error }.toString(), 30, sent.sumOf { it.emits.size })
        assertTrue(sent.all { it.error == null })
        // Logged once, on the first dropped one.
        assertEquals(1, sent.sumOf { o -> o.logs.count { it.startsWith("emit dropped") } })
        r.close()
    }

    @Test fun theManifestIsParsedAndInvalidNamesAreRejected() {
        val head = "id: a\nname: A\nversion: 1\nspi: ${PluginApi.VERSION}\npermissions:\n"
        val m = (ManifestParser.parse(head + "  emits: [stress.detected, a_b]\n  listens: [stress.detected]\n") as ManifestResult.Ok).manifest
        assertEquals(listOf("stress.detected", "a_b"), m.emits)
        assertEquals(listOf("stress.detected"), m.listens)
        assertEquals(listOf("emit:stress.detected", "emit:a_b", "listen:stress.detected"), m.permissions)
        val long = "a".repeat(65)
        for (bad in listOf("Stress", "has space", "1abc", "a-b", "", long, "a/b")) {
            val r = ManifestParser.parse(head + "  emits: ['$bad']\n")
            assertTrue("rejected: '$bad'", r is ManifestResult.Invalid)
            assertTrue((r as ManifestResult.Invalid).errors.single().toString().contains("permissions.emits"))
        }
        assertTrue(ManifestParser.parse(head + "  listens: [Bad]\n") is ManifestResult.Invalid)
        assertTrue(ManifestParser.parse(head + "  emits: ['${"a".repeat(64)}']\n") is ManifestResult.Ok)
    }

    @Test fun theCheckFlagsAListenerWithoutItsPermission() = runBlocking {
        val files = PluginFiles(mapOf(Manifest.FILE to "id: a\nname: A\nversion: 1\nspi: ${PluginApi.VERSION}\n", "index.js" to "on('plugin:x.y', () => {});"))
        val r = PluginCheck.check(files, QuickJsEngine())
        assertTrue(r.lines().toString(), r.ok)
        assertEquals(listOf("listen:x.y"), r.undeclared)
        assertFalse(r.undeclared.isEmpty())
    }
}
