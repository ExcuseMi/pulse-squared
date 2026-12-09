package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.PhoneSignals
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The live source's mapping: each fact from its phone source, unknown while the source is off or silent. */
class ConditionsFactsTest {
    /** 2026-11-30 is a Monday. */
    private val monday = LocalDateTime.of(2026, 11, 30, 10, 0)
    private val home = Place(PhonePlaces.HOME_ID, "Home", 52.0, 4.0, 150)
    private val work = Place("area:w", "Work", 52.1, 4.1, 200)
    private val allOn = SourcesOn(sleep = true, driving = true, places = true, dnd = true)

    private var n = 0
    /** Newest first, as the app keeps them: give them oldest first here. */
    private fun events(vararg e: Pair<EventKind, Map<String, EventField>>): List<Event> =
        e.map { (k, f) -> Event("e${n++}", k, Actor.phone(), n.toLong(), "UTC", watch = "", fields = f) }.reversed()

    private fun area(name: String, inside: Boolean) = mapOf(PhoneEventKinds.AREA to EventField(name), PhoneEventKinds.INSIDE to EventField(inside))

    @Test fun sourcesOffGiveUnknownFacts() {
        val es = events(EventKind.SLEEP_STARTED to emptyMap(), EventKind.DRIVING_STARTED to emptyMap(), EventKind.DND_CHANGED to PhoneSignals.dnd(2)!!,
            EventKind.HOME_ENTERED to emptyMap())
        val s = ConditionsFacts.snapshot(monday, null, SourcesOn(), es, listOf(home))
        assertNull(s.asleep); assertNull(s.driving); assertNull(s.dnd); assertNull(s.areas); assertNull(s.away); assertNull(s.freeDay)
    }

    @Test fun sourcesOnGiveTheLatestState() {
        val es = events(
            EventKind.SLEEP_STARTED to emptyMap(), EventKind.SLEEP_STOPPED to emptyMap(),
            EventKind.DRIVING_STARTED to emptyMap(),
            EventKind.DND_CHANGED to PhoneSignals.dnd(2)!!,
        )
        val s = ConditionsFacts.snapshot(monday, FreeDays(), allOn, es, emptyList(), dark = true, worn = false)
        assertEquals(false, s.asleep)
        assertEquals(true, s.driving)
        assertEquals(true, s.dnd)
        assertEquals(true, s.dark)
        assertEquals(false, s.worn)
        assertEquals(FreeKind.WORK, s.freeDay)
    }

    @Test fun dndAllIsOffAndSilentSourcesAreUnknown() {
        val s = ConditionsFacts.snapshot(monday, FreeDays(), allOn, events(EventKind.DND_CHANGED to PhoneSignals.dnd(1)!!), emptyList())
        assertEquals(false, s.dnd)
        // On but nothing said yet: unknown, not false.
        assertNull(s.asleep)
        assertNull(s.driving)
    }

    @Test fun holidayAndWeekendAreFreeDays() {
        val holiday = FreeDays(holiday = Holiday(LocalDate.of(2026, 11, 30)))
        assertEquals(FreeKind.HOLIDAY, ConditionsFacts.snapshot(monday, holiday, allOn, emptyList(), emptyList()).freeDay)
        val saturday = LocalDateTime.of(2026, 11, 28, 12, 0)
        assertEquals(FreeKind.WEEKEND, ConditionsFacts.snapshot(saturday, FreeDays(), allOn, emptyList(), emptyList()).freeDay)
    }

    @Test fun areasByIdWithUnknownLocationApartFromAway() {
        // No place has said anything: the location is unknown, never away.
        assertNull(ConditionsFacts.areas(emptyList(), listOf(home, work)))
        // No places at all: unknown too.
        assertNull(ConditionsFacts.areas(events(EventKind.HOME_ENTERED to emptyMap()), emptyList()))
        // Home left, work never said: away.
        val away = ConditionsFacts.snapshot(monday, null, allOn, events(EventKind.HOME_ENTERED to emptyMap(), EventKind.HOME_LEFT to emptyMap()), listOf(home, work))
        assertEquals(emptySet<String>(), away.areas)
        assertEquals(true, away.away)
        // In work by its name, home by its own events.
        val es = events(EventKind.HOME_LEFT to emptyMap(), EventKind.AREA_ENTERED to area("Work", true), EventKind.AREA_ENTERED to area("Gym", true))
        assertEquals(setOf("area:w"), ConditionsFacts.areas(es, listOf(home, work)))
        val left = events(EventKind.AREA_ENTERED to area("Work", true), EventKind.AREA_LEFT to area("Work", false))
        assertEquals(emptySet<String>(), ConditionsFacts.areas(left, listOf(work)))
    }

    @Test fun pluginsSeeAreaNamesOnlyWithTheLocation() {
        val s = ConditionsSnapshot(monday, FreeKind.WORK, asleep = false, areas = setOf("area:w", PhonePlaces.HOME_ID))
        val with = ConditionsFacts.forPlugins(s, listOf(home, work), location = true)
        assertEquals(listOf("Home", "Work"), with["areas"])
        assertEquals(false, with["away"])
        assertEquals("10:00", with["time"])
        assertEquals("monday", with["day"])
        assertEquals(false, with["freeDay"])
        val without = ConditionsFacts.forPlugins(s, listOf(home, work), location = false)
        assertFalse("areas" in without)
        assertFalse("away" in without)
        assertTrue("asleep" in without)
    }
}
