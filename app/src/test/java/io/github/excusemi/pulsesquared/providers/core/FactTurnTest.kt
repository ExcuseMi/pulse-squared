package io.github.excusemi.pulsesquared.providers.core

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.excusemi.pulsesquared.providers.plugin.PluginFacts

/**
 * RT3: a fact trigger fires once per real turn of the fact, not again after an app start or after a stale gap; a fact
 * known before the start is known again at once (a While or face case on it holds from the start).
 */
class FactTurnTest {
    private var now = 1_000_000L
    private val key = "app:weather/rain_within_15"

    /** The CONDITION_CHANGED the app emits for [ch] (LiveFacts). */
    private fun event(ch: FactChange) = Event("e", EventKind.CONDITION_CHANGED, Actor.app(), now, "UTC", watch = null, fields = mapOf(
        "key" to EventField(ch.key), "value" to EventField(LiveFacts.word(ch.value)), LiveFacts.SAID to EventField(LiveFacts.word(ch.said)),
    ))

    /** Whether [ch] turns the fact [fact] on, as the routines read it ("When ... becomes true"). */
    private fun turnsOn(fact: String, ch: FactChange): Boolean = io.github.excusemi.pulsesquared.routine.live.RoutineEvents.of(event(ch), { null })?.let { (t, f) ->
        t == io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.FACT && f.attrs["fact"] == listOf(fact) && f.attrs["to"] == listOf("on")
    } == true

    /** How often the rain trigger fires for the changes [changes]. */
    private fun fires(changes: List<FactChange>) = changes.count { turnsOn(key, it) }

    @Test fun oneRainFiresOnceAcrossAStaleGap() {
        val store = FactStore { now }
        val told = mutableListOf<FactChange>()
        store.onChange = { told += it }
        store.put(key, true, now + 10 * 60_000L)
        now += 10 * 60_000L
        store.expire()
        // Set again 11 min after it ran out (the H23 shape).
        now += 11 * 60_000L
        store.put(key, true, now + 10 * 60_000L)
        assertEquals(listOf(true, null, true), told.map { it.value })
        assertEquals(1, fires(told))
        // It stops raining, then rains again: a real turn fires again.
        store.put(key, false, now + 10 * 60_000L)
        store.put(key, true, now + 10 * 60_000L)
        assertEquals(2, fires(told))
    }

    @Test fun anAppStartDoesNotFireAgainAndKeepsTheFactKnown() {
        val before = FactStore { now }
        var kept = ""
        before.onKept = { kept = FactStore.encode(it) }
        before.put(key, true, now + 30 * 60_000L)
        before.put("js:tide/low_soon", true, null)

        // The app restarts while it still rains.
        now += 2 * 60_000L
        val after = FactStore { now }
        val told = mutableListOf<FactChange>()
        after.onChange = { told += it }
        after.restore(FactStore.decode(kept))
        // Known at once: a case on it holds from the start, no Otherwise write first.
        assertEquals(true, after.values()[key])
        assertEquals(true, after.values()["js:tide/low_soon"])
        // The provider says the same: no change, no trigger.
        after.put(key, true, now + 60 * 60_000L)
        assertTrue(told.isEmpty())
        // A fact without an end of its own holds a while only, until its provider speaks again.
        now += FactStore.RESTORED_MS
        after.expire()
        assertEquals(listOf("js:tide/low_soon" to null), told.map { it.key to it.value })
        assertEquals(0, fires(told))
    }

    @Test fun aPluginFactForgottenAtTheStartFiresNoTriggerWhenItsPluginSaysTheSameAgain() {
        val js = "js:weather/rain_within_15"
        val store = FactStore { now }
        val told = mutableListOf<FactChange>()
        store.onChange = { told += it }
        store.restore(listOf(Fact(js, true, now - 10 * 60_000L, now + 20 * 60_000L)))
        // The plugin does not run yet at the start: its facts are forgotten, then it says the same again.
        store.removeAll("js:")
        store.put(js, true, now + 30 * 60_000L)
        assertEquals(listOf<Boolean?>(null, true), told.map { it.value })
        assertEquals(0, told.count { turnsOn(js, it) })
        // A real turn after that still fires.
        store.put(js, false, now + 30 * 60_000L)
        store.removeAll("js:")
        store.put(js, true, now + 30 * 60_000L)
        assertEquals(1, told.count { turnsOn(js, it) })
    }

    /** Right after an update the plugins do not run yet: the weather facts kept from before stay known meanwhile. */
    @Test fun keptFactsStayKnownUntilTheirPluginRunsAgain() {
        val js = "js:weather/windy"
        val store = FactStore { now }
        val told = mutableListOf<FactChange>()
        store.onChange = { told += it }
        store.restore(listOf(Fact(js, true, now - 10 * 60_000L, now + 20 * 60_000L), Fact("js:weather/air_poor", false, now - 60 * 60_000L, now - 1)))
        // The plugin facts follow the registry, in which the plugin is not on yet.
        PluginFacts.sync(store, emptyList())
        assertEquals(true, store.values()[js])
        assertTrue("no gone line, no change: $told", told.isEmpty())
        assertEquals("a kept fact that ran out goes", null, store.fact("js:weather/air_poor"))
        // The plugin speaks again: it is its fact now, and a stopped plugin's fact goes.
        store.put(js, true, now + 30 * 60_000L)
        PluginFacts.sync(store, emptyList())
        assertEquals(null, store.values()[js])
        // It ran out meanwhile: no longer kept either.
        val other = FactStore { now }
        other.restore(listOf(Fact(js, true, now, now + 60_000L)))
        now += 60_000L
        PluginFacts.sync(other, emptyList())
        assertEquals(null, other.fact(js))
    }

    @Test fun aFactThatRanOutBeforeTheStartFiresNoTriggerWhenItIsTheSameAgain() {
        val saved = listOf(Fact(key, true, now - 60 * 60_000L, now - 30 * 60_000L))
        val store = FactStore { now }
        val told = mutableListOf<FactChange>()
        store.onChange = { told += it }
        store.restore(saved)
        assertEquals(null, store.values()[key])
        store.put(key, true, now + 10 * 60_000L)
        assertEquals(listOf(true), told.map { it.value })
        assertEquals(0, fires(told))
        assertFalse(told.single().edge)
    }

    @Test fun keptFactsReadBack() {
        val facts = listOf(Fact("a/x", true, 5L, 9L), Fact("a/y", null, 6L, null), Fact("a/z", false, 7L, null))
        assertEquals(facts, FactStore.decode(FactStore.encode(facts)))
        assertEquals(emptyList<Fact>(), FactStore.decode("not json"))
    }
}
