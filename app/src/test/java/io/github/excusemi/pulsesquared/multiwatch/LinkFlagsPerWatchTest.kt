package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.session.BackgroundConnection
import io.github.excusemi.pulsesquared.session.ConnectionCause
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.LinkKeeper
import io.github.excusemi.pulsesquared.session.currentConnectionCause
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The link flags were one for all watches: a sync watch's let-go marked A's real drop in the next 30 s as
 * intended, a sync watch's drop stopped the service that held A, and one background window made A's session a
 * background read and any window's end cleared another's. Each is now its watch's own.
 */
class LinkFlagsPerWatchTest {
    private val a = "AA:00:00:00:00:01"
    private val b = "BB:00:00:00:00:02"
    private var now = 1_000_000L

    @Before fun setUp() {
        LinkKeeper.resetForTest()
        LinkKeeper.clock = { now }
        BackgroundConnection.active = false
    }

    @After fun tearDown() {
        LinkKeeper.resetForTest()
        LinkKeeper.clock = System::currentTimeMillis
        BackgroundConnection.active = false
        KeepConnected.resetForTest()
    }

    @Test fun aLetGoOfBNeverMakesAsDropIntended() {
        LinkKeeper.intendedDisconnect(b)
        now += 5_000
        assertTrue(LinkKeeper.intendedRecently(b))
        assertFalse("A's real drop still counts", LinkKeeper.intendedRecently(a))
        // One watch at a time: the let-go of the connected watch, as before.
        LinkKeeper.intendedDisconnect()
        assertTrue(LinkKeeper.intendedRecently(a))
    }

    @Test fun anotherKeptWatchStillUpKeepsItsHolder() {
        KeepConnected.resetForTest(a)
        LinkKeeper.markUpForTest(a)
        LinkKeeper.markUpForTest(b)
        assertEquals("B's drop leaves A's holder", a, LinkKeeper.otherHeld(b))
        assertNull("no other kept watch up: as before", LinkKeeper.otherHeld(a))
    }

    @Test fun aBackgroundWindowIsItsOwnWatchs() = runBlocking {
        val bEnd = CompletableDeferred<Unit>()
        val inB = async { BackgroundConnection.during(true, b) { bEnd.await() } }
        yield()
        assertTrue(BackgroundConnection.activeFor(b))
        assertFalse("A's connection is not a background read", BackgroundConnection.activeFor(a))
        assertEquals(ConnectionCause.USER, currentConnectionCause(watch = a) { false })
        assertEquals(ConnectionCause.BACKGROUND_READ, currentConnectionCause(watch = b) { false })
        // A's own window ends: B's stays.
        BackgroundConnection.during(true, a) { assertTrue(BackgroundConnection.activeFor(a)) }
        assertTrue(BackgroundConnection.activeFor(b))
        bEnd.complete(Unit)
        inB.await()
        assertFalse(BackgroundConnection.active)
    }
}
