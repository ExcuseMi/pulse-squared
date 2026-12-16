package io.github.excusemi.pulsesquared.plugins

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.plugin.api.Control
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.Delivered
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchCommand
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A plugin's host object: revoked after stop (B3), refresh (H5), all-or-nothing settings (S5), history bounds. */
class AppPluginHostTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val w = WatchId("gshock-aabbccddeeff")

    @After fun tearDown() = scope.cancel()

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private class P(override val access: PluginAccess) : WatchPlugin {
        override val id = "p"
        override val name = "P"
        override val version = "1"
        override val apiVersion = PluginApi.VERSION
        override suspend fun activate(host: PluginHost) {}
        override suspend fun deactivate() {}
        override suspend fun onEvent(event: WatchEvent) {}
    }

    private val all = PluginAccess(reads = DataUse.entries.toSet(), controls = Control.entries.toSet())
    private val kv = Mem().apply { put("per_watch_owner", w.key) } // the one watch is the first watch

    private fun hub(connected: Boolean = true): PluginHub = mockk<PluginHub>(relaxed = true).also { h ->
        every { h.scheduler } returns CommandScheduler(scope, connected = { connected }, transferRunning = { false })
        every { h.runtime } returns PluginRuntime(scope, hostFor = { mockk(relaxed = true) }, log = { _, _ -> })
        every { h.capsOf(any()) } returns emptySet()
        every { h.connectedWatch() } returns if (connected) w else null
        every { h.isConnected(any()) } answers { connected && firstArg<io.github.excusemi.pulsesquared.plugin.api.WatchId>() == w }
        every { h.watchName(any()) } returns "CASIO GBX-H5600"
        coEvery { h.showNotification(any(), any()) } returns CommandScheduler.DONE
        every { h.kv } returns kv
        every { h.knowsWatch(any()) } returns true
    }

    private val note = WatchNotification(NotificationKind.GENERIC, "app", "t", "x")

    @Test fun aRevokedHostWritesNothingAndSaysStopped() = runBlocking {
        val h = hub()
        val host = AppPluginHost(h, P(all))
        assertEquals(PluginResult.Ok(Delivered.NOW), host.notify(w, note))
        host.revoke()
        val r = host.notify(w, note) as PluginResult.Failed
        assertEquals(FailReason.STOPPED, r.reason)
        assertEquals(FailReason.STOPPED, (host.command(w, WatchCommand.RefreshValues) as PluginResult.Failed).reason)
        // A notify is the plugin's routine trigger: it writes nothing itself.
        coVerify(exactly = 0) { h.showNotification(any(), any()) }
        coVerify(exactly = 1) { h.messageTrigger(any(), any(), any(), any(), any(), any()) }
        assertEquals("reads give nothing", io.github.excusemi.pulsesquared.plugin.api.EventContext.EMPTY, host.context())
        host.storage().put("token", "t")
        assertEquals("its storage still works (its screen may run while it is off)", "t", host.storage().get("token"))
    }

    @Test fun aRefreshGivesTheReadsResultAndKeepsToDelivery() = runBlocking {
        val h = hub()
        coEvery { h.refreshValues(any(), any(), any(), any()) } returns PluginResult.Failed(FailReason.TIMEOUT, "no answer")
        val host = AppPluginHost(h, P(all))
        assertEquals("the read's own result", FailReason.TIMEOUT, (host.command(w, WatchCommand.RefreshValues) as PluginResult.Failed).reason)
        val away = AppPluginHost(hub(connected = false), P(all))
        assertEquals(CommandScheduler.QUEUED, away.command(w, WatchCommand.RefreshValues, Delivery.NextConnection()))
        assertEquals(FailReason.NOT_CONNECTED, (away.command(w, WatchCommand.RefreshValues) as PluginResult.Failed).reason)
        val nothing = AppPluginHost(hub(), P(PluginAccess()))
        assertEquals("no data declared: no reads", FailReason.NOT_DECLARED, (nothing.command(w, WatchCommand.RefreshValues) as PluginResult.Failed).reason)
    }

    @Test fun settingsAreWrittenAllOrNothing() = runBlocking {
        val h = hub()
        val host = AppPluginHost(h, P(all))
        val unknown = host.command(w, WatchCommand.ChangeSettings(mapOf("step_goal" to 8000, "nope" to 1))) as PluginResult.Failed
        assertEquals(FailReason.NOT_SUPPORTED, unknown.reason)
        assertTrue(unknown.message.startsWith("nope:"))
        val bad = host.command(w, WatchCommand.ChangeSettings(mapOf("step_goal" to "lots"))) as PluginResult.Failed
        assertEquals(FailReason.INVALID, bad.reason)
        io.mockk.coVerify(exactly = 0) { h.writeSettings(any(), any(), any()) }
    }

    @Test fun aPluginNeverWritesTheHeartRateSensor() = runBlocking {
        val h = hub()
        val host = AppPluginHost(h, P(all))
        // Refused when asked, with the reason, also together with another setting: nothing is written.
        val asked = host.command(w, WatchCommand.ChangeSettings(mapOf("hr_measurement" to "always", "auto_light" to true))) as PluginResult.Failed
        assertEquals(FailReason.INVALID, asked.reason)
        assertEquals("the heart rate sensor is set by Heart rate sensor in the app", asked.message)
        io.mockk.coVerify(exactly = 0) { h.writeSettings(any(), any(), any()) }
    }

    @Test fun theHeartRateSettingIsAlsoRefusedWhenAWriteRuns() {
        io.github.excusemi.pulsesquared.utils.NightGuard.known = { emptyMap() }
        io.github.excusemi.pulsesquared.utils.NightGuard.clock = { java.time.LocalTime.of(12, 0) }
        try {
            assertEquals(AppPluginHost.HR_SENSOR, AppPluginHost.refusedAtRun(listOf("hr_measurement"))?.message)
            assertEquals(null, AppPluginHost.refusedAtRun(listOf("auto_light")))
            io.github.excusemi.pulsesquared.utils.NightGuard.clock = { java.time.LocalTime.of(3, 0) }
            assertEquals(AppPluginHost.HR_SENSOR, AppPluginHost.refusedAtRun(listOf("hr_measurement"))?.message)
            assertEquals(null, AppPluginHost.refusedAtRun(listOf("auto_light")))
        } finally {
            io.github.excusemi.pulsesquared.utils.NightGuard.reset()
        }
    }

    @Test fun aPluginsSettingAtNightIsRefusedWhenAskedAndNeverKept() = runBlocking {
        val g = io.github.excusemi.pulsesquared.utils.NightGuard
        g.install { null }
        g.known = { emptyMap() }
        g.clock = { java.time.LocalTime.of(3, 0) }
        val lines = ArrayList<String>()
        io.github.excusemi.pulsesquared.catalog.NightRefusals.clear()
        io.github.excusemi.pulsesquared.catalog.NightRefusals.log = { lines += it }
        try {
            val h = hub()
            val host = AppPluginHost(h, P(all))
            val why = g.reason(listOf(g.DEFAULT), heldUntil = g.DEFAULT.end + g.AFTER_MIN)
            for (d in listOf(Delivery.Now, Delivery.NextConnection(key = "k"))) {
                val r = host.command(w, WatchCommand.ChangeSettings(mapOf("auto_light" to true)), d) as PluginResult.Failed
                assertEquals(FailReason.INVALID, r.reason)
                assertEquals("auto_light not written, $why", r.message)
            }
            io.mockk.coVerify(exactly = 0) { h.writeSettings(any(), any(), any()) }
            // At run (a write queued by day that runs at night): refused the same, nothing kept.
            assertEquals("auto_light not written, $why", AppPluginHost.refusedAtRun(listOf("auto_light"), w.key)?.message)
            // Said once per setting and night.
            assertEquals(listOf("Night guard: auto_light not written, the night window ($why) [${w.key}]"), lines)
            // By day it may go.
            g.clock = { java.time.LocalTime.of(12, 0) }
            assertEquals(null, AppPluginHost.refusedAtRun(listOf("auto_light"), w.key))
        } finally {
            g.reset()
            io.github.excusemi.pulsesquared.catalog.NightRefusals.clear()
            io.github.excusemi.pulsesquared.catalog.NightRefusals.log = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }
        }
    }

    @Test fun historyRefusesALongRangeAndAnUnknownWatch() = runBlocking {
        val h = hub()
        val host = AppPluginHost(h, P(all))
        val today = java.time.LocalDate.of(2026, 11, 24)
        val long = host.history(w, DataKind.Days, HistoryRange.days(today.minusDays(401), today)) as PluginResult.Failed
        assertEquals(FailReason.INVALID, long.reason)
        every { h.knowsWatch(any()) } returns false
        assertEquals(FailReason.INVALID, (host.history(w, DataKind.Days, HistoryRange.days(today, today)) as PluginResult.Failed).reason)
    }


    @Test fun pluginsGetTheHubsMeasurementCatalogue() {
        val h = hub()
        val floors = io.github.excusemi.pulsesquared.plugin.api.MeasurementInfo("floors", "Floors", "floors", "day_total", listOf("health.stairs_up"), false)
        every { h.measurementCatalog(w) } returns listOf(floors)
        assertEquals("not the interface's empty default", listOf(floors), AppPluginHost(h, P(all)).measurementCatalog(w))
    }
}
