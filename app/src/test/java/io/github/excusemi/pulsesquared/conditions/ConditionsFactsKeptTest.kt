package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.ContextState
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.StateNames
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.PhoneSignals
import io.github.excusemi.pulsesquared.phoneevents.Place
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RT2: at home, away, driving and Do Not Disturb stay known once their last event left the kept history (7 days, or
 * pushed out by 1000 newer events): the kept context has every state's latest.
 */
class ConditionsFactsKeptTest {
    private val now = LocalDateTime.of(2026, 12, 9, 10, 0)
    private val home = Place(PhonePlaces.HOME_ID, "Home", 52.0, 4.0, 150)
    private val pool = Place("area:p", "Pool", 52.0, 4.0, 50)
    private val allOn = SourcesOn(sleep = true, driving = true, places = true, dnd = true)

    private var n = 0
    private fun e(kind: EventKind, fields: Map<String, EventField> = emptyMap()) =
        Event("e${n++}", kind, Actor.phone(), n.toLong(), "UTC", watch = null, fields = fields)

    private fun context(vararg events: Event) = ContextState(1, events.flatMap { StateNames.entriesOf(it, 1) }.associateBy { it.key })

    @Test fun statesOnlyInTheContextStayKnown() {
        val kept = context(
            e(EventKind.HOME_ENTERED), e(EventKind.DRIVING_STOPPED), e(EventKind.DND_CHANGED, PhoneSignals.dnd(2)!!),
            e(EventKind.AREA_LEFT, mapOf(PhoneEventKinds.AREA to EventField("Pool"), PhoneEventKinds.INSIDE to EventField(false))),
        )
        // The history was cut: none of those events is kept any more.
        val s = ConditionsFacts.snapshot(now, null, allOn, emptyList(), listOf(home, pool), context = kept)
        assertEquals(setOf(PhonePlaces.HOME_ID), s.areas)
        assertEquals(false, s.away)
        assertEquals(false, s.driving)
        assertEquals(true, s.dnd)
        // A While case "at home, not when driving" holds.
        val rule = Rule(listOf(Condition.InArea(PhonePlaces.HOME_ID), Condition.Driving(Mode.NOT_WHEN)))
        assertTrue(When.evaluate(rule, s).value)
    }

    @Test fun aNewerPlaceEventDoesNotMakeHomeAway() {
        // Home's event left the history, the pool's (inside the home circle) is still kept: at home, not away.
        val homeEvent = e(EventKind.HOME_ENTERED)
        val poolLeft = e(EventKind.AREA_LEFT, mapOf(PhoneEventKinds.AREA to EventField("Pool"), PhoneEventKinds.INSIDE to EventField(false)))
        val s = ConditionsFacts.snapshot(now, null, allOn, listOf(poolLeft), listOf(home, pool), context = context(homeEvent, poolLeft))
        assertEquals(setOf(PhonePlaces.HOME_ID), s.areas)
        assertFalse(s.away!!)
    }

    @Test fun theHistoryWinsWhereItKnows() {
        // A kept event that is newer than the context's view (same state): the event's value counts.
        val s = ConditionsFacts.snapshot(now, null, allOn, listOf(e(EventKind.HOME_LEFT)), listOf(home), context = context(e(EventKind.HOME_ENTERED)))
        assertEquals(emptySet<String>(), s.areas)
    }
}
