package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.UserPlugin
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class JsRuntimePluginTest {
    private val w = WatchId("gshock-aabbccddeeff")

    /** QuickJS, counting each time a context is entered for an event. */
    private class Counting : JsEngine {
        val dispatches = AtomicInteger()
        override fun create(limits: JsLimits, bridge: JsBridge): JsContext {
            val c = QuickJsEngine().create(limits, bridge)
            return object : JsContext by c {
                override suspend fun dispatch(eventJson: String): Int { dispatches.incrementAndGet(); return c.dispatch(eventJson) }
            }
        }
    }

    private var n = 0
    private fun event(kind: EventKind, watch: WatchId? = w) = WatchEvent.Logged(
        EventRecord("e${++n}", kind, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", watch, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private fun manifest(id: String, events: String, actions: String) = """
        id: $id
        name: ${id.replaceFirstChar { it.uppercase() }}
        version: 0.1.0
        spi: ${io.github.excusemi.pulsesquared.plugin.api.PluginApi.VERSION}
        permissions:
          events: [$events]
          actions: [$actions]
    """.trimIndent()

    /** A press plugin as the person's own (from the Plugins folder): each press sets a setting (its observable action). */
    private val example = StoredPlugin(
        "button_note",
        PluginFiles(mapOf(
            Manifest.FILE to manifest("button_note", "WATCH_BUTTON_PRESSED", "watch.setSetting:note").replace("name: Button_note", "name: Button note"),
            "index.js" to "on('WATCH_BUTTON_PRESSED', () => { watch.setSetting('note', 'Knop gedrukt', { reason: 'example' }); });",
        )),
        on = false, approved = emptySet(), source = PluginSource.folder("button_note"),
    )
    private val all = setOf("event:WATCH_BUTTON_PRESSED", "watch.setSetting:note")

    private fun runtime(engine: JsEngine = QuickJsEngine(), vararg plugins: StoredPlugin): Pair<JsRuntimePlugin, FakeHost> {
        val host = FakeHost()
        val store = UserPluginStore(host.storage())
        (plugins.toList().ifEmpty { listOf(example) }).forEach(store::save)
        return JsRuntimePlugin(engine) { 5_000L } to host
    }

    @Test fun theHandlerRunsOnTheMatchingEventAndOtherEventsNeverEnterTheContext() = runBlocking {
        val engine = Counting()
        val (rt, host) = runtime(engine, example.copy(on = true, approved = all))
        rt.activate(host)
        assertEquals(setOf(EventKind.WATCH_BUTTON_PRESSED), host.subscriptions.last()?.kinds)
        rt.onEvent(event(EventKind.WATCH_CONNECTION_CHANGED))
        assertEquals(0, engine.dispatches.get())
        assertTrue(host.writes.isEmpty())
        val press = event(EventKind.WATCH_BUTTON_PRESSED)
        rt.onEvent(press)
        assertEquals(1, engine.dispatches.get())
        val write = host.writes.single()
        // The JS plugin's own request: its id, name and version (the host makes it actor PLUGIN, kind USER), its reason, its cause.
        assertEquals(UserPlugin("button_note", "Button note", "0.1.0"), write.by)
        assertEquals("example", write.context?.reason)
        assertEquals(press.event.id, write.context?.causedBy)
        assertEquals("Knop gedrukt", write.note)
        assertEquals(w, write.watch)
        assertTrue(rt.views["button_note"]!!.stats, rt.views["button_note"]!!.stats.startsWith("1 keer gedraaid vandaag, "))
    }

    @Test fun withoutApprovalNoActionAndNoEvent() = runBlocking {
        val (rt, host) = runtime(QuickJsEngine(), example.copy(on = true, approved = setOf("event:WATCH_BUTTON_PRESSED")))
        rt.activate(host)
        rt.onEvent(event(EventKind.WATCH_BUTTON_PRESSED))
        assertTrue(host.writes.isEmpty())
        assertTrue(rt.views["button_note"]!!.runs.single().lines.single().contains("refused: not approved: watch.setSetting:note"))

        // Not even the event approved: it is not subscribed and never delivered.
        val engine = Counting()
        val (rt2, host2) = runtime(engine, example.copy(on = true, approved = emptySet()))
        rt2.activate(host2)
        assertEquals(null, host2.subscriptions.last())
        rt2.onEvent(event(EventKind.WATCH_BUTTON_PRESSED))
        assertEquals(0, engine.dispatches.get())
        assertTrue(host2.writes.isEmpty())
    }

    @Test fun anEndlessLoopStopsOnlyThatPluginWithAClearError() = runBlocking {
        val loop = StoredPlugin(
            "loop", PluginFiles(mapOf(Manifest.FILE to manifest("loop", "WATCH_BUTTON_PRESSED", "watch.setSetting:note"), "index.js" to "on('WATCH_BUTTON_PRESSED', () => { for (;;) {} })")),
            on = true, approved = all,
        )
        // The loop runs first: the plugin after it must still get the same event.
        val (rt, host) = runtime(QuickJsEngine(), loop, example.copy(on = true, approved = all))
        rt.activate(host)
        val t0 = System.nanoTime()
        rt.onEvent(event(EventKind.WATCH_BUTTON_PRESSED))
        assertTrue("the loop was stopped in time", (System.nanoTime() - t0) / 1_000_000 < 3_000)
        // One overrun can be a busy phone: the plugin starts again; the third within the hour turns it off.
        assertTrue(UserPluginStore(host.storage()).load("loop")!!.on)
        rt.onEvent(event(EventKind.WATCH_BUTTON_PRESSED))
        assertTrue(UserPluginStore(host.storage()).load("loop")!!.on)
        rt.onEvent(event(EventKind.WATCH_BUTTON_PRESSED))
        val v = rt.views["loop"]!!
        assertEquals("Uit: deed er te lang over, door de app gestopt", v.status)
        assertEquals(v.status, v.note)
        assertFalse(v.stored.on)
        assertFalse(UserPluginStore(host.storage()).load("loop")!!.on)
        // The other plugin ran on each event and runs on the next.
        assertEquals(3, host.writes.size)
        rt.onEvent(event(EventKind.WATCH_BUTTON_PRESSED))
        assertEquals(4, host.writes.size)
        assertTrue(host.writes.all { it.by?.id == "button_note" })
    }

    @Test fun aDryRunPerformsNothing() = runBlocking {
        val (rt, host) = runtime(QuickJsEngine(), example.copy(on = true, approved = all))
        rt.activate(host)
        rt.dryRun("button_note")
        assertTrue(host.writes.isEmpty())
        val run = rt.views["button_note"]!!.runs.single()
        assertTrue(run.dry)
        assertEquals(listOf("would set note to Knop gedrukt (reason: example)"), run.lines)
        // Nor does it count as a run of the warm context.
        assertEquals("Vandaag niet gedraaid", rt.views["button_note"]!!.stats)
    }

    @Test fun actionsAreRateLimitedPerPlugin() = runBlocking {
        val (rt, host) = runtime(QuickJsEngine(), example.copy(on = true, approved = all))
        rt.activate(host)
        repeat(12) { rt.onEvent(event(EventKind.WATCH_BUTTON_PRESSED)) }
        assertEquals(10, host.writes.size)
        assertTrue(rt.views["button_note"]!!.runs.first().lines.single().contains("rate limit: more than 10 actions a minute"))
    }

    @Test fun anEventAboutNoWatchDoesNothing() = runBlocking {
        val (rt, host) = runtime(QuickJsEngine(), example.copy(on = true, approved = all))
        rt.activate(host)
        rt.onEvent(event(EventKind.WATCH_BUTTON_PRESSED, watch = null))
        assertTrue(host.writes.isEmpty())
        assertTrue(rt.views["button_note"]!!.runs.single().lines.last().contains("het event gaat over geen horloge"))
    }

    @Test fun aFreshStartPutsInNoPlugins() = runBlocking {
        val empty = FakeHost()
        JsRuntimePlugin(QuickJsEngine()) { 5_000L }.also { it.activate(empty) }.let { assertTrue(it.ui.userPlugins().isEmpty()) }
    }

    @Test fun turningOnAndApprovingFromThePageStartsIt() = runBlocking {
        val (rt, host) = runtime()
        rt.activate(host)
        rt.approveAndTurnOn("button_note", all)
        assertEquals(setOf(EventKind.WATCH_BUTTON_PRESSED), host.subscriptions.last()?.kinds)
        rt.onEvent(event(EventKind.WATCH_BUTTON_PRESSED))
        assertEquals(1, host.writes.size)
        rt.setOn("button_note", false)
        assertEquals(null, host.subscriptions.last())
    }

    @Test fun remoteHelpTurnsOnAJsPluginOnlyOnceItsAccessWasApproved() = runBlocking {
        // Never approved (a plugin from an imported file comes this way): it stays off, the person sees it first.
        val (rt, host) = runtime(QuickJsEngine(), example.copy(on = false, approved = emptySet()))
        rt.activate(host)
        assertEquals(RemoteSwitch.NotSeen, rt.remoteSwitch("button_note", true))
        assertFalse(UserPluginStore(host.storage()).load("button_note")!!.on)
        assertEquals(RemoteSwitch.Missing, rt.remoteSwitch("face_schedule", true))
        // Off needs no approval.
        assertTrue(rt.remoteSwitch("button_note", false) is RemoteSwitch.Done)
    }

    @Test fun remoteHelpTurnsOnAnApprovedJsPluginAsAfterAMove() = runBlocking {
        // A move keeps the approval; the plugin came in off.
        val (rt, host) = runtime(QuickJsEngine(), example.copy(on = false, approved = all))
        rt.activate(host)
        assertEquals(RemoteSwitch.Done("Button note", null), rt.remoteSwitch("button_note", true))
        assertTrue(UserPluginStore(host.storage()).load("button_note")!!.on)
        assertEquals(setOf(EventKind.WATCH_BUTTON_PRESSED), host.subscriptions.last()?.kinds)
        assertEquals(listOf("button_note"), JsRuntimePlugin.userPluginIds())
        assertTrue(JsRuntimePlugin.userPluginStates().single().let { it.on && it.running && it.seen })
        assertEquals(RemoteSwitch.Done("Button note", null), rt.remoteSwitch("button_note", false))
        assertFalse(UserPluginStore(host.storage()).load("button_note")!!.on)
        rt.deactivate()
    }

    @Test fun accessIsSeenWhenItAsksNothingOrSomethingWasApproved() {
        val m = (ManifestParser.parse(manifest("a", "WATCH_BUTTON_PRESSED", "watch.setSetting:note")) as ManifestResult.Ok).manifest
        val p = example.copy(approved = emptySet())
        assertFalse(JsRuntimePlugin.accessSeen(p, m))
        assertTrue(JsRuntimePlugin.accessSeen(p.copy(approved = setOf("watch.setSetting:note")), m))
        // An approval of something it no longer asks for is no approval.
        assertFalse(JsRuntimePlugin.accessSeen(p.copy(approved = setOf("watch.setSetting:x")), m))
        val none = (ManifestParser.parse(manifest("b", "", "")) as ManifestResult.Ok).manifest
        assertTrue(JsRuntimePlugin.accessSeen(p, none))
    }

    /** A plugin with a top-level timer, as the weather plugin: its start is refused while timers is not approved. */
    private val ticker = StoredPlugin(
        "ticker", PluginFiles(mapOf(Manifest.FILE to """
            id: ticker
            name: Ticker
            version: 0.1.0
            spi: ${io.github.excusemi.pulsesquared.plugin.api.PluginApi.VERSION}
            permissions:
              actions: [watch.setSetting:note]
              timers: true
        """.trimIndent(), "index.js" to "every(15, () => {});")), on = false, approved = emptySet(),
    )
    private val waits = "Uit: wacht opnieuw op je toestemming, zet hem aan om toe te staan"

    @Test fun aRestoredPluginIsNeverStartedAndWaitsForApprovalNotAnError() = runBlocking {
        // As a restore brings it: off, nothing approved.
        val (rt, host) = runtime(QuickJsEngine(), ticker)
        rt.activate(host)
        assertEquals(waits, rt.views["ticker"]!!.status)
        assertEquals(waits, rt.ui.userPlugins().single { it.id == "ticker" }.status)
        // The switch alone does not start it: it stays off and still waits for approval.
        rt.setOn("ticker", true)
        assertFalse(UserPluginStore(host.storage()).load("ticker")!!.on)
        assertEquals(waits, rt.views["ticker"]!!.status)
        assertTrue(JsRuntimePlugin.userPluginStates().none { it.running })
        // Approved and turned on: it runs.
        rt.approveAndTurnOn("ticker", setOf("timers", "watch.setSetting:note"))
        assertTrue(UserPluginStore(host.storage()).load("ticker")!!.on)
        assertEquals("Aan", rt.views["ticker"]!!.status)
        rt.deactivate()
    }

    @Test fun aStartRefusedForAMissingApprovalIsNoPluginError() = runBlocking {
        // On, part approved: its top-level timer is refused. Off, waiting for approval, not "stopped after an error".
        val (rt, host) = runtime(QuickJsEngine(), ticker.copy(on = true, approved = setOf("watch.setSetting:note")))
        rt.activate(host)
        assertFalse(UserPluginStore(host.storage()).load("ticker")!!.on)
        assertEquals(waits, rt.views["ticker"]!!.status)
        rt.deactivate()
    }
}
