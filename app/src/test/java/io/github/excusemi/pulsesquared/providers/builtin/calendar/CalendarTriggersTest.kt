package io.github.excusemi.pulsesquared.providers.builtin.calendar

import io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The calendar's triggers: "An event of <calendar> starts / ends" with the title and location, timed events
 * only, fired at their time while a binding uses them, a late one within the grace fired and an older one missed.
 */
class CalendarTriggersTest {
    private val min = 60_000L
    private val t0 = 1_764_684_000_000L
    private fun ev(id: String, cal: String, start: Long, end: Long, allDay: Boolean = false, todo: Boolean = false, location: String = "") =
        CalEvent(id, cal, cal, "Title $id", start, end, allDay, location, emptyList(), todo = todo)

    private val standUp = ev("s", "work", t0 + 10 * min, t0 + 25 * min, location = "Room 4")
    private val lunch = ev("l", "home", t0 + 60 * min, t0 + 90 * min)
    private val holiday = ev("h", "home", t0, t0 + 24 * 60 * min, allDay = true)
    private val todo = ev("t", "work", t0 + 30 * min, t0 + 30 * min, todo = true)
    private val events = listOf(standUp, lunch, holiday, todo)

    @Test fun twoTriggersPerCalendarWithTitleAndLocation() {
        val specs = CalendarTriggers.specs(listOf(CalendarInfo("work", "Work", io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource.PHONE))) { n, e -> "$n $e" }
        assertEquals(listOf("starts:work" to "Work START", "ends:work" to "Work END"), specs.map { it.id to it.name })
        assertEquals(listOf("title", "location"), specs[0].fields)
        assertEquals("app:calendar/starts:work", CalendarTriggers.key("work", CalendarTriggers.Edge.START))
        assertEquals(mapOf("title" to "Title s", "location" to "Room 4"), CalendarTriggers.values(standUp))
        assertEquals(mapOf("title" to "Title l"), CalendarTriggers.values(lunch))
    }

    @Test fun startsAndEndsOfTimedEventsInOrder() {
        val due = CalendarTriggers.due(events, t0, t0 + 120 * min)
        assertEquals(
            listOf("app:calendar/starts:work" to t0 + 10 * min, "app:calendar/ends:work" to t0 + 25 * min, "app:calendar/starts:home" to t0 + 60 * min, "app:calendar/ends:home" to t0 + 90 * min),
            due.map { it.key to it.at },
        )
        // From is left out, to is in.
        assertEquals(listOf("app:calendar/ends:work"), CalendarTriggers.due(events, t0 + 10 * min, t0 + 25 * min).map { it.key })
        assertEquals(t0 + 10 * min, CalendarTriggers.next(events, t0))
        assertEquals(t0 + 60 * min, CalendarTriggers.next(events, t0 + 25 * min))
        assertNull(CalendarTriggers.next(events, t0 + 90 * min))
    }

    @Test fun onlyUsedTriggersFireAndALateOneIsMissed() {
        val uses = setOf("app:calendar/starts:work", "app:calendar/ends:work", "app:calendar/starts:home")::contains
        // Looked at last at t0, now just after the stand-up started: it fires.
        val (fire, missed) = CalendarTriggers.plan(events, t0, t0 + 11 * min, uses)
        assertEquals(listOf("app:calendar/starts:work"), fire.map { it.key })
        assertEquals(emptyList<Any>(), missed)
        // The app was away for an hour and a half: the starts and ends long gone are missed, the one 5 min ago fires.
        val (fire2, missed2) = CalendarTriggers.plan(events, t0, t0 + 65 * min, uses)
        assertEquals(listOf("app:calendar/starts:home"), fire2.map { it.key })
        assertEquals(listOf("app:calendar/starts:work", "app:calendar/ends:work"), missed2.map { it.key })
        // Not used (no binding): nothing at all.
        assertEquals(emptyList<Any>() to emptyList<Any>(), CalendarTriggers.plan(events, t0, t0 + 95 * min) { false })
        // The first look starts the grace before now: the start 20 min ago is not looked at, the end 5 min ago fires.
        assertEquals(listOf("app:calendar/ends:work"), CalendarTriggers.plan(events, null, t0 + 30 * min, uses).first.map { it.key })
    }
}
