package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H2
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.watch.WatchIds
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Review item 9: A's LifeLog transfer makes only A busy; B's setting reads and writes go on. */
@RunWith(RobolectricTestRunner::class)
class R09BusyIsPerWatchTest {
    private lateinit var w: TwoWatches

    @Before fun setUp() { w = TwoWatches(H1, H2) }

    @After fun tearDown() {
        H5600Session.inFlightOf(WatchIds.of(H1.address)).set(false)
        w.close()
    }

    @Test fun aTransferOfAMakesOnlyABusy() = runBlocking {
        w.connect(H1.address)
        w.connect(H2.address)
        val access = WatchSettingsAccess()
        H5600Session.inFlightOf(WatchIds.of(H1.address)).set(true)
        assertEquals(true, w.repository.onWatch(H1.address) { access.isBusy })
        assertEquals(false, w.repository.onWatch(H2.address) { access.isBusy })
        assertTrue("no watch named: any transfer counts", H5600Session.busy(null))
        assertFalse(H5600Session.busy(WatchIds.of(H2.address)))
    }

    @Test fun aReadOfNoWatchNamedHasTheOneFlag() {
        assertSame(H5600Session.inFlight, H5600Session.inFlightOf(""))
        assertSame(H5600Session.inFlightOf(WatchIds.of(H1.address)), H5600Session.inFlightOf(WatchIds.of(H1.address)))
    }
}
