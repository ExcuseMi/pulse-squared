package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.data.repository.Watches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Kind
import io.github.excusemi.pulsesquared.pairing.CompanionDeviceCoordinator
import io.github.excusemi.pulsesquared.session.WatchRoles
import io.github.excusemi.pulsesquared.sync.SyncVisitRunner
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watchvalues.ModelCaps
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * At the app's start an always-connected GBX-H5600 whose stored name was missing was taken for a sync visit before
 * its model was known; it never is: its kept model, or its link, decides. And a visit keeps the battery for the card.
 */
@RunWith(RobolectricTestRunner::class)
class S11VisitRoleAtStartAndBatteryTest {
    private lateinit var w: TwoWatches
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() { w = TwoWatches(H1, G1) }

    @After fun tearDown() = w.close()

    private fun appeared(address: String) = CompanionDeviceCoordinator.onAppeared(address, "", background = true, now = w.clock.now()) { w.isConnectedTo(it) }

    @Test fun atStartTheHWithoutAStoredNameIsNotAVisitWhenItsModelWasKept() {
        // What the app's start reads: the model kept at H's last connection, in its own watch store.
        AppStores.watchStore(context).put(WatchIds.of(H1.address), ModelCaps.KEY, ModelCaps.encode(mapOf("name" to H1.name)))
        WatchRoles.load(context)
        // Its stored name is missing at the start (the case of the log).
        WatchRoles.nameOf = { null }
        WatchRoles.canKeep = { "H5600" in it }
        assertTrue(WatchRoles.known(H1.address))
        assertFalse(WatchRoles.isSync(H1.address))
        assertNotEquals(CompanionDeviceCoordinator.Appeared.VISIT, appeared(H1.address))
    }

    @Test fun withNothingStoredTheRoleWaitsForTheModelAndHIsNeverLetGo() = runBlocking {
        // Nothing stored for either watch: the model comes from each one's own link once it is up.
        WatchRoles.nameOf = { null }
        WatchRoles.modelOf = { a -> Watches.of(a)?.info?.name }
        assertFalse(WatchRoles.known(H1.address))
        assertFalse("an unknown watch is never a visiting one", WatchRoles.isSync(H1.address))
        assertNotEquals(CompanionDeviceCoordinator.Appeared.VISIT, appeared(H1.address))
        assertNotEquals(CompanionDeviceCoordinator.Appeared.VISIT, appeared(G1.address))
        assertTrue(WatchRoles.describe(H1.address).endsWith("(its model is not known yet)"))

        SyncVisitRunner(context, w.repository, w.sessions).start()
        val sh = w.connect(H1.address)
        w.connect(G1.address)
        // G's model, said by its link, makes its connection a visit that lets it go; H's makes it always connected.
        runCatching { withTimeout(30_000) { while (w.recorder.of(Kind.LET_GO).none { it.watch == "G1" }) delay(20) } }
            .onFailure { throw AssertionError("G was not let go: " + w.recorder.all.joinToString("\n")) }
        delay(300)
        assertTrue(w.recorder.of(Kind.LET_GO).none { it.watch == "H1" })
        assertTrue(sh.isActive)
        assertFalse(WatchRoles.isSync(H1.address))
        // Nothing stored: the line names H by the model its link said (logs name no address).
        val ready = w.recorder.of(Kind.LOG).filter { "GBX-H5600 ready," in it.what }
        assertTrue(ready.toString(), ready.any { "always connected" in it.what })
        assertTrue(w.recorder.of(Kind.LOG).none { it.watch == "H1" && "Sync visit" in it.what })
    }

    @Test fun aVisitKeepsTheBatteryWithItsReadAtForTheCard() = runBlocking {
        SyncVisitRunner(context, w.repository, w.sessions).start()
        val finished = io.github.excusemi.pulsesquared.ui.devices.CardRead.finished.value
        val hBefore = WatchBattery.readings(context, WatchIds.of(H1.address)).size
        w.connect(H1.address)
        w.connect(G1.address)
        runCatching { withTimeout(30_000) { while (w.recorder.of(Kind.LET_GO).none { it.watch == "G1" }) delay(20) } }
            .onFailure { throw AssertionError("no let-go: " + w.recorder.all.joinToString("\n")) }
        val line = w.recorder.of(Kind.LOG).map { it.what }.firstOrNull { "Sync visit" in it && "battery:" in it }
        assertTrue(w.recorder.all.joinToString("\n"), line != null && line.contains("%, kept for its card"))
        val level = Regex("battery: (\\d+) %").find(line!!)!!.groupValues[1].toInt()
        // Kept with its read-at (its battery history) and on its stored snapshot, and the card is told to load again.
        val readings = WatchBattery.readings(context, WatchIds.of(G1.address))
        assertEquals(level, readings.last().percent)
        assertTrue(readings.last().atMs > 0)
        val snapshot = io.github.excusemi.pulsesquared.ui.time.HomeSnapshotStore(AppStores.LocalKeyValueStore(context)).load(G1.address)
        assertEquals(level, snapshot?.batteryLevel)
        assertTrue(io.github.excusemi.pulsesquared.ui.devices.CardRead.finished.value > finished)
        assertTrue("H's battery untouched", WatchBattery.readings(context, WatchIds.of(H1.address)).size == hBefore)
    }
}
