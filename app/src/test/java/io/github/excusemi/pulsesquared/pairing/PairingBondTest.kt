package io.github.excusemi.pulsesquared.pairing

import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The bond of a new watch is followed after the Devices page went: a pairing cancelled in Android's dialog is undone. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PairingBondTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val scope = TestScope(StandardTestDispatcher())
    private val a = "AA:00:00:00:00:01"
    private val b = "BB:00:00:00:00:02"
    private val bonded = mutableListOf<String>()
    private val undone = mutableListOf<String>()
    private var ended = 0
    private val bond = PairingBond(app, scope, onBonded = { bonded += it.address }, onEnded = { ended++ }, onNotMade = { address, _ -> undone += address })

    private fun device(address: String) = app.getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(address)

    private fun broadcast(address: String, state: Int, previous: Int) {
        app.sendBroadcast(Intent(BluetoothDevice.ACTION_BOND_STATE_CHANGED).putExtra(BluetoothDevice.EXTRA_DEVICE, device(address))
            .putExtra(BluetoothDevice.EXTRA_BOND_STATE, state).putExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, previous))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun cancelled(address: String) = broadcast(address, BluetoothDevice.BOND_NONE, BluetoothDevice.BOND_BONDING)

    /** Android's dialog is open for [address] and the pairing opened the watch's screens: the page is gone. */
    private fun askThenLeave(knownBefore: Boolean = false, state: Int = BluetoothDevice.BOND_BONDING) {
        bond.pageShown()
        val d = device(a)
        shadowOf(d).setCreatedBond(true)
        bond.ask(d, knownBefore)
        // After it: Robolectric's createBond bonds at once.
        shadowOf(d).setBondState(state)
        bond.pageLeft()
    }

    @Test fun aPairingCancelledAfterThePageWentIsUndone() {
        askThenLeave()
        assertTrue("still followed", bond.listening)
        cancelled(b)
        assertEquals("another device's bond", emptyList<String>(), undone)
        cancelled(a)
        assertEquals(listOf(a), undone)
        assertFalse("nothing left to listen for", bond.listening)
    }

    @Test fun aBondMadeAfterThePageWentKeepsTheWatch() {
        askThenLeave()
        broadcast(a, BluetoothDevice.BOND_BONDED, BluetoothDevice.BOND_BONDING)
        assertEquals(listOf(a), bonded)
        assertFalse(bond.listening)
        scope.advanceTimeBy(61_000); scope.runCurrent()
        assertEquals(emptyList<String>(), undone)
        assertEquals("its timeout ended with it", 0, ended)
    }

    @Test fun aWatchKnownBeforeIsKept() {
        askThenLeave(knownBefore = true)
        cancelled(a)
        assertEquals(emptyList<String>(), undone)
        assertFalse(bond.listening)
    }

    @Test fun theTimeoutRunsOnAfterThePageWent() {
        askThenLeave(state = BluetoothDevice.BOND_NONE)
        scope.advanceTimeBy(61_000); scope.runCurrent()
        assertEquals(listOf(a), undone)
        assertFalse(bond.listening)
    }

    @Test fun aDialogStillOpenAtTheTimeoutIsDecidedByItsOwnEnd() {
        askThenLeave()
        scope.advanceTimeBy(61_000); scope.runCurrent()
        assertEquals(emptyList<String>(), undone)
        assertTrue(bond.listening)
        cancelled(a)
        assertEquals(listOf(a), undone)
    }

    @Test fun aRefusedRequestIsUndoneAtOnce() {
        bond.pageShown()
        val d = device(a)
        shadowOf(d).setCreatedBond(false)
        shadowOf(d).setBondState(BluetoothDevice.BOND_NONE)
        bond.ask(d, knownBefore = false)
        assertEquals(listOf(a), undone)
        assertEquals(1, ended)
    }

    @Test fun nothingIsListenedToWithoutAPageOrABond() {
        bond.pageShown()
        assertTrue(bond.listening)
        broadcast(b, BluetoothDevice.BOND_BONDED, BluetoothDevice.BOND_BONDING)
        assertEquals("the page hears every bond (some ROMs name no watch in the chooser's answer)", listOf(b), bonded)
        bond.pageLeft()
        assertFalse(bond.listening)
        askThenLeave()
        bond.stop()
        assertFalse("the view model went", bond.listening)
    }

    /** The owner outlives the page: the view model of the activity, not something remembered in the composable. */
    @Test fun thePageKeepsNoBondOfItsOwn() {
        val src = "src/main/java/io/github/excusemi/pulsesquared"
        val page = File("$src/ui/devices/DevicesScreen.kt").readText()
        assertFalse("PairingUndo(" in page || "PairingTimeout(" in page || "registerReceiver" in page)
        assertTrue("bond.stop()" in File("$src/ui/devices/DevicesViewModel.kt").readText().substringAfter("override fun onCleared()").substringBefore("\n    }\n"))
    }
}
