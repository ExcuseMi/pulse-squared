package io.github.excusemi.pulsesquared.session

import org.junit.Assert.assertEquals
import org.junit.Test

/** Each watch's link outages: the first watch keeps the list of before, another watch its own; no watch known: the one list. */
class LinkOutagesPerWatchTest {
    private val first = listOf(Outage(downMs = 1_000L, upMs = 2_000L))
    private val other = listOf(Outage(downMs = 5_000L, upMs = null))

    @Test fun eachWatchHasItsOwnOutages() {
        val by = mapOf("watch-b" to other)
        assertEquals(first, LinkOutages.listFor("watch-a", "watch-a", first, by))
        assertEquals(other, LinkOutages.listFor("watch-b", "watch-a", first, by))
        assertEquals(emptyList<Outage>(), LinkOutages.listFor("watch-c", "watch-a", first, by))
        assertEquals("no first watch known yet: the one list", first, LinkOutages.listFor("watch-b", null, first, by))
    }
}
