package io.github.excusemi.pulsesquared.session

import org.junit.Assert.assertEquals
import org.junit.Test

/** The status on a watch card follows the session: connected, waiting (kept connected, not here now), not connected. */
class WatchStatusTest {
    private val a = "AA:BB:CC:DD:EE:01"
    private val b = "AA:BB:CC:DD:EE:02"

    private fun ready(address: String, link: LinkState = LinkState.UP) =
        SessionState(phase = SessionPhase.Ready(EntryReason.BACKGROUND), watch = WatchSnapshot(address = address), link = link)

    @Test fun connectedNow() = assertEquals(WatchStatus.CONNECTED, WatchStatus.of(a, ready(a.lowercase()), keepsConnected = false))

    @Test fun keptConnectedButAwayIsWaiting() {
        assertEquals(WatchStatus.WAITING, WatchStatus.of(a, ready(a, LinkState.RECONNECTING), keepsConnected = true))
        assertEquals(WatchStatus.WAITING, WatchStatus.of(a, ready(a, LinkState.LOST), keepsConnected = true))
        assertEquals(WatchStatus.WAITING, WatchStatus.of(a, SessionState(), keepsConnected = true))
        assertEquals(WatchStatus.WAITING, WatchStatus.of(a, ready(b), keepsConnected = true))
    }

    @Test fun otherwiseNotConnected() {
        assertEquals(WatchStatus.NOT_CONNECTED, WatchStatus.of(a, SessionState(), keepsConnected = false))
        assertEquals(WatchStatus.NOT_CONNECTED, WatchStatus.of(a, ready(b), keepsConnected = false))
        assertEquals(WatchStatus.NOT_CONNECTED, WatchStatus.of(a, ready(a, LinkState.LOST), keepsConnected = false))
        assertEquals(
            WatchStatus.NOT_CONNECTED,
            WatchStatus.of(a, SessionState(phase = SessionPhase.Closed(), watch = WatchSnapshot(address = a)), keepsConnected = false),
        )
    }
}
