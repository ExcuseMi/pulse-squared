package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.catalog.CatalogStore
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.plugins.AppSettingWrites
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.ScreenWatch
import io.github.excusemi.pulsesquared.session.SessionState
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.testutil.TwoLinks
import io.github.excusemi.pulsesquared.ui.common.WatchFeatureManager
import io.github.excusemi.pulsesquared.ui.devices.DevicesModel
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watchvalues.ModelCaps
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.io.File
import java.util.concurrent.Executor
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import org.avmedia.gshockapi.GShockAPI
import org.avmedia.gshockapi.io.SettingWriteResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * The screens show the opened watch only. Two fake watches: a GBX-H5600 connected (on its own link) and a
 * GMW-B5000 opened but away. Every read and write of a screen goes to the GMW (or shows its kept values) and never to
 * the H5600; then the reverse, the H5600 opened.
 */
class ScreensShowTheOpenedWatchTest {
    private val h5600 = "AA:00:00:00:00:01"
    private val gmw = "BB:00:00:00:00:02"

    /** The GMW's model as kept at its last visit: five alarms, no step counter, no smart alarm. */
    private val gmwKept = mapOf("name" to "CASIO GMW-B5000", "alarmCount" to "5", "hasStepCounter" to "0", "hasTimer" to "1", "hasWorldCities" to "1")

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Before fun setUp() {
        kotlinx.coroutines.Dispatchers.setMain(kotlinx.coroutines.test.UnconfinedTestDispatcher())
        OpenedWatch.listener = null
        OpenedWatch.close()
        // The H5600 connected, on its own link.
        io.github.excusemi.pulsesquared.testutil.TestWatchLink.install(h5600, "CASIO GBX-H5600")
        WatchFeatureManager.keptOf = { key -> if (key == WatchIds.of(gmw)) gmwKept else emptyMap() }
        WatchFeatureManager.nameOf = { "" }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @After fun tearDown() {
        // A session manager made by a test stays told of the opened watch: never after this test.
        OpenedWatch.listener = null
        kotlinx.coroutines.Dispatchers.resetMain()
        OpenedWatch.close()
        io.github.excusemi.pulsesquared.testutil.TestWatchLink.release()
        WatchFeatureManager.keptOf = { emptyMap() }
        WatchFeatureManager.nameOf = { "" }
        KeepConnected.resetForTest()
    }

    @Test fun anOpenedWatchThatIsAwayIsNeverReadThroughTheConnectedOne() = runBlocking {
        OpenedWatch.open(gmw)
        assertFalse(ScreenWatch.linkIsShown())
        assertEquals(gmw, ScreenWatch.address())
        assertEquals(WatchIds.of(gmw), ScreenWatch.key())
        assertEquals("CASIO GMW-B5000", ScreenWatch.name())
        val api = mockk<GShockAPI>(relaxed = true)
        val repository = GShockRepository(api, mockk<WatchSettingsAccess>(relaxed = true))
        for (read in listOf<suspend () -> Any?>({ repository.getAlarms() }, { repository.getSettings() }, { repository.getBatteryLevel() },
            { repository.getTimer() }, { repository.getStepCount(true) }, { repository.getHomeTime() })) {
            try { read(); fail("a read of the away GMW reached the H5600's link") } catch (e: ScreenWatch.NotShown) { assertEquals(gmw, e.opened) }
        }
        coVerify(exactly = 0) { api.getAlarms() }
        coVerify(exactly = 0) { api.getSettings() }
        coVerify(exactly = 0) { api.getTimer() }
        // The reverse: the H5600 opened and on its link: its screens read it, on its own link (never the GMW's).
        OpenedWatch.open(h5600)
        assertTrue(ScreenWatch.linkIsShown())
        repository.getSettings()
        io.mockk.verify { api.watch(h5600) }
        io.mockk.verify(exactly = 0) { api.watch(gmw) }
    }

    @Test fun theAlarmSectionsAreTheOpenedWatchsOwn() {
        val features = WatchFeatureManager(mockk(relaxed = true))
        OpenedWatch.open(gmw)
        assertFalse("no smart alarm on the GMW", io.github.excusemi.pulsesquared.ui.alarms.smartAlarmShownFor(ScreenWatch.name()))
        assertFalse("no step counter on the GMW", features.isFeatureSupported("time.step_counter"))
        assertEquals("CASIO GMW-B5000", features.getWatchName())
        assertTrue(features.getAlarmCount() > 0)
        // The reverse: the H5600 opened and live: its own sections.
        OpenedWatch.open(h5600)
        assertTrue("the H5600 has its smart alarm", io.github.excusemi.pulsesquared.ui.alarms.smartAlarmShownFor(ScreenWatch.name()))
        assertEquals("CASIO GBX-H5600", features.getWatchName())
    }

    @Test fun theCardShowsStepsOnlyForAWatchThatCountsThem() {
        assertFalse(DevicesModel.countsSteps("CASIO GMW-B5000", gmwKept))
        assertTrue(DevicesModel.countsSteps("CASIO GBX-H5600"))
        val src = File("src/main/java/io/github/excusemi/pulsesquared/ui/devices/DevicesViewModel.kt").readText()
        val summary = src.substringAfter("private fun summaryOf(address: String)").substringBefore("\n    }")
        assertFalse(summary, "CurrentWatch" in summary || "sessionState" in summary || "WatchInfo" in summary)
    }

    @Test fun aTapOnTheAwayWatchsPageIsNeverWrittenToTheConnectedWatch() = runBlocking {
        Events.install(null, Executor { it.run() }); Events.clear(); Events.sink = {}
        AppSettingWrites.clear()
        NightGuard.known = { emptyMap() }
        // Noon: outside the night window whatever the hour the tests run (the app guards every watch setting at night).
        NightGuard.clock = { java.time.LocalTime.NOON }
        try {
            val links = TwoLinks(a = h5600, b = gmw).also { it.down += gmw }
            val access = mockk<WatchSettingsAccess>(relaxed = true)
            coEvery { access.write(any(), any()) } returns SettingWriteResult.Done
            val store = CatalogStore(access, links.repository, mockk(relaxed = true), mockk(relaxed = true))
            OpenedWatch.open(gmw)
            val out = store.write(SettingsCatalog.find("step_goal")!!, 9000)
            assertTrue(out is WriteOutcome.Failed)
            assertEquals(emptyList<String>(), links.ran)
            coVerify(exactly = 0) { access.write(any(), any()) }
        } finally {
            NightGuard.reset(); Events.clear(); AppSettingWrites.clear()
        }
    }

    @Test fun openingAWatchNeverDialsWaitsOrLetsGo() {
        // Opening a watch only changes which watch the screens show (DevicesViewModel.open): no dial, no let-go.
        val vm = java.io.File("src/main/java/io/github/excusemi/pulsesquared/ui/devices/DevicesViewModel.kt").readText()
        val open = vm.substringAfter("fun open(device: DeviceItem) {").substringBefore("\n    }")
        assertFalse(open, "connect" in open.lowercase() || "letGo" in open || "disconnect" in open.lowercase())
        // A watch that connects when it asks is never "Waiting" when it is away.
        KeepConnected.resetForTest(gmw)
        assertEquals(WatchStatus.NOT_CONNECTED, WatchStatus.of(gmw, SessionState(), keepsConnected = true, sync = true))
        assertEquals(WatchStatus.WAITING, WatchStatus.of(h5600, SessionState(), keepsConnected = true))
    }

    @Test fun theInactivityTimeoutNeverLetsTheConnectedWatchGoForTheOpenedOne() {
        val repository = mockk<GShockRepository>(relaxed = true)
        val m = io.github.excusemi.pulsesquared.session.SessionManager(repository)
        val dev = mockk<android.bluetooth.BluetoothDevice> { io.mockk.every { address } returns h5600 }
        m.onConnecting(dev, h5600); m.onSetupComplete(dev, h5600); m.onConnected(address = h5600)
        OpenedWatch.open(gmw)
        assertTrue("nothing of the GMW to let go: the timeout keeps every link", m.keepsLinkNow())
        m.disconnectShown()
        io.mockk.verify(exactly = 0) { repository.disconnect() }
        io.mockk.verify(exactly = 0) { repository.disconnect(any<String>()) }
        // The reverse: the H5600 opened, without Keep connected: only its own link goes.
        OpenedWatch.open(h5600)
        m.disconnectShown()
        io.mockk.verify(exactly = 0) { repository.disconnect() }
        io.mockk.verify(exactly = 1) { repository.disconnect(h5600) }
    }

    @Test fun aChangeOnTheGmwsPageWaitsForTheGmwAndNeverGoesToTheH5600() {
        OpenedWatch.open(gmw)
        val live = io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.live
        assertEquals("the queue sees the GMW away", null, live)
        val queueWatch = io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.connectedKey(live,
            io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(mockk(relaxed = true)))
        assertEquals("the change waits for the GMW", WatchIds.of(gmw), queueWatch)
        // The reverse: the H5600 opened and on its link: the queue's watch is the H5600, connected.
        OpenedWatch.open(h5600)
        assertEquals(WatchIds.of(h5600), io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.live)
    }

    @Test fun keptValuesMeetWhetherByAddressOrById() {
        val kv = object : io.github.excusemi.pulsesquared.watch.KeyValueStore {
            val m = HashMap<String, String>()
            override fun get(key: String) = m[key]
            override fun put(key: String, value: String) { m[key] = value }
            override fun delete(key: String) { m.remove(key) }
        }
        val store = io.github.excusemi.pulsesquared.watchkept.WatchKeptStore(kv)
        store.timer(gmw, 90)
        assertEquals(90, store.load(WatchIds.of(gmw))?.timer)
        assertEquals(null, store.load(WatchIds.of(h5600)))
        val syncs = io.github.excusemi.pulsesquared.watchkept.KeptSyncs(kv)
        syncs.save(gmw, 1_000L)
        assertEquals(1_000L, syncs.load(WatchIds.of(gmw)))
    }

    @Test fun eachPageValueIsTheOpenedWatchsOwn() {
        val hBattery = io.github.excusemi.pulsesquared.battery.BatteryNow(WatchIds.of(h5600), 100, 1L, null, null)
        OpenedWatch.open(gmw)
        assertEquals(null, io.github.excusemi.pulsesquared.battery.WatchBattery.shown(mapOf(WatchIds.of(h5600) to hBattery), hBattery))
        val hSync = io.github.excusemi.pulsesquared.time.TimeSyncRecord(atMs = 5L, source = io.github.excusemi.pulsesquared.time.TimeSource.PHONE)
        assertEquals(null, io.github.excusemi.pulsesquared.time.TimeSyncStatus.shown(mapOf(WatchIds.of(h5600) to hSync), hSync))
        assertFalse("the GMW is never Reconnecting because the H5600 is kept",
            io.github.excusemi.pulsesquared.ui.device.DeviceRows.keptShown(setOf(h5600), gmw, sync = { it == gmw }))
        // The reverse.
        OpenedWatch.open(h5600)
        assertEquals(hBattery, io.github.excusemi.pulsesquared.battery.WatchBattery.shown(mapOf(WatchIds.of(h5600) to hBattery), null))
        assertEquals(hSync, io.github.excusemi.pulsesquared.time.TimeSyncStatus.shown(mapOf(WatchIds.of(h5600) to hSync), null))
        assertTrue(io.github.excusemi.pulsesquared.ui.device.DeviceRows.keptShown(setOf(h5600), h5600, sync = { it == gmw }))
    }

    @Test fun aSyncWatchsDropIsNeverRedialed() {
        val src = File("src/main/java/io/github/excusemi/pulsesquared/pairing/CompanionDeviceCoordinator.kt").readText()
        val drop = src.substringAfter("private fun onLinkDropped(address: String) {").substringBefore("startRedial(")
        assertTrue(drop, "WatchRoles.isSync(address)" in drop)
    }
}
