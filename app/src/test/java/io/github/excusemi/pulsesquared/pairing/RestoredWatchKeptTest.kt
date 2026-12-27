package io.github.excusemi.pulsesquared.pairing

import android.content.Context
import android.location.LocationManager
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.ui.devices.DeviceItem
import io.github.excusemi.pulsesquared.ui.devices.DevicesModel
import io.github.excusemi.pulsesquared.ui.devices.RePairCandidate
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.RemovedWatchData
import io.github.excusemi.pulsesquared.watch.RestoredWatches
import io.github.excusemi.pulsesquared.watch.WatchIdentity
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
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
 * Emulator round of 0.1.508, F1: a restored watch has no association on this phone, so the start after the restore
 * dropped its address. It was listed as removed, and its pairing had to guess: a watch paired again before the backup
 * became a second watch without its history. Made-up watches.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class RestoredWatchKeptTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val kv = AppStores.LocalKeyValueStore(context)
    private val identity = WatchIdentity(kv)
    private var linked = listOf<IGShockAPI.Association>()
    private val repository = mockk<GShockRepository>(relaxed = true).also {
        every { it.getAssociations(any()) } answers { linked.map { a -> a.address } }
        every { it.getAssociationsWithNames(any()) } answers { linked }
    }

    private val gbx = "CASIO GBX-H5600"
    private val first = "D1:00:00:00:00:01"
    /** The address after it was paired again on the old phone; its id is still the first one's. */
    private val old = "D1:00:00:00:00:02"
    private val id = "gshock-d10000000001"
    private val new = "D1:00:00:00:00:03"

    @Before fun setUp() {
        runBlocking { LocalDataStorage.deleteMatching(context) { true } }
        shadowOf(context.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
    }

    @After fun tearDown() {
        runBlocking { LocalDataStorage.deleteMatching(context) { true } }
        KeepConnected.resetForTest()
    }

    private fun restore(vararg more: Pair<String, String>) {
        kv.putAll(mapOf(
            "DeviceAddresses" to old, "DeviceName_$old" to gbx, "KeepConnected_$old" to "on",
            "watch.id.D10000000001" to id, "watch.id.D10000000002" to id,
            "today.layout@$id" to "mine",
        ) + more)
        RestoredWatches.mark(kv, LocalDataStorage.getDeviceAddresses(context), 1L)
    }

    /** The app closed and opened, as it asks after a restore: a new process, so a new coordinator. */
    private fun start() = runBlocking { CompanionDeviceCoordinator(context, repository).init() }

    private fun removedIds() = RemovedWatchData(kv, identity).list(LocalDataStorage.getDeviceAddresses(context)).map { it.id }

    /** What a pairing of [new] finds, as the Watches page asks it. */
    private fun candidates(): List<RePairCandidate> {
        val listed = LocalDataStorage.getDeviceAddresses(context)
        return DevicesModel.rePairCandidates(new, gbx,
            listed.map { DeviceItem(it, it, false, modelName = LocalDataStorage.getDeviceName(context, it) ?: "?", watchKey = identity.of(it)) }, identity.removed(listed))
    }
    private fun joined() = DevicesModel.restoredMatch(candidates(), linked.map { it.address } + new) { RestoredWatches.isRestored(kv, it) }

    @Test fun aWatchPairedAgainBeforeTheBackupIsJoinedAfterTheRestart() {
        restore()
        start()
        start()
        assertEquals(listOf(old), LocalDataStorage.getDeviceAddresses(context))
        assertEquals("not a removed watch", emptyList<String>(), removedIds())
        assertEquals(old, joined()?.address)
        assertEquals(id, identity.sameWatch(new, old).id)
        assertEquals("mine", LocalDataStorage.get(context, "today.layout@${identity.of(new)}"))
    }

    @Test fun nothingLooksForTheOldAddressMeanwhile() {
        restore()
        start()
        assertTrue("not dialed, no word that it is away", KeepConnected.kept.value.isEmpty())
        assertEquals("its choice waits for the pairing", "on", LocalDataStorage.get(context, "KeepConnected_$old"))
        verify(exactly = 0) { repository.startFallbackScan(any(), match { old in it }, any()) }
    }

    @Test fun oncePairedHereItIsAWatchLikeAnyOther() {
        restore()
        // Its address did not change: Android's association is of the restored address itself.
        linked = listOf(IGShockAPI.Association(old.lowercase(), gbx))
        start()
        assertFalse(RestoredWatches.isRestored(kv, old))
        assertEquals(setOf(old), KeepConnected.kept.value)
        // Its association taken away in Android's settings later: cleaned up as before.
        linked = emptyList()
        start()
        assertEquals(emptyList<String>(), LocalDataStorage.getDeviceAddresses(context))
        assertEquals(listOf(id), removedIds())
    }

    @Test fun aJoinCutShortLeavesNoSecondCard() {
        restore()
        // The app ended after the new address took the id, before the old entry went.
        identity.sameWatch(new, old)
        linked = listOf(IGShockAPI.Association(new, gbx))
        start()
        assertEquals(listOf(new), LocalDataStorage.getDeviceAddresses(context))
        assertFalse(RestoredWatches.isRestored(kv, old))
        assertEquals(emptyList<String>(), removedIds())
    }

    @Test fun twoRestoredWatchesOfOneModelAreAskedAbout() {
        val other = "D1:00:00:00:00:09"
        restore("DeviceAddresses" to "$old,$other", "DeviceName_$other" to gbx)
        start()
        assertEquals(listOf(old, other), candidates().map { it.address })
        assertNull(joined())
    }

    @Test fun aRemovedWatchStaysRemovedAndIsNeverTakenForTheRestoredOne() {
        val gone = "D1:00:00:00:00:07"
        restore("watch.id.D10000000007" to "gshock-d10000000007", "watch.removed.D10000000007" to "1\t$gbx", "night.read@gshock-d10000000007" to "x")
        start()
        assertEquals(listOf(old), LocalDataStorage.getDeviceAddresses(context))
        assertEquals(listOf("gshock-d10000000007"), removedIds())
        // Which of the two was paired is not known: the person says it.
        assertEquals(listOf(old, gone), candidates().map { it.address })
        assertNull(joined())
    }

    @Test fun anAddressWithoutAssociationThatNoRestoreBroughtIsStillCleanedUp() {
        kv.putAll(mapOf("DeviceAddresses" to old, "DeviceName_$old" to gbx))
        start()
        assertEquals(emptyList<String>(), LocalDataStorage.getDeviceAddresses(context))
    }
}
