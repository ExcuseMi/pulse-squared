package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.GShockApplication
import io.github.excusemi.pulsesquared.MainEventHandler
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H2
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Kind
import io.github.excusemi.pulsesquared.plugin.api.Control
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.Delivered
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import io.github.excusemi.pulsesquared.plugins.AppPluginHost
import io.github.excusemi.pulsesquared.plugins.CommandScheduler
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.plugins.PluginRuntime
import io.github.excusemi.pulsesquared.plugins.PluginWatches
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Section 6 of the matrix (plugins) with U4 and U5 of section 9: the app's MainEventHandler over the two-watch
 * harness tells the plugins Connected and Disconnected once per watch's session, never on a focus change.
 */
@RunWith(RobolectricTestRunner::class)
class S06PluginsTest {
    private lateinit var w: TwoWatches
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Before fun setUp() { w = TwoWatches(H1, H2, G1) }

    @After fun tearDown() {
        scope.cancel()
        w.close()
    }

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private class P(override val id: String = "p") : WatchPlugin {
        override val name = "P"
        override val version = "1"
        override val apiVersion = PluginApi.VERSION
        override val access = PluginAccess(reads = DataUse.entries.toSet(), controls = Control.entries.toSet())
        override suspend fun activate(host: PluginHost) {}
        override suspend fun deactivate() {}
        override suspend fun onEvent(event: WatchEvent) {}
    }

    private val h1 = WatchId(H1.key)
    private val h2 = WatchId(H2.key)
    private val kv = Mem().apply { put("per_watch_owner", H1.key) }

    private fun hub(): PluginHub = mockk<PluginHub>(relaxed = true).also { h ->
        every { h.scheduler } returns CommandScheduler(scope, connected = { true }, transferRunning = { false })
        every { h.runtime } returns PluginRuntime(scope, hostFor = { mockk(relaxed = true) }, log = { _, _ -> })
        every { h.capsOf(any()) } returns emptySet()
        coEvery { h.showNotification(any(), any()) } returns CommandScheduler.DONE
        every { h.kv } returns kv
        every { h.eventFeed.context(any()) } returns EventContext.of(listOf(PairedWatch(h1, "CASIO GBX-H5600", emptySet(), true), PairedWatch(h2, "CASIO GBX-H5600", emptySet(), true)))
    }

    private val note = WatchNotification(NotificationKind.GENERIC, "app", "t", "x")

    private fun handler(): MainEventHandler {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<GShockApplication>()
        return MainEventHandler(app, w.repository, w.sessions, w.hub).also { it.setupEventSubscription() }
    }

    @Test fun p1_p6_aPluginIsOnForTheFirstWatchAndEachWatchHasItsOwnSwitch() {
        assertTrue("the first watch keeps the setup of one watch's time", PluginWatches.on(kv, H1.key, "p", H1.key))
        assertFalse("a later watch starts off", PluginWatches.on(kv, H1.key, "p", H2.key))
        kv.put("${H2.key}/plugin_on.p", "on")
        kv.put("${H1.key}/plugin_on.p", "off")
        assertTrue(PluginWatches.on(kv, H1.key, "p", H2.key))
        assertFalse("H2's switch never changes H1's", PluginWatches.on(kv, H1.key, "p", H1.key))
    }

    @Test fun p3_aWriteForAWatchThePluginIsOffForIsRefusedAndNothingIsSent() = runBlocking {
        val hub = hub()
        val host = AppPluginHost(hub, P())
        assertEquals(PluginResult.Ok(Delivered.NOW), host.notify(h1, note))
        assertEquals(FailReason.INVALID, (host.notify(h2, note) as PluginResult.Failed).reason)
        // A notify is the plugin's routine trigger: it writes nothing itself.
        coVerify(exactly = 0) { hub.showNotification(any(), any()) }
        coVerify(exactly = 1) { hub.messageTrigger(any(), any(), any(), any(), any(), any()) }
    }

    @Test fun p4_theRuntimeHearsBsEventsAndABuiltInPluginOnlyWhereItIsOn() {
        assertTrue(PluginHub.hears(isRuntime = true) { PluginWatches.on(kv, H1.key, "js_runtime", H2.key) })
        assertFalse(PluginHub.hears(isRuntime = false) { PluginWatches.on(kv, H1.key, "home_assistant", H2.key) })
    }

    @Test fun p5_u4_u5_connectedOncePerSessionNoneOnAFocusChangeAndAWatchBesideTheFocusedOneGetsIts() {
        w.withActionRunner()
        handler()
        w.connect(H1.address)
        w.focus(H1.address)
        // U5: H2 connects while H1 is opened: it gets its own Connected, card read and actions.
        w.connect(H2.address)
        val connected = w.recorder.of(Kind.PLUGIN).filter { it.what == "Connected" }
        assertEquals(listOf("H1", "H2"), connected.map { it.watch })
        assertEquals(setOf("H1", "H2"), w.recorder.of(Kind.ACTION).map { it.watch }.toSet())
        assertEquals(setOf("H1", "H2"), w.recorder.of(Kind.PLUGIN).filter { it.what == "values" }.map { it.watch }.toSet())
        // The connections' own work (card read, clock, sensor) settles first: quiet for a second.
        kotlinx.coroutines.runBlocking {
            var last = -1
            while (last != w.recorder.mark()) { last = w.recorder.mark(); kotlinx.coroutines.delay(1_000) }
        }
        // U4: the focus moves ten times: nothing is written, read, told or run.
        val mark = w.recorder.mark()
        repeat(10) {
            w.focus(H1.address); w.focus(H2.address); w.focus(null); w.focus("CC:00:00:00:00:09"); w.focus(H1.address)
        }
        assertEquals(emptyList<TwoWatches.Effect>(), w.recorder.work(mark))
        // A drop and the link's return keep the session: no second Connected, no Disconnected.
        w.drop(H2.address)
        w.connect(H2.address)
        assertEquals(emptyList<TwoWatches.Effect>(), w.recorder.work(mark, setOf(Kind.PLUGIN)).filter { it.what == "Connected" || it.what == "Disconnected" })
        // Its session ends once: one Disconnected, of H2.
        w.sessions.letGo(H2.address, "test")
        assertEquals(listOf("H2"), w.recorder.work(mark, setOf(Kind.PLUGIN)).filter { it.what == "Disconnected" }.map { it.watch })
    }

    @Test fun p5_aSyncWatchsVisitTellsThePluginsNothing() {
        handler()
        w.connect(H1.address)
        w.connect(G1.address)
        assertTrue(w.recorder.of(Kind.PLUGIN).none { it.watch == "G1" && it.what == "Connected" })
    }
}
