package io.github.excusemi.pulsesquared.providers.core

import io.github.excusemi.pulsesquared.conditions.WhenFacts
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The FactStore tells a change once (new value, stale, gone); the When facts debounce a burst of them. */
@OptIn(ExperimentalCoroutinesApi::class)
class FactStoreTest {
    private var now = 1_000L
    private val told = mutableListOf<FactChange>()
    private val store = FactStore { now }.also { s -> s.onChange = { told += it } }

    @Test fun aChangeIsToldOnceAndTheSameValueIsNot() {
        store.put("p/a", true, 10_000L)
        store.put("p/a", true, 20_000L)
        assertEquals(listOf("p/a" to true), told.map { it.key to it.value })
        store.put("p/a", false, 20_000L)
        assertEquals(false, told.last().value)
        assertEquals(true, told.last().before)
    }

    @Test fun aFirstUnknownIsNoChangeAKnownGoingUnknownIs() {
        store.put("p/a", null, null)
        assertTrue(told.isEmpty())
        store.put("p/a", true, null)
        store.put("p/a", null, null)
        assertEquals(listOf(true, null), told.map { it.value })
    }

    @Test fun aBatchIsToldTogether() {
        val batches = mutableListOf<Int>()
        store.onChange = { batches += it.size }
        store.putAll(mapOf("p/a" to (true to 5_000L), "p/b" to (false to 5_000L), "p/c" to (null to null)))
        assertEquals(listOf(2), batches)
    }

    @Test fun staleIsUnknownAndToldAtExpiry() {
        store.put("p/a", true, 5_000L)
        store.put("p/b", false, 9_000L)
        assertEquals(5_000L, store.nextExpiry())
        now = 5_000L
        assertNull(store.values()["p/a"])
        assertTrue(store.fact("p/a")!!.stale(now))
        assertEquals(listOf(FactChange("p/a", null, true, store.fact("p/a"), "stale")), store.expire())
        assertEquals(emptyList<FactChange>(), store.expire())
        assertEquals(9_000L, store.nextExpiry())
        // A new value after the stale one is a change again.
        store.put("p/a", true, 12_000L)
        assertEquals(true, told.last().value)
    }

    @Test fun removedFactsGoUnknown() {
        store.putAll(mapOf("app:calendar/in_event:a" to (true to null), "app:calendar/in_event:b" to (false to null)))
        told.clear()
        store.removeAll("app:calendar/in_event:", keep = setOf("app:calendar/in_event:a"))
        assertEquals(listOf("app:calendar/in_event:b" to null), told.map { it.key to it.value })
        assertNull(store.fact("app:calendar/in_event:b"))
    }

    private fun event(kind: EventKind, at: Long) = Event("e$at", kind, Actor.app(), at, "UTC")

    @Test fun providerFactsAreDebouncedPhoneFactsAreNot() = runTest {
        val live = MutableSharedFlow<Event>(extraBufferCapacity = 64)
        val got = mutableListOf<Event>()
        val job = launch { WhenFacts.changesOf(live, 2_000L).collect { got += it } }
        runCurrent()
        repeat(10) { live.emit(event(EventKind.CONDITION_CHANGED, it.toLong())); advanceTimeBy(100) }
        live.emit(event(EventKind.SLEEP_STARTED, 99))
        runCurrent()
        // The phone fact at once, the burst not yet.
        assertEquals(listOf(EventKind.SLEEP_STARTED), got.map { it.kind })
        advanceTimeBy(2_100)
        // Ten provider facts: one recheck, with the last of them.
        assertEquals(listOf(EventKind.SLEEP_STARTED, EventKind.CONDITION_CHANGED), got.map { it.kind })
        assertEquals("e9", got.last().id)
        job.cancel()
    }

    @Test fun theLogLineSaysValueBeforeAndValidity() {
        val ch = FactChange("js:weather/windy", true, null, Fact("js:weather/windy", true, 0L, 3_600_000L), "new value")
        assertEquals("Fact js:weather/windy: yes, was unknown (new value, valid until 01:00)", LiveFacts.line(ch, java.time.ZoneOffset.UTC))
        assertEquals("Fact p/a: unknown, was yes (stale)", LiveFacts.line(FactChange("p/a", null, true, null, "stale")))
    }

    /** "Fact app:calendar/in_event:link:lbkuwugd9" said nothing: the calendar's name instead, its id only without one. */
    @Test fun aCalendarsFactIsLoggedByTheCalendarsName() {
        val cal = io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarFacts
        val src = io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource.LINK
        cal.rememberNames(listOf(
            io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo("link:lbkuwugd9", "Bins", src),
            io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo("link:nameless1", "", src),
        ))
        val line = { k: String -> LiveFacts.line(FactChange(k, true, null, null, "new value")) }
        assertEquals("Fact app:calendar/in_event:Bins: yes, was unknown (new value)", line(cal.key("link:lbkuwugd9")))
        assertEquals("Fact app:calendar/in_event:link:nameless1: yes, was unknown (new value)", line(cal.key("link:nameless1")))
        assertEquals("Fact app:calendar/in_event:link:unknown2: yes, was unknown (new value)", line(cal.key("link:unknown2")))
    }

    @Test fun factsWorkedOutAgainAreKeptOnlyWhenTheySayMore() {
        val a = Fact("p/a", true, 1_000L, 9_000L)
        val b = Fact("p/b", null, 1_000L, null)
        val last = listOf(a, b)
        assertEquals("only their time moved", false, LiveFacts.toKeep(last, listOf(b.copy(at = 2_000L), a.copy(at = 2_000L))))
        assertTrue("a value", LiveFacts.toKeep(last, listOf(a.copy(value = false), b)))
        assertTrue("an end", LiveFacts.toKeep(last, listOf(a.copy(validUntil = 9_500L), b)))
        assertTrue("one gone", LiveFacts.toKeep(last, listOf(a)))
        assertTrue("one in the place of another", LiveFacts.toKeep(last, listOf(a, b.copy(key = "p/c"))))
        assertTrue("an hour old", LiveFacts.toKeep(last, listOf(a.copy(at = 1_000L + LiveFacts.KEPT_AT_MS), b)))
    }
}
