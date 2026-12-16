package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.events.ActorType
import io.github.excusemi.pulsesquared.events.ContextState
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.StateEntry
import io.github.excusemi.pulsesquared.plugin.api.ContextScope
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.Place
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** A week at home: Home's entry left the kept events, the kept context still says where the phone is. */
class ConditionsFactsContextTest {
    private val home = Place(PhonePlaces.HOME_ID, "Home", 52.0, 4.0, 150)
    private val work = Place("area:w", "Work", 52.1, 4.1, 200)
    private val allOn = SourcesOn(sleep = true, driving = true, places = true, dnd = true)

    private fun entry(name: String, value: Boolean, kind: EventKind) =
        StateEntry(ContextScope.PHONE, null, name, EventField(value), kind, "e1", 1, 0, ActorType.PHONE, "phone", name)

    @Test fun placesAndDrivingFallBackToTheKeptContext() {
        val context = ContextState(1, listOf(entry("home", true, EventKind.HOME_ENTERED), entry("area.Work", false, EventKind.AREA_LEFT),
            entry("driving", false, EventKind.DRIVING_STOPPED)).associateBy { it.key })
        val s = ConditionsFacts.snapshot(LocalDateTime.of(2026, 12, 10, 10, 0), null, allOn, emptyList(), listOf(home, work), context = context)
        assertEquals(setOf(PhonePlaces.HOME_ID), s.areas)
        assertEquals(false, s.driving)
    }
}
