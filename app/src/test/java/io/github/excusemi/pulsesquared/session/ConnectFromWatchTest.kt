package io.github.excusemi.pulsesquared.session

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** When the "connect once from the watch" hint shows after a pairing, and when it goes. */
class ConnectFromWatchTest {
    private val a = "AA:BB:CC:DD:EE:01"
    private val wait = ConnectFromWatch.WAIT_MS

    @Before fun reset() = ConnectFromWatch.resetForTest()
    @After fun clear() = ConnectFromWatch.resetForTest()

    @Test fun theFirstLinkAfterAPairingEndsAndTheWatchStaysAway_theHintShowsAfterAMinute() {
        ConnectFromWatch.paired(null, a)
        assertTrue(ConnectFromWatch.dropped(a, 1_000, intended = false))
        assertNull(ConnectFromWatch.due(1_000 + wait - 1))
        assertEquals(a, ConnectFromWatch.due(1_000 + wait))
        assertEquals(a, ConnectFromWatch.shown.value)
        // Shown once: no second start.
        assertNull(ConnectFromWatch.due(1_000 + 2 * wait))
    }

    @Test fun theWatchLinksAgain_theHintGoes() {
        ConnectFromWatch.paired(null, a)
        ConnectFromWatch.dropped(a, 0, intended = false)
        ConnectFromWatch.due(wait)
        assertTrue(ConnectFromWatch.linkUp(null, a))
        assertNull(ConnectFromWatch.shown.value)
    }

    @Test fun backWithinTheMinute_noHint() {
        ConnectFromWatch.paired(null, a)
        ConnectFromWatch.dropped(a, 0, intended = false)
        ConnectFromWatch.linkUp(null, a)
        assertNull(ConnectFromWatch.due(wait * 2))
    }

    @Test fun aLinkThePersonStartedKeepsTheWait_oneByItselfEndsIt() {
        ConnectFromWatch.paired(null, a)
        // Connected from the watch: a link the person started, which the watch ends once more.
        ConnectFromWatch.linkUp(null, a, automatic = false)
        assertTrue(ConnectFromWatch.isWaiting(a))
        assertTrue(ConnectFromWatch.dropped(a, 0, intended = false))
        // Back by itself within seconds: it no longer waits, later drops show nothing.
        ConnectFromWatch.linkUp(null, a, automatic = true)
        assertFalse(ConnectFromWatch.isWaiting(a))
        assertFalse(ConnectFromWatch.dropped(a, 10_000, intended = false))
        assertNull(ConnectFromWatch.due(10_000 + wait * 5))
    }

    @Test fun aWatchNotNewlyPaired_neverShowsIt() {
        assertFalse(ConnectFromWatch.dropped(a, 0, intended = false))
        assertNull(ConnectFromWatch.due(wait * 5))
    }

    @Test fun aDropOnPurpose_noHint() {
        ConnectFromWatch.paired(null, a)
        assertFalse(ConnectFromWatch.dropped(a, 0, intended = true))
        assertNull(ConnectFromWatch.due(wait * 5))
    }

    @Test fun aRemovedWatch_theHintGoesAndItWaitsNoLonger() {
        ConnectFromWatch.paired(null, a)
        ConnectFromWatch.dropped(a, 0, intended = false)
        ConnectFromWatch.due(wait)
        ConnectFromWatch.linkUp(null, a, automatic = true)
        assertNull(ConnectFromWatch.shown.value)
        assertFalse(ConnectFromWatch.isWaiting(a))
    }
}
