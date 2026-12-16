package io.github.excusemi.pulsesquared.plugins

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
import io.github.excusemi.pulsesquared.plugin.api.UserPlugin
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A built-in plugin is an instance per watch it is on for. The setup of one watch's time is the
 * first watch's (on, with nothing to move); a later watch starts off. Off for a watch: it does not see that watch and
 * its writes there are refused.
 */
class PluginInstancesTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val a = WatchId("gshock-aaaaaaaaaaaa")
    private val b = WatchId("gshock-bbbbbbbbbbbb")

    @After fun tearDown() { scope.cancel() }

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private class P(override val access: PluginAccess, override val isRuntime: Boolean = false, override val id: String = "p") : WatchPlugin {
        override val name = "P"
        override val version = "1"
        override val apiVersion = PluginApi.VERSION
        override suspend fun activate(host: PluginHost) {}
        override suspend fun deactivate() {}
        override suspend fun onEvent(event: WatchEvent) {}
    }

    private val all = PluginAccess(reads = DataUse.entries.toSet(), controls = Control.entries.toSet())
    private val kv = Mem().apply { put("per_watch_owner", a.key) }
    private val both = EventContext.of(listOf(PairedWatch(a, "CASIO GBX-H5600", emptySet(), true), PairedWatch(b, "CASIO GMW-B5000", emptySet(), true)))

    private fun hub(): PluginHub = mockk<PluginHub>(relaxed = true).also { h ->
        every { h.scheduler } returns CommandScheduler(scope, connected = { true }, transferRunning = { false })
        every { h.runtime } returns PluginRuntime(scope, hostFor = { mockk(relaxed = true) }, log = { _, _ -> })
        every { h.capsOf(any()) } returns emptySet()
        coEvery { h.showNotification(any(), any()) } returns CommandScheduler.DONE
        every { h.kv } returns kv
        every { h.eventFeed.context(any()) } returns both
    }

    private val note = WatchNotification(NotificationKind.GENERIC, "app", "t", "x")

    @Test fun theFirstWatchKeepsThePluginALaterWatchStartsOff() = runBlocking {
        val host = AppPluginHost(hub(), P(all))
        assertEquals("only its instances' watches", listOf(a), host.context().pairedWatches().map { it.id })
        assertEquals(PluginResult.Ok(Delivered.NOW), host.notify(a, note))
        assertEquals(FailReason.INVALID, (host.notify(b, note) as PluginResult.Failed).reason)
        kv.put("${b.key}/plugin_on.p", "on")
        assertEquals(listOf(a, b), host.context().pairedWatches().map { it.id })
        assertEquals(PluginResult.Ok(Delivered.NOW), host.notify(b, note))
    }

    @Test fun aJsPluginHasItsOwnSwitchPerWatchAndTheRuntimeSeesEveryWatch() = runBlocking {
        val runtime = AppPluginHost(hub(), P(all, isRuntime = true, id = "jsruntime"))
        assertEquals(listOf(a, b), runtime.context().pairedWatches().map { it.id })
        val user = runtime.userPlugin(UserPlugin("counter", "Counter", "0.1.0"))
        // Where it is on its notify is refused as not declared (JS plugins fire triggers); where it is off, as off.
        assertEquals(FailReason.NOT_DECLARED, (user.notify(a, note) as PluginResult.Failed).reason)
        assertEquals(FailReason.INVALID, (user.notify(b, note) as PluginResult.Failed).reason)
        kv.put("${b.key}/plugin_on.${PluginInstances.userKey("counter")}", "on")
        assertEquals(FailReason.NOT_DECLARED, (user.notify(b, note) as PluginResult.Failed).reason)
        assertEquals("the built-in plugin p is still off there", false, PluginWatches.on(kv, a.key, "p", b.key))
    }
}
