package io.github.excusemi.pulsesquared.pairing

import org.junit.Assert.assertEquals
import org.junit.Test

class PresenceDropLogTest {
    private val lines = mutableListOf<String>()
    private val timers = mutableListOf<Pair<() -> Unit, BooleanArray>>()
    private val log = PresenceDropLog(lines::add) { _, block ->
        val cancelled = booleanArrayOf(false)
        timers += block to cancelled
        ({ cancelled[0] = true })
    }

    private fun fire() = timers.filter { !it.second[0] }.forEach { it.first() }

    @Test fun aShortDropSaysTheLinkDroppedNotAway() {
        log.disappeared("AA", "Device disappeared (API 36+): aa")
        log.appeared("AA")
        fire()
        assertEquals(listOf("Watch link dropped: companion presence lost the watch (Device disappeared (API 36+): aa)"), lines)
    }

    @Test fun aWatchStillGoneAfterAMinuteIsAway() {
        log.disappeared("AA", "d")
        fire()
        assertEquals("Watch away: not back 60 s after companion presence lost it (AA)", lines.last())
        assertEquals(2, lines.size)
    }

    @Test fun eachWatchOnItsOwn() {
        log.disappeared("AA", "a")
        log.disappeared("BB", "b")
        log.appeared("AA")
        fire()
        assertEquals("Watch away: not back 60 s after companion presence lost it (BB)", lines.last())
        assertEquals(3, lines.size)
    }
}
