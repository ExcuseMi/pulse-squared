package io.github.excusemi.pulsesquared.pairing

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.plugins.RePairHold
import io.github.excusemi.pulsesquared.plugins.holdUndecided
import io.github.excusemi.pulsesquared.session.ConnectionCause
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.testutil.quietSettingsAccess
import io.github.excusemi.pulsesquared.ui.devices.DevicesViewModel
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.RestoredWatches
import io.github.excusemi.pulsesquared.watch.WatchIdentity
import io.github.excusemi.pulsesquared.watch.WatchIds
import androidx.lifecycle.viewModelScope
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.IGShockAPI
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A watch restored from a backup is paired at a new address and the app ends before the join or the answer to "Same
 * watch as X?" (review of 0.1.508): the next start decides it as the pairing would have; before, the new watch became a
 * second, empty one for good. With the app's own page and plugin hub. Made-up watches.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class RestoredPairingCutShortTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val kv = AppStores.LocalKeyValueStore(context)
    private val identity = WatchIdentity(kv)
    private var linked = listOf<IGShockAPI.Association>()
    private val repository = mockk<GShockRepository>(relaxed = true).also {
        every { it.getAssociations(any()) } answers { linked.map { a -> a.address } }
        every { it.getAssociationsWithNames(any()) } answers { linked }
        every { it.disassociate(any(), any()) } answers { linked = linked.filterNot { a -> a.address.equals(secondArg<String>(), ignoreCase = true) } }
    }

    private val gbx = "CASIO GBX-H5600"
    private val old = "D1:00:00:00:00:02"
    private val id = "gshock-d10000000001"
    private val other = "D1:00:00:00:00:09"
    private val new = "D1:00:00:00:00:03"

    @Before fun setUp() {
        clear()
        WatchIds.identity = identity
    }

    /** What the pages, hubs and coordinators of this test run in. */
    private val scopes = mutableListOf<CoroutineScope>()
    private fun coordinator() = CompanionDeviceCoordinator(context, repository).also { scopes += it.coordinatorScope }

    @After fun tearDown() {
        // Their work ends first: a page still reading its cards stores the name of a watch's history file, after the
        // store was cleared, and the next test (of any class) finds a removed watch.
        scopes.forEach { it.cancel() }
        until("the work of the test ended") { scopes.all { it.coroutineContext.job.isCompleted } }
        clear()
        WatchIds.identity = null
    }

    private fun clear() {
        runBlocking { LocalDataStorage.deleteMatching(context) { true } }
        KeepConnected.resetForTest()
        RePairHold.release(new)
    }

    private fun restored(vararg more: Pair<String, String>) {
        kv.putAll(mapOf("DeviceAddresses" to old, "DeviceName_$old" to gbx, "watch.id.D10000000002" to id) + more)
        RestoredWatches.mark(kv, LocalDataStorage.getDeviceAddresses(context), 1L)
    }

    /** Android has the new watch, bonded, and the app knows its address: its process ended there. */
    private fun pairedThenEnded() {
        linked = listOf(IGShockAPI.Association(new, gbx))
        runBlocking { LocalDataStorage.addDeviceAddress(context, new); LocalDataStorage.setDeviceName(context, new, gbx) }
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        shadowOf(adapter.getRemoteDevice(new)).setBondState(BluetoothDevice.BOND_BONDED)
    }

    /** A new process: the watch may connect before any page is open. */
    private fun startWithoutPage(): PluginHub {
        val hub = PluginHub(context, repository, mockk(relaxed = true), mockk(relaxed = true), quietSettingsAccess(), SessionManager(repository))
        scopes += hub.scope
        hub.holdUndecided()
        runBlocking { coordinator().init() }
        hub.onSessionReady(new, gbx, ConnectionCause.WATCH)
        hub.settle(new, gbx)
        return hub
    }

    private fun openPage(hub: PluginHub) = DevicesViewModel(repository, SessionManager(repository), context, hub).also {
        scopes += it.viewModelScope
        it.companionDeviceCoordinator = coordinator()
    }

    private fun until(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) {
            assertTrue(what, System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    @Test fun theOneRestoredWatchIsJoinedAtTheNextStart() {
        restored()
        pairedThenEnded()
        val hub = startWithoutPage()
        assertFalse("not decided without the page", identity.decided(new))
        assertTrue("no plugin hears of a second watch", RePairHold.waiting(new))
        val page = openPage(hub)
        until("joined, one card") { identity.of(new) == id && LocalDataStorage.getDeviceAddresses(context) == listOf(new) }
        assertNull(page.rePair.value)
        until("held no more") { !RePairHold.waiting(new) }
    }

    @Test fun withTwoWatchesOfTheModelTheQuestionComesBack() {
        restored("DeviceAddresses" to "$old,$other", "DeviceName_$other" to gbx)
        pairedThenEnded()
        val hub = startWithoutPage()
        val page = openPage(hub)
        until("asked") { page.rePair.value != null }
        assertEquals(new, page.rePair.value!!.newAddress)
        assertEquals(setOf(old, other), page.rePair.value!!.candidates.map { it.address }.toSet())
        assertFalse("not guessed", identity.decided(new))
        page.replaceOld(context, page.rePair.value!!.candidates.first { it.address == old })
        until("joined to the one chosen") { identity.of(new) == id && LocalDataStorage.getDeviceAddresses(context).toSet() == setOf(new, other) }
    }

    @Test fun withoutARestoredWatchANewOneIsDecidedAtItsConnectionAsBefore() {
        kv.putAll(mapOf("DeviceAddresses" to "", "watch.id.D10000000002" to id, "watch.removed.D10000000002" to "1\t$gbx"))
        pairedThenEnded()
        startWithoutPage()
        assertTrue(identity.decided(new))
        assertFalse(RePairHold.waiting(new))
    }

    @Test fun openingARestoredCardDoesNotKeepItConnected() {
        restored()
        val page = openPage(startWithoutPage())
        until("listed") { page.pairedDevices.value.isNotEmpty() }
        page.open(page.pairedDevices.value.single { it.address == old })
        until("opened") { LocalDataStorage.get(context, "LastDeviceAddress") == old && page.watchName.value == gbx }
        assertEquals(emptySet<String>(), KeepConnected.kept.value)
        // Paired at its own address: kept at once, before its restored mark goes.
        runBlocking { KeepConnected.added(context, old, gbx) }
        assertEquals(setOf(old), KeepConnected.kept.value)
    }
}
