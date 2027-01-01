package io.github.excusemi.pulsesquared.routine.live

import org.junit.Assert.assertEquals
import org.junit.Test

/** Review 12-18 05-M1: the "already forwarded" guard keyed on the notification only, so a second watch's routine sent nothing. */
class ForwardGuardTest {
    private val a = "AA:BB:CC:DD:EE:01"
    private val b = "AA:BB:CC:DD:EE:02"

    @Test fun aRoutineForAnotherWatchStillForwards() {
        val g = ForwardGuard()
        assertEquals(listOf(a), g.take("k", listOf(a), 2, 0L, update = false))
        assertEquals(listOf(b), g.take("k", listOf(b), 2, 1_000L, update = false))
    }

    @Test fun theSameWatchBuzzesOnceUnlessStronger() {
        val g = ForwardGuard()
        assertEquals(listOf(a, b), g.take("k", listOf(a, b), 2, 0L, update = false))
        // Watch A again within the window: nothing, unless the pattern is stronger, or the window passed, or it is an update.
        assertEquals(emptyList<String>(), g.take("k", listOf(a.lowercase()), 2, 500L, update = false))
        assertEquals(listOf(a), g.take("k", listOf(a), 3, 600L, update = false))
        assertEquals(listOf(b), g.take("k", listOf(b), 2, 10_000L, update = false))
        assertEquals(listOf(a, b), g.take("k", listOf(a, b), 1, 700L, update = true))
    }

    /** Both are one alert on the watch: their strength, not a count, says which is more. */
    @Test fun aRingAfterABuzzRingsAndABuzzAfterARingSendsNothingMore() {
        val p = io.github.excusemi.pulsesquared.notifications.BuzzPattern.DEFAULTS.associate { it.id to it.strength }
        assertEquals(listOf("list", "normal", "ring"), p.entries.sortedBy { it.value }.map { it.key })
        assertEquals(3, p.values.toSet().size)
        for (later in listOf(0L, 500L)) {
            val g = ForwardGuard()
            assertEquals(listOf(a), g.take("k", listOf(a), p.getValue("normal"), 0L, update = false))
            assertEquals("buzz, then ring $later ms after", listOf(a), g.take("k", listOf(a), p.getValue("ring"), later, update = false))
            assertEquals("ring, then buzz $later ms after", emptyList<String>(), g.take("k", listOf(a), p.getValue("normal"), later, update = false))
            assertEquals(emptyList<String>(), g.take("k", listOf(a), p.getValue("list"), later, update = false))
        }
    }

    @Test fun aSecondCallUnderTheSameKeyForwardsOnceTheFirstEnded() {
        val g = ForwardGuard()
        val key = "0|com.example.dialer|7|null|10"
        val other = "0|com.example.dialer|7|null|101"
        g.take(key, listOf(a, ForwardGuard.later("w1")), 2, 0L, update = false)
        g.take(other, listOf(a), 2, 0L, update = false)
        g.forget(key)
        assertEquals(listOf(a), g.take(key, listOf(a), 2, 1_000L, update = false))
        assertEquals("another notification is still guarded", emptyList<String>(), g.take(other, listOf(a), 2, 1_000L, update = false))
    }

    @Test fun noWatchConnectedIsGuardedByTheRoutinesWatch() {
        val g = ForwardGuard()
        assertEquals(1, g.take("k", listOf(ForwardGuard.later("w1")), 2, 0L, false).size)
        assertEquals(0, g.take("k", listOf(ForwardGuard.later("w1")), 2, 1L, false).size)
        assertEquals(1, g.take("k", listOf(ForwardGuard.later("w2")), 2, 1L, false).size)
    }
}
