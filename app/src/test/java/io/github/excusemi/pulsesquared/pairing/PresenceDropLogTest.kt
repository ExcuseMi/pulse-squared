package io.github.excusemi.pulsesquared.pairing

import org.junit.Assert.assertEquals
import org.junit.Test

class PresenceDropLogTest {
    private val lines = mutableListOf<String>()
    private val timers = mutableListOf<Pair<() -> Unit, BooleanArray>>()
    private val linked = mutableSetOf<String>()
    private var clock = java.time.LocalDateTime.of(2026, 12, 9, 21, 2, 24).atZone(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
    private val log = PresenceDropLog(lines::add, { _, block ->
        val cancelled = booleanArrayOf(false)
        timers += block to cancelled
        ({ cancelled[0] = true })
    }, linked = { it in linked }, now = { clock }, zone = { java.time.ZoneOffset.UTC })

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
        assertEquals("Watch away: not back 60 s after companion presence lost it (watch ..AA)", lines.last())
        assertEquals(2, lines.size)
    }

    @Test fun eachWatchOnItsOwn() {
        log.disappeared("AA", "a")
        log.disappeared("BB", "b")
        log.appeared("AA")
        fire()
        assertEquals("Watch away: not back 60 s after companion presence lost it (watch ..BB)", lines.last())
        assertEquals(3, lines.size)
    }

    // Presence can say "lost" just after "present" while the link comes back: the link-up ends the wait.
    @Test fun theLinkComingBackCancelsAway() {
        log.appeared("AA")
        log.disappeared("AA", "d")
        log.linkUp("aa")
        fire()
        assertEquals(1, lines.size)
    }

    @Test fun neverAwayWhileLinked() {
        log.disappeared("AA", "d")
        linked += "AA"
        fire()
        assertEquals(1, lines.size)
    }

    // The timer does not run while the phone sleeps: a late one says when the watch was lost and when it is said.
    @Test fun aLateTimerSaysTheRealTimes() {
        log.disappeared("AA", "d")
        clock += 80_000
        fire()
        assertEquals("Watch away: not back 60 s after companion presence lost it at 21:02:24 (said 80 s after it: the phone slept) (watch ..AA)", lines.last())
    }

    // The watch back before a sleeping timer ended, but past a minute: it was away, said at its return.
    @Test fun backAfterAMinuteBeforeTheTimerIsSaidAtTheReturn() {
        log.disappeared("AA", "d")
        clock += 79_000
        log.linkUp("AA")
        fire()
        assertEquals(listOf("Watch link dropped: companion presence lost the watch (d)",
            "Watch away: not back 60 s after companion presence lost it at 21:02:24, back after 79 s (watch ..AA)"), lines)
    }
}
