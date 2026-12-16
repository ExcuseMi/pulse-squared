package io.github.excusemi.pulsesquared.multiwatch

import android.bluetooth.BluetoothDevice
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.SessionManager
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Whether a plugin's watch was connected mixed the acting watch with the focused session's phase: with the
 * focused session null or closed, B's wake-up buzz, insights, surf alert, scheduled writes and notifications were
 * skipped (NOT_CONNECTED). It is now B's own session that says so.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PluginConnectedWatchTest {
    private val a = "AA:00:00:00:00:01"
    private val b = "BB:00:00:00:00:02"
    private val c = "CC:00:00:00:00:03"
    private val devA = mockk<BluetoothDevice> { every { address } returns a }
    private val devB = mockk<BluetoothDevice> { every { address } returns b }
    private fun keyOf(address: String) = "key-$address"

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        OpenedWatch.close()
        KeepConnected.resetForTest()
    }

    @After fun tearDown() {
        OpenedWatch.close()
        Dispatchers.resetMain()
    }

    private fun connect(m: SessionManager, device: BluetoothDevice) {
        m.onConnecting(device, device.address)
        m.onDeviceAddress(device.address, device.address)
        m.onSetupComplete(device, device.address)
        m.onConnected(address = device.address)
    }

    @Test fun theWatchsOwnSessionSaysItIsConnectedWhateverTheFocus() {
        val m = SessionManager(mockk<GShockRepository>(relaxed = true))
        connect(m, devA)
        connect(m, devB)
        // The screens open an offline watch: no focused session.
        OpenedWatch.open(c)
        assertNull(m.currentSession.value)
        assertEquals(b, PluginHub.readyAddressOf(m, keyOf(b), ::keyOf, held = { false }))
        assertEquals(a, PluginHub.readyAddressOf(m, keyOf(a), ::keyOf, held = { false }))
        // A's session ends while it is focused: B stays connected for its plugins.
        OpenedWatch.open(a)
        m.onDisconnected(devA, "Watch Disconnected", address = a)
        assertNull(PluginHub.readyAddressOf(m, keyOf(a), ::keyOf, held = { false }))
        assertEquals(b, PluginHub.readyAddressOf(m, keyOf(b), ::keyOf, held = { false }))
        // A watch held for "Same watch?" is not connected for the plugins yet.
        assertNull(PluginHub.readyAddressOf(m, keyOf(b), ::keyOf, held = { it == b }))
    }

    @Test fun theBackgroundFeaturesAskForTheirOwnWatch() {
        val roots = listOf("wakeup/WatchWakeUpBuzz.kt", "insights/InsightsRunner.kt", "surf/SurfWorker.kt")
            .map { File("src/main/java/io/github/excusemi/pulsesquared/$it").readText() }
        roots.forEach { src ->
            assertFalse("hub.connectedWatch()" in src)
            // Each names its own watch: by its session, or (the wake-up buzz) straight on the live watch's address.
            assertTrue("connectedWatchAt(" in src || "hub.buzzWatch(address," in src)
        }
        val hub = File("src/main/java/io/github/excusemi/pulsesquared/plugins/PluginHub.kt").readText()
        assertTrue("the scheduler asks each watch's own session", "connected = { w -> isConnected(w) }" in hub)
        val delivery = File("src/main/java/io/github/excusemi/pulsesquared/plugins/PluginHubDelivery.kt").readText()
        val show = delivery.substringAfter("suspend fun PluginHub.sendNotification").substringBefore("\n}\n")
        assertFalse(show, "connectedWatch()" in show)
    }
}
