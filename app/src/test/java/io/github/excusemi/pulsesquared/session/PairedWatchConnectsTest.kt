package io.github.excusemi.pulsesquared.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Before: right after a pairing the watch appeared and the app ignored it. */
class PairedWatchConnectsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val address = "AA:00:00:00:00:02"

    // No session manager of an earlier test follows the opened watch here.
    @Before fun clean() { OpenedWatch.listener = null; KeepConnected.resetForTest(); OpenOnConnect.cancelWaiting() }

    @After fun reset() { OpenOnConnect.cancelWaiting(); OpenedWatch.close(); scope.cancel(); KeepConnected.resetForTest() }

    @Test
    fun theDeviceAppearedRightAfterAPairingIsAdmittedForEveryModel() {
        WatchPairing.paired(address, scope)
        // Keep connected off, and the name not stored yet (the pairing writes it a moment later): still admitted.
        for (name in listOf("", "CASIO GBX-H5600", "CASIO DW-H5600", "CASIO OCW-S400")) {
            assertTrue(name, KeepConnected.admits(name, address, background = false, waitingFor = OpenOnConnect.waiting.value))
        }
    }

    @Test
    fun theWatchListAdmitsItWhileItIsOpen() {
        WatchList.show()
        try {
            WatchList.pairingStarted()
            WatchPairing.paired(address, scope)
            assertTrue(WatchList.admits(address))
        } finally { WatchList.hide() }
    }
}
