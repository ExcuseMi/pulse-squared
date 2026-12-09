package io.github.excusemi.pulsesquared.session

import android.bluetooth.BluetoothDevice
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.services.InactivityTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "Keep connected in background", per watch (no longer one at a time); on keeps the link, off is upstream's connect on request. */
@RunWith(RobolectricTestRunner::class)
class KeepConnectedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val a = "AA:BB:CC:DD:EE:01"
    private val b = "AA:BB:CC:DD:EE:02"
    private val h5600 = "CASIO GBX-H5600"
    /** Always connected too, but not the H5600 family: it keeps the setting. */
    private val ecb = "CASIO ECB-2000"

    @org.junit.Before fun clean() = KeepConnected.resetForTest()

    @After fun reset() = runBlocking {
        KeepConnected.set(context, a, false)
        KeepConnected.set(context, b, false)
        KeepConnected.resetForTest()
    }

    @Test
    fun turningItOnForBKeepsItOnForA() = runBlocking {
        KeepConnected.set(context, a, true)
        KeepConnected.set(context, b, true)
        assertTrue(KeepConnected.holds(a))
        assertTrue(KeepConnected.holds(b.lowercase()))
    }

    @Test
    fun aWatchTurnedOffIsAdmittedOnlyOnATapOrInABackgroundWindow() = runBlocking {
        KeepConnected.set(context, a, false)
        KeepConnected.set(context, b, true)
        assertFalse(KeepConnected.admits(ecb, a, background = false, waitingFor = null))
        assertTrue(KeepConnected.admits(ecb, a, background = false, waitingFor = a))
        assertTrue(KeepConnected.admits(ecb, a, background = true, waitingFor = null))
        assertTrue(KeepConnected.admits(ecb, b, background = false, waitingFor = null))
        // The H5600 family keeps connected always: admitted whatever was stored.
        assertTrue(KeepConnected.admits(h5600, a, background = false, waitingFor = null))
        // A watch that connects on its button press is admitted as upstream does.
        assertTrue(KeepConnected.admits("CASIO GW-B5600", a, background = false, waitingFor = null))
    }

    @Test
    fun onIsStillOnAfterAnAppRestartAndItsReconnectIsAdmitted() = runBlocking {
        KeepConnected.set(context, a, true)
        io.github.excusemi.pulsesquared.utils.LocalDataStorage.addDeviceAddress(context, a)
        KeepConnected.resetForTest() // the app process ends
        KeepConnected.load(context)
        io.github.excusemi.pulsesquared.utils.LocalDataStorage.removeDeviceAddress(context, a)
        assertTrue(KeepConnected.holds(a))
        assertTrue(KeepConnected.admits(h5600, a, background = false, waitingFor = null))
    }

    @Test
    fun aFreshProcessWithTheSettingStoredAdmitsOnlyTheKeptWatch() = runBlocking {
        KeepConnected.set(context, a, true)
        KeepConnected.set(context, b, false)
        KeepConnected.resetForTest() // the system starts the process for the watch: no screen, nothing read yet
        kotlinx.coroutines.runBlocking { listOf(a, b).forEach { io.github.excusemi.pulsesquared.utils.LocalDataStorage.addDeviceAddress(context, it) } }
        KeepConnected.ensureLoaded(context)
        assertTrue(KeepConnected.admits(h5600, a, background = false, waitingFor = null))
        assertFalse(KeepConnected.admits(ecb, b, background = false, waitingFor = null))
        kotlinx.coroutines.runBlocking { listOf(a, b).forEach { io.github.excusemi.pulsesquared.utils.LocalDataStorage.removeDeviceAddress(context, it) } }
        // The coordinator reads the setting itself before it decides on a DeviceAppeared.
        val coordinator = java.io.File("src/main/java/io/github/excusemi/pulsesquared/pairing/CompanionDeviceCoordinator.kt").readText()
        val appeared = coordinator.substringAfter("EventAction(\"DeviceAppeared\")").substringBefore("KeepConnected.admits(")
        assertTrue(appeared.contains("KeepConnected.ensureLoaded(context)"))
    }

    @Test
    fun theDefaultFollowsTheModelsCapability() {
        assertTrue(KeepConnected.defaultFor("CASIO GBX-H5600"))
        assertTrue(KeepConnected.defaultFor("CASIO DW-H5600"))
        assertFalse(KeepConnected.defaultFor("CASIO OCW-S400"))
        assertFalse(KeepConnected.defaultFor("CASIO OCW-S7000"))
        assertFalse(KeepConnected.defaultFor(""))
    }

    @Test
    fun theKeptGbxIsNotDroppedByTheInactivityTimeoutBeforeItReportedItsAddress() = runBlocking {
        val device = mockk<BluetoothDevice> { every { address } returns a }
        val m = SessionManager(mockk<GShockRepository>(relaxed = true))
        val s = m.onConnecting(device)
        m.onDeviceName(h5600)
        s.setReady(button = ConnectionButton.ALWAYS_CONNECTED, cause = ConnectionCause.WATCH)
        KeepConnected.set(context, a, true)
        assertTrue(m.keepsLinkNow())
        assertFalse("disconnect" in inactivity(m.keepsLinkNow()))
    }

    @Test
    fun onMeansNoInactivityDisconnectOffMeansDisconnect() = runBlocking {
        val on = SessionState(watch = WatchSnapshot(name = h5600, address = a), button = ConnectionButton.ALWAYS_CONNECTED)
        assertFalse("off: the H5600 is let go as upstream does", on.keepsLink)
        assertTrue("disconnect" in inactivity(on.keepsLink))
        KeepConnected.set(context, a, true)
        assertTrue(on.keepsLink)
        assertFalse("disconnect" in inactivity(on.keepsLink))
    }

    @Test
    fun offALinkDropEndsTheVisitOnTheTheLinkWaits() = runBlocking {
        val device = mockk<BluetoothDevice> { every { address } returns a }
        fun dropped(): Boolean {
            val m = SessionManager(mockk<GShockRepository>(relaxed = true))
            val s = m.onConnecting(device)
            m.onDeviceName(h5600)
            s.setReady(button = ConnectionButton.ALWAYS_CONNECTED, cause = ConnectionCause.USER)
            m.onDisconnected(device, "Watch Disconnected")
            return s.isActive
        }
        assertFalse(dropped())
        KeepConnected.set(context, a, true)
        assertTrue(dropped())
    }

    @Test
    fun forgetTurnsItOff() = runBlocking {
        KeepConnected.set(context, a, true)
        KeepConnected.forget(context, a)
        assertFalse(KeepConnected.holds(a))
    }

    private fun inactivity(keepsLink: Boolean): List<String> {
        val calls = mutableListOf<String>()
        InactivityTimeout.run(keepsLink, goHome = { calls += "home" }, disconnect = { calls += "disconnect" }, tellDisconnected = { calls += "tell" })
        return calls
    }
}
