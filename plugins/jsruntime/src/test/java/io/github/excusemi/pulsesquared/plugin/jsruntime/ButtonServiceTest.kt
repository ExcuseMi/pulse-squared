package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Watch button list and the runtime: a press reaches a JS plugin as its step, and button.hold / release. */
class ButtonServiceTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val press = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private class Link(var bound: Boolean = true, val planned: Boolean = true) : ButtonLink {
        val calls = mutableListOf<String>()
        override fun planned() = planned
        override fun bound(id: String) = bound
        override fun hold(id: String, ms: Long) { calls += "hold $id ${ms / 1000}" }
        override fun release(id: String) { calls += "release $id" }
    }

    @After fun reset() { JsRuntimePlugin.buttonLink = null }

    private fun stored(code: String) = StoredPlugin(
        "busy",
        PluginFiles(mapOf(Manifest.FILE to "id: busy\nname: Busy\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_BUTTON_PRESSED]\n", "index.js" to code)),
        on = true, approved = setOf("event:WATCH_BUTTON_PRESSED"),
    )

    private fun runtime(code: String): Pair<JsRuntimePlugin, FakeHost> {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(stored(code))
        return JsRuntimePlugin(QuickJsEngine()) { 5_000L } to host
    }

    private fun lines(rt: JsRuntimePlugin) = rt.views["busy"]?.runs.orEmpty().reversed().flatMap { it.lines }
    private fun waitFor(until: () -> Boolean) { val end = System.currentTimeMillis() + 5_000; while (!until() && System.currentTimeMillis() < end) Thread.sleep(10) }

    @Test fun aPlanBoundPluginGetsThePressOnlyAsItsStep() = runBlocking {
        JsRuntimePlugin.buttonLink = Link(planned = true)
        val (rt, host) = runtime("on('WATCH_BUTTON_PRESSED', () => log('pressed'));")
        rt.activate(host)
        assertEquals(listOf("busy"), rt.buttonPlugins().map { it.id })
        // The event of the press does not reach it ...
        rt.onEvent(press)
        Thread.sleep(200)
        assertFalse(lines(rt).toString(), lines(rt).any { it.contains("pressed") })
        // ... its step does, once.
        assertTrue(rt.press("busy", w))
        assertEquals(1, lines(rt).count { it == "log: pressed" })
        assertFalse(rt.press("nobody", w))
        rt.deactivate()
    }

    @Test fun withoutTheListTheEventStillReachesIt() = runBlocking {
        val (rt, host) = runtime("on('WATCH_BUTTON_PRESSED', () => log('pressed'));")
        rt.activate(host)
        rt.onEvent(press)
        waitFor { lines(rt).any { it == "log: pressed" } }
        assertTrue(lines(rt).toString(), lines(rt).any { it == "log: pressed" })
        rt.deactivate()
    }

    @Test fun aPluginThatIsNotApprovedOrOffIsNotOffered() = runBlocking {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(stored("on('WATCH_BUTTON_PRESSED', () => log('x'));").copy(approved = emptySet()))
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.activate(host)
        assertEquals(emptyList<String>(), rt.buttonPlugins().map { it.id })
        rt.deactivate()
    }

    @Test fun aBoundPluginHoldsAndReleasesTheButton() = runBlocking {
        val link = Link()
        JsRuntimePlugin.buttonLink = link
        val (rt, host) = runtime("on('WATCH_BUTTON_PRESSED', () => { button.hold(90); button.release(); button.hold(1800); });")
        rt.activate(host)
        assertTrue(rt.press("busy", w))
        // The last word of the call counts: one hold, for the time asked.
        assertEquals(listOf("hold busy 1800"), link.calls)
        rt.deactivate()
    }

    @Test fun aHoldIsRefusedWhenThePluginIsNotInTheListOrAsksForTooMuch() = runBlocking {
        val link = Link(bound = false)
        JsRuntimePlugin.buttonLink = link
        val code = """
            on('WATCH_BUTTON_PRESSED', () => {
              for (const f of [() => button.hold(60), () => button.release()]) { try { f(); log('ok'); } catch (e) { log(e.message); } }
            });
        """.trimIndent()
        val (rt, host) = runtime(code)
        rt.activate(host)
        assertTrue(rt.press("busy", w))
        assertEquals(listOf("log: button.hold: this plugin is not in the Watch button list", "log: button.release: this plugin is not in the Watch button list"), lines(rt).filter { it.startsWith("log:") })
        assertEquals(emptyList<String>(), link.calls)
        // Bound: a time out of range is refused too.
        rt.deactivate()
        link.bound = true
        val (rt2, host2) = runtime("on('WATCH_BUTTON_PRESSED', () => { for (const s of [0, -5, 1801, NaN, 'x']) { try { button.hold(s); log('ok'); } catch (e) { log(e.message); } } });")
        rt2.activate(host2)
        assertTrue(rt2.press("busy", w))
        assertEquals(5, lines(rt2).count { it == "log: button.hold(seconds): 1 to 1800 seconds" })
        assertEquals(emptyList<String>(), link.calls)
        rt2.deactivate()
    }

    @Test fun theButtonGoesWhenThePluginStops() = runBlocking {
        val link = Link()
        JsRuntimePlugin.buttonLink = link
        val (rt, host) = runtime("on('WATCH_BUTTON_PRESSED', () => button.hold(60));")
        rt.activate(host)
        assertTrue(rt.press("busy", w))
        rt.setOn("busy", false)
        assertEquals(listOf("hold busy 60", "release busy"), link.calls)
        rt.deactivate()
    }
}
