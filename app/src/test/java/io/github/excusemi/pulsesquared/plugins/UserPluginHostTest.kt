package io.github.excusemi.pulsesquared.plugins

import java.util.concurrent.Executor
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import io.github.excusemi.pulsesquared.events.ActorType
import io.github.excusemi.pulsesquared.events.EventFilter
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.PluginKind
import io.github.excusemi.pulsesquared.plugin.api.Control
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.RequestContext
import io.github.excusemi.pulsesquared.plugin.api.UserPlugin
import io.github.excusemi.pulsesquared.plugin.api.WatchCommand
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A JS plugin's writes through the runtime are its own requests: actor PLUGIN, kind USER, its id, via the runtime, its reason. */
class UserPluginHostTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val w = WatchId("gshock-aabbccddeeff")
    private val note = WatchNotification(NotificationKind.GENERIC, "Button note", "Pulse Squared", "Knop gedrukt")
    private val script = UserPlugin("button_note", "Button note", "0.1.0")

    @Before fun setUp() { Events.install(null, Executor { it.run() }); Events.clear(); Events.sink = {} }

    @After fun tearDown() { scope.cancel(); Events.clear(); Events.sink = { io.github.excusemi.pulsesquared.log.AppLog.eventLine(it) } }

    private class P(override val access: PluginAccess) : WatchPlugin {
        override val id = "jsruntime"
        override val name = "JavaScript runtime"
        override val version = "0.1.0"
        override val apiVersion = PluginApi.VERSION
        override suspend fun activate(host: PluginHost) {}
        override suspend fun deactivate() {}
        override suspend fun onEvent(event: WatchEvent) {}
    }

    private val hub: PluginHub = mockk<PluginHub>(relaxed = true).also { h ->
        every { h.scheduler } returns CommandScheduler(scope, connected = { true }, transferRunning = { false })
        io.github.excusemi.pulsesquared.plugins.TestSources().install(h)
        every { h.runtime } returns PluginRuntime(scope, hostFor = { mockk(relaxed = true) }, log = { _, _ -> })
        every { h.capsOf(any()) } returns emptySet()
        every { h.connectedWatch() } returns w
        every { h.isConnected(any()) } answers { firstArg<io.github.excusemi.pulsesquared.plugin.api.WatchId>() == w }
        every { h.watchName(any()) } returns "CASIO GBX-H5600"
        // The one watch is the first watch: its plugins are on for it.
        every { h.kv.get(any()) } answers { if (firstArg<String>() == "per_watch_owner") w.key else null }
        coEvery { h.showNotification(any(), any()) } returns CommandScheduler.DONE
        coEvery { h.writeSettings(any(), any(), any()) } returns CommandScheduler.DONE
    }

    private val runtimeAccess = PluginAccess(reads = setOf(DataUse.ACTIVITY_LOG), controls = setOf(Control.NOTIFICATIONS, Control.WATCH_SETTINGS, Control.USER_PLUGINS))

    @Test fun theRequestAndItsResultCarryTheJsPluginAsActorWithItsReason() = runBlocking {
        val host = AppPluginHost(hub, P(runtimeAccess)).userPlugin(script)
        val r = host.notify(w, note, Delivery.Now, RequestContext(reason = "example", causedBy = null))
        assertTrue(r.toString(), r is PluginResult.Ok)
        for (kind in listOf(EventKind.WATCH_NOTIFICATION_REQUESTED, EventKind.WATCH_NOTIFICATION_DONE)) {
            val e = Events.query(EventFilter(kinds = setOf(kind))).single()
            assertEquals(ActorType.PLUGIN, e.actor.type)
            assertEquals(PluginKind.USER, e.actor.pluginKind)
            assertEquals("button_note", e.actor.id)
            assertEquals(listOf("jsruntime"), e.actor.via)
            assertEquals("example", e.reason)
        }
        host.command(w, WatchCommand.ChangeSettings(mapOf("step_goal" to 8000)), Delivery.Now, RequestContext(reason = "goal"))
        val s = Events.query(EventFilter(kinds = setOf(EventKind.WATCH_SETTING_CHANGE_REQUESTED))).single()
        assertEquals("button_note" to PluginKind.USER, s.actor.id to s.actor.pluginKind)
    }

    @Test fun withoutTheControlAJsPluginCannotWrite() = runBlocking {
        val host = AppPluginHost(hub, P(runtimeAccess.copy(controls = setOf(Control.NOTIFICATIONS)))).userPlugin(script)
        val r = host.notify(w, note, Delivery.Now, RequestContext(reason = "example")) as PluginResult.Failed
        assertEquals(FailReason.NOT_DECLARED, r.reason)
        // A received notification is a write too: never the runtime's own.
        assertEquals(FailReason.NOT_DECLARED, (host.notificationReceived(w, note, Delivery.Now) as PluginResult.Failed).reason)
        assertTrue(Events.query(EventFilter(kinds = setOf(EventKind.NOTIFICATION_RECEIVED))).isEmpty())
        coVerify(exactly = 0) { hub.showNotification(any(), any()) }
    }

    @Test fun aRevokedRuntimeRevokesItsJsPlugins() = runBlocking {
        val parent = AppPluginHost(hub, P(runtimeAccess))
        val host = parent.userPlugin(script)
        parent.revoke()
        assertEquals(FailReason.STOPPED, (host.notify(w, note) as PluginResult.Failed).reason)
    }

    @Test fun anIdThatIsNotAPluginIdIsRefused() = runBlocking {
        val host = AppPluginHost(hub, P(runtimeAccess)).userPlugin(UserPlugin("Home Assistant", "x", "1"))
        assertEquals(FailReason.NOT_DECLARED, (host.notify(w, note) as PluginResult.Failed).reason)
    }
}
