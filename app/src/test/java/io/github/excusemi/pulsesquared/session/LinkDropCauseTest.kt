package io.github.excusemi.pulsesquared.session

import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.mockk.mockk
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Only real link losses count in the "Link dropped" log line: not an update or restart, Bluetooth off or a let-go. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LinkDropCauseTest {
    private val start = 1_000_000L
    private val later = start + LinkDropCause.SETTLE_MS + 60_000L

    @org.junit.Before fun setUp() = kotlinx.coroutines.Dispatchers.setMain(kotlinx.coroutines.test.UnconfinedTestDispatcher())

    @After fun tearDown() {
        kotlinx.coroutines.Dispatchers.resetMain()
        LinkKeeper.resetForTest()
        LinkKeeper.clock = System::currentTimeMillis
    }

    @Test fun aRealLossWhileTheProcessHoldsTheLinkWithBluetoothOnCounts() {
        assertNull(LinkDropCause.notCounted(linkUpHere = true, bluetoothOn = true, processStartMs = start, intendedAtMs = 0L, now = later))
        assertNull("Bluetooth state unknown: counts as before", LinkDropCause.notCounted(true, null, start, 0L, later))
        assertNull("a let-go long ago", LinkDropCause.notCounted(true, true, start, later - LinkDropCause.INTENDED_MS - 1, later))
    }

    @Test fun anUpdateOrRestartBluetoothOffOrALetGoDoNotCount() {
        assertNotNull("a link this process never had up (the process before an update)", LinkDropCause.notCounted(false, true, start, 0L, later))
        assertNotNull("the old process's link closing just after the start", LinkDropCause.notCounted(true, true, start, 0L, start + 30_000L))
        assertNotNull("Bluetooth off or turning off", LinkDropCause.notCounted(true, false, start, 0L, later))
        assertNotNull("the person's disconnect", LinkDropCause.notCounted(true, true, start, later - 2_000L, later))
    }

    /** The watch hangs up (0x13) about 51 s after a transfer by design: logged as expected, not counted as a problem. */
    @Test fun theWatchsHangUpAfterATransferDoesNotCount() {
        assertEquals(LinkDropCause.AFTER_TRANSFER, LinkDropCause.notCounted(true, true, start, 0L, later, afterTransfer = true))
        assertNull(LinkDropCause.notCounted(true, true, start, 0L, later, afterTransfer = false))
        val t = 50_000_000L
        org.avmedia.gshockapi.ble.DisconnectReason.onTransferEnded(t)
        org.avmedia.gshockapi.ble.DisconnectReason.onDisconnect(0x13, t + 51_000L, 390.0, 4, 1500)
        assertEquals(true, org.avmedia.gshockapi.ble.DisconnectReason.endedAfterTransfer(t + 51_500L))
        org.avmedia.gshockapi.ble.DisconnectReason.onDisconnect(0x13, t + 3 * 60_000L, 390.0, 4, 1500)
        assertEquals("long after the transfer: a link problem", false, org.avmedia.gshockapi.ble.DisconnectReason.endedAfterTransfer(t + 3 * 60_000L))
        org.avmedia.gshockapi.ble.DisconnectReason.lastTransferEndMs = 0L
    }

    @Test fun lettingTheWatchGoMarksTheDropAsIntended() {
        LinkKeeper.clock = { later }
        val watch = "AA:BB:CC:DD:EE:01"
        SessionManager(mockk<GShockRepository>(relaxed = true)).letGo(watch, "Disconnect pressed")
        assertEquals(later, LinkKeeper.intendedAt(watch))
        assertNotNull(LinkDropCause.notCounted(true, true, start, LinkKeeper.intendedAt(watch), later + 1_000L))
    }
}
