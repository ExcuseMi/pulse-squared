package io.github.excusemi.pulsesquared.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the home screen widget calls a watch connected. */
class WidgetLinkTest {
    private var now = 1_000L
    private val link = WidgetLink { now }
    private val a = "AA:BB:CC:00:00:01"
    private val b = "AA:BB:CC:00:00:02"

    @Test fun connectedAtOnceAndNotConnectedAfterAMinuteWithout() {
        assertFalse("nothing is known at the app's start", link.connected(a))
        assertFalse(link.follow(emptySet(), held = true))
        assertTrue(link.follow(setOf(a), held = true))
        assertTrue(link.connected(a))
        assertNull(link.wait())
        assertFalse("not yet", link.follow(emptySet(), held = true))
        assertEquals(WidgetLink.GRACE_MS, link.wait())
        now += WidgetLink.GRACE_MS - 1
        assertTrue(link.connected(a))
        assertEquals(1L, link.wait())
        now += 1
        assertFalse(link.connected(a))
        assertNull(link.wait())
    }

    @Test fun aShortDropNeverShows() {
        link.follow(setOf(a), held = true)
        repeat(5) {
            link.follow(emptySet(), held = true)
            now += 20_000
            assertTrue(link.connected(a))
            link.follow(setOf(a), held = true)
            assertNull(link.wait())
        }
        now += 10 * WidgetLink.GRACE_MS
        assertTrue(link.connected(a))
    }

    @Test fun eachWatchHasItsOwn() {
        link.follow(setOf(a, b), held = true)
        link.follow(setOf(b), held = true)
        now += 30_000
        link.follow(emptySet(), held = true)
        now += 30_000
        assertFalse(link.connected(a))
        assertTrue(link.connected(b))
        assertEquals(30_000L, link.wait())
    }

    /** Android may end the app any moment then: the picture would stay "connected". */
    @Test fun withNothingThatKeepsTheAppRunningItIsSaidAtOnce() {
        link.follow(setOf(a), held = false)
        assertTrue(link.connected(a))
        assertTrue(link.follow(emptySet(), held = false))
        assertFalse(link.connected(a))
    }
}
