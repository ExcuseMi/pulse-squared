package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The watch's sound and vibration while Do Not Disturb is on ([WatchSound]): quiet, then back as the person set them. */
class WatchSoundTest {
    private val at = LocalDateTime.of(2026, 12, 2, 22, 0)
    private val r = WatchSound.DEFAULT_RULES
    private fun snap(dnd: Boolean?) = ConditionsSnapshot(at, dnd = dnd)
    private val set = mapOf<String, Any?>("notification_sound_mode" to "on", "notification_vibration_mode" to "custom_per_event")

    private class MapStore : KeyValueStore {
        val map = HashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun delete(key: String) { map.remove(key) }
        override fun keys() = map.keys.toSet()
    }

    @Test fun offIsTheCatalogsValue() {
        for (id in WatchSound.SETTINGS) {
            val c = SettingsCatalog.find(id)!!.control as Control.Choice
            assertTrue("$id has ${WatchSound.OFF}: ${c.values}", WatchSound.OFF in c.values)
        }
    }

    @Test fun quietWhileDndThenBackAsSet() {
        var st = WatchSoundState(on = true)
        // Before Do Not Disturb: nothing written.
        val day = WatchSound.step(r, snap(false), st, set)
        assertEquals(emptyMap<String, String>(), day.writes)
        st = day.state
        // Do Not Disturb on: both off, the person's values kept.
        val on = WatchSound.step(r, snap(true), st, set)
        assertEquals(mapOf("notification_sound_mode" to "off", "notification_vibration_mode" to "off"), on.writes)
        assertEquals(set, on.state.saved)
        assertEquals("rule 1 (quiet (sound and vibration off)) holds: do not disturb", ValueRulesEval.logText(on.pick, WatchSound::name, r))
        st = on.state
        // Still on, the person turned vibration back on: that holds.
        val held = mapOf<String, Any?>("notification_sound_mode" to "off", "notification_vibration_mode" to "on")
        assertEquals(emptyMap<String, String>(), WatchSound.step(r, snap(true), st, held).writes)
        // Off again: put back as they were before.
        val off = WatchSound.step(r, snap(false), st, held)
        assertEquals(mapOf("notification_sound_mode" to "on", "notification_vibration_mode" to "custom_per_event"), off.writes)
        assertNull(off.state.saved)
    }

    @Test fun unknownDndIsNotQuiet() {
        val s = WatchSound.step(r, snap(null), WatchSoundState(on = true), set)
        assertEquals(emptyMap<String, String>(), s.writes)
        assertEquals(WatchSound.KEEP, s.state.value)
    }

    @Test fun offUntilTurnedOnAndKept() {
        val store = WatchStore(MapStore())
        assertFalse(WatchSound.on(store, "w"))
        WatchSound.turnOn(store, "w")
        assertTrue(WatchSound.on(store, "w"))
        assertEquals(r, WatchSound.rules(store, "w"))
        assertEquals(r, WatchSound.decodeRules(WatchSound.encodeRules(r)))
    }

    /** A watch that holds [held], fails the writes of [failing] and keeps writes while [busy] (the busy gate). */
    private class FakeWatch(val held: MutableMap<String, Any?>) : SoundWatch {
        val failing = HashSet<String>()
        var busy = false
        val queue = HashMap<String, Any?>()
        override suspend fun read(): Map<String, Any?> = HashMap(held)
        override fun waiting(): Map<String, Any?> = HashMap(queue)
        override suspend fun write(id: String, value: String): WriteOutcome = when {
            id in failing -> WriteOutcome.Failed("write failed")
            busy -> { queue[id] = value; WriteOutcome.Waiting }
            else -> { held[id] = value; WriteOutcome.Done }
        }
        override fun written(id: String) { queue.remove(id) }
        /** The busy gate lets go: the waiting changes land. */
        fun land() { held.putAll(queue); queue.clear() }
    }

    private fun check(store: WatchStore, watch: FakeWatch, dnd: Boolean) =
        kotlinx.coroutines.runBlocking { WatchSound.check(store, "w", snap(dnd), watch, {}, {}) }

    @Test fun anUnreadValueIsNotQuiet() {
        val s = WatchSound.step(r, snap(true), WatchSoundState(on = true, value = WatchSound.KEEP), mapOf("notification_sound_mode" to "on"))
        assertTrue(s.unread)
        assertEquals(emptyMap<String, String>(), s.writes)
        assertEquals(WatchSound.KEEP, s.state.value)
        assertNull(s.state.saved)
    }

    @Test fun aHalfFailedQuietKeepsThePersonsValues() {
        val store = WatchStore(MapStore())
        WatchSound.turnOn(store, "w")
        val watch = FakeWatch(HashMap(set))
        check(store, watch, dnd = false)
        watch.failing += "notification_vibration_mode"
        check(store, watch, dnd = true)
        assertEquals("off", watch.held["notification_sound_mode"])
        assertEquals(set, WatchSound.state(store, "w").saved)
        watch.failing.clear()
        check(store, watch, dnd = true)
        assertEquals(set, WatchSound.state(store, "w").saved)
        check(store, watch, dnd = false)
        assertEquals(set, watch.held)
    }

    @Test fun turnedOffWhileQuietPutsTheValuesBack() {
        val store = WatchStore(MapStore())
        WatchSound.turnOn(store, "w")
        val watch = FakeWatch(HashMap(set))
        check(store, watch, dnd = true)
        assertEquals("off", watch.held["notification_sound_mode"])
        WatchSound.turnOn(store, "w", on = false)
        assertTrue(WatchSound.due(store, "w"))
        check(store, watch, dnd = true)
        assertEquals(set, watch.held)
        assertFalse(WatchSound.due(store, "w"))
    }

    @Test fun aWaitingQuietWriteIsReplacedWhenDndEnds() {
        val store = WatchStore(MapStore())
        WatchSound.turnOn(store, "w")
        val watch = FakeWatch(HashMap(set))
        check(store, watch, dnd = false)
        watch.busy = true
        check(store, watch, dnd = true)
        assertEquals(set, watch.held)
        check(store, watch, dnd = false)
        watch.land()
        assertEquals(set, watch.held)
        assertEquals(WatchSound.KEEP, WatchSound.state(store, "w").value)
    }
}
