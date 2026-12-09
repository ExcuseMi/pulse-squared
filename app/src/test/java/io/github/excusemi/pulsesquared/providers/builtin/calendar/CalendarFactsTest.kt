package io.github.excusemi.pulsesquared.providers.builtin.calendar

import io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

/** "In an event of <calendar>": busy (timed) events only, all-day and to-dos excluded, valid until the next edge. */
class CalendarFactsTest {
    private val h = 3_600_000L
    private val t0 = 1_776_117_600_000L

    private fun ev(id: String, cal: String, from: Long, to: Long, allDay: Boolean = false, todo: Boolean = false) =
        CalEvent(id, cal, cal, "x", from, to, allDay, "", emptyList(), todo = todo)

    @Test fun inAnEventUntilItsEnd() {
        val events = listOf(ev("a", "work", t0 + 9 * h, t0 + 10 * h))
        assertEquals(true to t0 + 10 * h, CalendarFacts.of(events, "work", t0 + 9 * h + 1))
        // Not of another calendar.
        assertEquals(false, CalendarFacts.of(events, "home", t0 + 9 * h + 1).first)
    }

    @Test fun backToBackEventsAreOneStretch() {
        val events = listOf(ev("a", "work", t0 + 9 * h, t0 + 10 * h), ev("b", "work", t0 + 10 * h, t0 + 11 * h), ev("c", "work", t0 + 12 * h, t0 + 13 * h))
        assertEquals(true to t0 + 11 * h, CalendarFacts.of(events, "work", t0 + 9 * h + 30 * 60_000L))
    }

    @Test fun notInAnEventUntilTheNextStartsAtMostTheHorizon() {
        val events = listOf(ev("a", "work", t0 + 9 * h, t0 + 10 * h))
        assertEquals(false to t0 + 9 * h, CalendarFacts.of(events, "work", t0 + 8 * h))
        assertEquals(false to t0 + 10 * h + CalendarFacts.HORIZON_MS, CalendarFacts.of(events, "work", t0 + 10 * h))
    }

    @Test fun allDayEventsAndToDosAreNotBusy() {
        val events = listOf(ev("d", "work", t0, t0 + 24 * h, allDay = true), ev("t", "work", t0 + 9 * h, t0 + 9 * h, todo = true),
            ev("t2", "work", t0 + 8 * h, t0 + 10 * h, todo = true))
        assertEquals(false, CalendarFacts.of(events, "work", t0 + 9 * h).first)
    }

    @Test fun everyCalendarKeyedAndDeclared() {
        val cals = listOf(CalendarInfo("work", "Work", CalendarSource.PHONE), CalendarInfo("link:fam", "Family", CalendarSource.LINK))
        val facts = CalendarFacts.all(cals, listOf(ev("a", "work", t0, t0 + h)), t0 + 1)
        assertEquals(mapOf("app:calendar/in_event:work" to (true to t0 + h), "app:calendar/in_event:link:fam" to (false to t0 + 1 + CalendarFacts.HORIZON_MS)), facts)
        val reg = ProviderRegistry()
        reg.register { listOf(CalendarProvider.provider(cals)) }
        assertEquals(listOf("In an event of Work", "In an event of Family"), reg.conditions().map { it.spec.name })
        assertEquals(listOf("app:calendar/in_event:work", "app:calendar/in_event:link:fam"), reg.conditions().map { it.key })
    }
}
