package io.github.excusemi.pulsesquared.session

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * A LifeLog read the watch answers busy (reason 4) stays busy for the rest of that link: every read after it on the
 * same link was busy too, for minutes, and the first read of the next link worked. Any caller's read marks the next
 * link, and the busy link is ended by the app at once, at most once per watch in 10 min.
 */
class BusyRelinkTest {
    private var now = 1_000_000L
    private val marked = mutableListOf<String>()
    private val ended = mutableListOf<String>()

    @Before
    fun setUp() {
        BusyRelink.reset()
        BusyRelink.clock = { now }
        BusyRelink.markNextLink = { marked += it }
        BusyRelink.endLink = { ended += it }
    }

    @After
    fun tearDown() {
        BusyRelink.reset()
        BusyRelink.clock = System::currentTimeMillis
        BusyRelink.markNextLink = {}
        BusyRelink.endLink = {}
    }

    @Test
    fun aBusyReadOfAnyCallerMarksTheNextLinkAndEndsTheLink() {
        assertTrue(BusyRelink.onLeft("AA:BB", "w1", "GBX-H5600", busy = true))
        assertEquals(listOf("w1"), marked)
        assertEquals(listOf("AA:BB"), ended)
    }

    @Test
    fun aReadLeftBecauseTheLinkDroppedOnlyMarksTheNextLink() {
        assertFalse(BusyRelink.onLeft("AA:BB", "w1", "GBX-H5600", busy = false))
        assertEquals(listOf("w1"), marked)
        assertTrue(ended.isEmpty())
    }

    @Test
    fun aWatchStillBusyOnTheNewLinkIsNotCycledAgainWithinTenMinutes() {
        BusyRelink.onLeft("AA:BB", "w1", "GBX-H5600", busy = true)
        now += 60_000L
        assertFalse(BusyRelink.onLeft("AA:BB", "w1", "GBX-H5600", busy = true))
        assertEquals(1, ended.size)
        assertEquals("Each busy read still marks the next link", 2, marked.size)
        now += BusyRelink.MIN_GAP_MS
        assertTrue(BusyRelink.onLeft("AA:BB", "w1", "GBX-H5600", busy = true))
        assertEquals(2, ended.size)
    }

    @Test
    fun anotherWatchHasItsOwnRelink() {
        BusyRelink.onLeft("AA:BB", "w1", "one", busy = true)
        assertTrue(BusyRelink.onLeft("CC:DD", "w2", "two", busy = true))
        assertEquals(listOf("AA:BB", "CC:DD"), ended)
    }

    @Test
    fun theLinkRightAfterTheAppEndedTheBusyOneIsItsOwnRelink() {
        assertFalse(BusyRelink.ownRelink("w1"))
        BusyRelink.onLeft("AA:BB", "w1", "GBX-H5600", busy = true)
        now += 5_000L
        assertTrue(BusyRelink.ownRelink("w1"))
        assertFalse("another watch", BusyRelink.ownRelink("w2"))
        now += BusyRelink.OWN_RELINK_MS
        assertFalse("a later link is the watch's own again", BusyRelink.ownRelink("w1"))
    }
}
