package io.github.excusemi.pulsesquared.events

import java.io.File
import java.util.concurrent.Executor
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds
import io.github.excusemi.pulsesquared.plugin.api.ContextScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The context: built from the state events only, equal to replaying them, versioned, stable per version, kept. */
class EventContextTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_000_000L

    @Before fun setUp() {
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.clock = { now++ }
        Events.sink = {}
    }

    @After fun reset() {
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.clock = System::currentTimeMillis
        Events.sink = { io.github.excusemi.pulsesquared.log.AppLog.eventLine(it) }
    }

    private fun f(v: Any) = EventField.of(v)!!

    /** One of each way a state is said: a watch's, values (partial), a setting, a pair, an area, a plugin's, a phone's. */
    private fun mix() {
        Events.emit(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch("W"), mapOf(EventText.CONNECTED to f(true)), watch = "W")
        Events.emit(EventKind.WATCH_VALUES_CHANGED, Actor.watch("W"), mapOf("health.steps_today" to f(100L), "watch.battery" to f(80L)), watch = "W")
        Events.emit(EventKind.WATCH_VALUES_CHANGED, Actor.watch("W"), mapOf("health.steps_today" to f(250L)), watch = "W")
        Events.emit(EventKind.WATCH_SETTING_CHANGED, Actor.watch("W"), mapOf("step_goal" to f(8000L), EventText.CHANGE to f("FIRST")), watch = "W")
        Events.emit(EventKind.WATCH_BUTTON_PRESSED, Actor.watch("W"), watch = "W")
        Events.emit(EventKind.DRIVING_STARTED, Actor.phone(), mapOf(PhoneEventKinds.VIA to f("ACTIVITY")), watch = "")
        Events.emit(EventKind.AREA_ENTERED, Actor.phone(), mapOf(PhoneEventKinds.AREA to f("Work"), PhoneEventKinds.INSIDE to f(true)), watch = "")
        Events.emit(EventKind.CHARGING_CHANGED, Actor.phone(), mapOf(PhoneEventKinds.CHARGING to f(true), PhoneEventKinds.PLUG to f("USB")), watch = "")
        Events.emit(EventKind.PLUGIN_STATE_CHANGED, Actor.plugin("tasker", "Tasker", "1"), mapOf("state" to f("ON")), watch = "")
        Events.emit(EventKind.TIMEZONE_CHANGED, Actor.app(), mapOf("time_zone" to f("Europe/Brussels")), watch = "")
        Events.emit(EventKind.CHARGING_CHANGED, Actor.phone(), mapOf(PhoneEventKinds.CHARGING to f(false)), watch = "")
        Events.emit(EventKind.DRIVING_STOPPED, Actor.phone(), watch = "")
        Events.emit(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch("V"), mapOf(EventText.CONNECTED to f(true)), watch = "V")
    }

    private fun names(c: ContextState, scope: ContextScope, watch: String? = null) =
        c.entries.values.filter { it.scope == scope && it.watch == watch }.associate { it.name to it.field.value }

    @Test fun theContextEqualsReplayingTheEvents() {
        mix()
        val replayed = StateNames.replay(Events.events.value.reversed())
        assertEquals(replayed, Events.context.value)
        assertEquals(mapOf("connected" to true, "health.steps_today" to 250L, "watch.battery" to 80L, "setting.step_goal" to 8000L), names(Events.context.value, ContextScope.WATCH, "W"))
        assertEquals(
            "a whole state drops what it no longer says (the plug, the way of driving)",
            mapOf("driving" to false, "area.Work" to true, "charging.charging" to false),
            names(Events.context.value, ContextScope.PHONE),
        )
        assertEquals(mapOf("plugin.tasker.state" to "ON", "timezone.time_zone" to "Europe/Brussels"), names(Events.context.value, ContextScope.APP))
    }

    @Test fun eachStateEventMovesTheVersionByOneAndEveryEventCarriesIt() {
        mix()
        var v = 0L
        for (e in Events.events.value.reversed()) {
            if (e.kind.isState) v++
            assertEquals(e.kind.name, v, e.contextVersion)
        }
        assertEquals(v, Events.context.value.version)
        assertEquals(12, v)
    }

    @Test fun theContextAtAVersionIsStable() {
        mix()
        val v = Events.context.value.version - 3
        val then = Events.contextAt(v)!!
        assertEquals(v, then.version)
        assertEquals("replaying up to that version", StateNames.replay(Events.events.value.reversed().filter { it.contextVersion <= v }), then)
        Events.emit(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch("W"), mapOf(EventText.CONNECTED to f(false)), watch = "W")
        Events.emit(EventKind.DND_CHANGED, Actor.phone(), mapOf(PhoneEventKinds.DND to f(true)), watch = "")
        assertEquals("later events do not change it", then, Events.contextAt(v))
        assertNull("a future version", Events.contextAt(Events.context.value.version + 1))
        assertEquals(ContextState.EMPTY, Events.contextAt(0))
    }

    @Test fun onlyTheKeptVersionsCanBeAskedFor() {
        val store = ContextStore(null, keep = 3)
        repeat(6) { i -> store.apply(Event("e$i", EventKind.DND_CHANGED, Actor.phone(), i.toLong(), "UTC", fields = mapOf(PhoneEventKinds.DND to f(i % 2 == 0)))) }
        assertEquals(6, store.current.version)
        assertTrue(store.at(3) != null)
        assertNull("older than the kept steps", store.at(2))
    }

    @Test fun theContextSurvivesARestart() {
        val file = File(tmp.root, "events/events.jsonl")
        Events.install(file, Executor { it.run() })
        Events.clear()
        mix()
        val before = Events.context.value
        val mid = Events.contextAt(before.version - 2)
        Events.install(null, Executor { it.run() })
        Events.clear()
        assertFalse(Events.context.value == before)
        Events.install(file, Executor { it.run() })
        assertEquals(before, Events.context.value)
        assertEquals("an earlier version too", mid, Events.contextAt(before.version - 2))
    }

    @Test fun sayingTheSameAgainIsNoChange() {
        mix()
        val c = Events.context.value
        assertTrue(StateNames.says(c, EventKind.CHARGING_CHANGED, Actor.phone(), mapOf(PhoneEventKinds.CHARGING to f(false)), null))
        assertFalse("a field more", StateNames.says(c, EventKind.CHARGING_CHANGED, Actor.phone(), mapOf(PhoneEventKinds.CHARGING to f(false), PhoneEventKinds.PLUG to f("AC")), null))
        assertTrue("a pair says its kind", StateNames.says(c, EventKind.DRIVING_STOPPED, Actor.phone(), emptyMap(), null))
        assertFalse(StateNames.says(c, EventKind.DRIVING_STARTED, Actor.phone(), emptyMap(), null))
        assertTrue("values are partial", StateNames.says(c, EventKind.WATCH_VALUES_CHANGED, Actor.watch("W"), mapOf("watch.battery" to f(80L)), "W"))
    }
}
