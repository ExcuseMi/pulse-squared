package io.github.excusemi.pulsesquared.providers.core

import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.providers.builtin.content.BuiltinContent
import io.github.excusemi.pulsesquared.providers.builtin.content.TideFacts
import io.github.excusemi.pulsesquared.providers.plugin.PluginProviders
import io.github.excusemi.pulsesquared.tide.Extreme
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Watch content: one owner per slot, the built-in by default and a plugin only when the person picks it
 * (anything new starts off); a refused write never reaches the watch; a plugin that set the face before keeps doing so
 * while the automatic watch face is off; the pin and the busy gate hold a write; every write, wait and skip is logged
 * and kept as the slot's last write; the families' slots; the tide facts.
 */
class ContentWriterTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun putAll(values: Map<String, String?>) = values.forEach { (k, v) -> if (v == null) m.remove(k) else m[k] = v }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val w = "W1"
    private val store = ContentStore(WatchStore(Mem()) { 1_000L })
    private val face = Provider(BuiltinContent.AUTOFACE, "Automatic watch face", setOf(Role.CONTENT), content = listOf(ContentSpec(setOf(SlotKind.FACE, SlotKind.CUSTOM_ITEM))))
    private val tide = Provider(BuiltinContent.TIDE, "Tide", setOf(Role.CONTENT), content = listOf(ContentSpec(setOf(SlotKind.TIDE_PORT))))
    private val meeting = Provider(ProviderId.js("meeting"), "Meeting", setOf(Role.CONTENT), origin = Origin.JS_PLUGIN,
        content = listOf(ContentSpec(setOf(SlotKind.CUSTOM_ITEM, SlotKind.WORLD_CITY), "Next meeting")))
    private var providers = listOf(face, tide, meeting)
    private var faceOn = true
    private var pinned = false
    private var busy = false
    private val log = mutableListOf<String>()
    private val owners = ContentOwners(store, { providers }) { p, _, _ -> p == BuiltinContent.AUTOFACE && faceOn || p == BuiltinContent.TIDE }
    private val writer = ContentWriter(owners, store, { pinned }, { busy }, { log += it }, { 5_000L })

    private fun req(slot: ContentSlot, p: Provider, value: String = "steps") = ContentRequest(w, slot, p.id, p.name, value, "asleep")

    private fun write(slot: ContentSlot, p: Provider, out: WriteOutcome = WriteOutcome.Done): Pair<ContentResult, Int> = runBlocking {
        var sinks = 0
        writer.write(req(slot, p)) { sinks++; out } to sinks
    }

    @Test fun theBuiltInOwnsAndAPluginOnlyWhenPicked() {
        assertEquals(Owner(BuiltinContent.AUTOFACE, OwnerWhy.DEFAULT), owners.owner(w, ContentSlot.CUSTOM_ITEM))
        faceOn = false
        // Off: still the built-in's, never a plugin's by itself (anything new starts off).
        assertEquals(Owner(BuiltinContent.AUTOFACE, OwnerWhy.DEFAULT_OFF), owners.owner(w, ContentSlot.CUSTOM_ITEM))
        val city = ContentSlot(SlotKind.WORLD_CITY, 2)
        assertEquals("a plugin alone never takes a slot", Owner(null, OwnerWhy.NONE), owners.owner(w, city))
        store.choose(w, ContentSlot.CUSTOM_ITEM, meeting.id.value)
        assertEquals(Owner(meeting.id, OwnerWhy.CHOSEN), owners.owner(w, ContentSlot.CUSTOM_ITEM))
        assertEquals("one owner: the face stays the built-in's", BuiltinContent.AUTOFACE, owners.owner(w, ContentSlot.FACE).provider)
        store.choose(w, ContentSlot.CUSTOM_ITEM, ContentStore.NOBODY)
        assertEquals(Owner(null, OwnerWhy.NOBODY), owners.owner(w, ContentSlot.CUSTOM_ITEM))
        assertEquals("per watch", BuiltinContent.AUTOFACE, owners.owner("W2", ContentSlot.CUSTOM_ITEM).provider)
    }

    @Test fun aChoiceShowsOnlyWithAnAlternative() {
        assertTrue(owners.hasChoice(ContentSlot.CUSTOM_ITEM))
        assertFalse("the face: only the built-in", owners.hasChoice(ContentSlot.FACE))
        assertFalse(owners.hasChoice(ContentSlot(SlotKind.TIDE_PORT, 1)))
        assertEquals(listOf(face.id, meeting.id), owners.candidates(ContentSlot.CUSTOM_ITEM).map { it.id })
    }

    @Test fun aWriteOfAnotherOwnerIsRefusedAndNeverWritten() {
        val (r, sinks) = write(ContentSlot.CUSTOM_ITEM, meeting)
        assertEquals(ContentResult.Skipped("filled by Automatic watch face"), r)
        assertEquals(0, sinks)
        assertEquals("Watch content [W1]: custom item steps by Meeting: skipped: filled by Automatic watch face (asleep)", log.single())
        assertEquals(ContentEnd.SKIPPED, store.last(w)["CUSTOM_ITEM"]?.end)
        store.choose(w, ContentSlot.CUSTOM_ITEM, meeting.id.value)
        assertEquals(ContentResult.Written to 1, write(ContentSlot.CUSTOM_ITEM, meeting))
        val (again, n) = write(ContentSlot.CUSTOM_ITEM, face)
        assertTrue(again is ContentResult.Skipped && n == 0)
        store.choose(w, ContentSlot.CUSTOM_ITEM, ContentStore.NOBODY)
        assertEquals(ContentResult.Skipped("left as set on the watch (Nobody)"), write(ContentSlot.CUSTOM_ITEM, face).first)
    }

    @Test fun theOwnersWriteIsLoggedAndKept() {
        assertEquals(ContentResult.Written to 1, write(ContentSlot.FACE, face))
        assertEquals("Watch content [W1]: face steps by Automatic watch face: written (asleep)", log.single())
        assertEquals(LastWrite(5_000L, "app:autoface", "Automatic watch face", "steps", "asleep", ContentEnd.WRITTEN), store.last(w)["FACE"])
        assertEquals(ContentResult.Failed("no answer"), write(ContentSlot.FACE, face, WriteOutcome.Failed("no answer")).first)
        assertEquals(ContentResult.Waiting(ContentWriter.AWAY), write(ContentSlot.FACE, face, WriteOutcome.Waiting).first)
    }

    @Test fun thePinAndTheBusyGateHold() {
        pinned = true
        assertEquals(ContentResult.Waiting(ContentWriter.PINNED) to 0, write(ContentSlot.FACE, face))
        assertEquals("a tide port is no face", ContentResult.Written to 1, write(ContentSlot(SlotKind.TIDE_PORT, 1), tide))
        pinned = false
        busy = true
        // A setting waits in the setting queue (its sink says Waiting); a tide port is a transfer, held here.
        assertEquals(ContentResult.Waiting(ContentWriter.QUEUED) to 1, write(ContentSlot.FACE, face, WriteOutcome.Waiting))
        // A sink that only queued it (as the wake-up's backup alarm does) is not written yet: "queued", never "written".
        assertEquals(ContentResult.Waiting(ContentWriter.QUEUED) to 1, write(ContentSlot.FACE, face, WriteOutcome.Done))
        assertTrue(log.any { it.contains("waits: queued until the watch allows changes") })
        assertFalse(log.last().contains(": written"))
        assertEquals(ContentResult.Waiting(ContentWriter.BUSY) to 0, write(ContentSlot(SlotKind.TIDE_PORT, 2), tide))
        assertTrue(log.any { it.contains("tide port 2 steps by Tide: waits: the watch asks not to be changed") })
    }

    @Test fun aValueThatNamesAPlaceIsLeftOutOfTheLog() = runBlocking {
        val r = ContentRequest(w, ContentSlot(SlotKind.TIDE_PORT, 2), tide.id, tide.name, "Oostende", "nearest", logValue = "")
        writer.write(r) { WriteOutcome.Done }
        assertTrue(log.last(), log.last().contains("tide port 2 by Tide: written"))
        assertFalse(log.any { it.contains("Oostende") })
        // The slot page keeps the name.
        assertEquals("Oostende", store.last(w)[r.slot.id]?.value)
    }

    @Test fun aPluginThatSetTheFaceBeforeKeepsDoingSoWhileTheBuiltInIsOff() {
        val legacy = PluginProviders.content(emptyList(), implicit = true)
        assertEquals(setOf(SlotKind.FACE, SlotKind.CUSTOM_ITEM), legacy.single().kinds)
        val my = Provider(ProviderId.js("my_automations"), "My automations", setOf(Role.CONTENT), content = legacy)
        providers = listOf(face, my)
        assertEquals("auto face on: its slot", "filled by Automatic watch face", writer.directRefusal(my.id, w, ContentSlot.FACE))
        faceOn = false
        assertNull("auto face off: as before 0.4.22", writer.directRefusal(my.id, w, ContentSlot.FACE))
        assertEquals("but content.set needs a pick", "filled by Automatic watch face", writer.refusal(my.id, w, ContentSlot.FACE))
        store.choose(w, ContentSlot.FACE, my.id.value)
        faceOn = true
        assertNull("picked: its own", writer.directRefusal(my.id, w, ContentSlot.FACE))
    }

    @Test fun declaredContentKeepsOnlyKindsPluginsFill() {
        assertEquals(ContentSpec(setOf(SlotKind.WORLD_CITY), "Clock"), PluginProviders.content(listOf("world_city", "ALARM", "TIDE_PORT"), " Clock "))
        assertNull(PluginProviders.content(listOf("ALARM"), ""))
    }

    @Test fun slotsComeFromTheFamily() {
        assertEquals(listOf("FACE", "CUSTOM_ITEM", "TIDE_PORT:1", "TIDE_PORT:2", "WORLD_CITY:1", "ALARM:1"),
            FamilySlots(faces = true, tidePorts = 2, worldCities = 1, alarms = 1).slots().map { it.id })
        assertEquals(emptyList<ContentSlot>(), FamilySlots().slots())
        assertEquals(ContentSlot(SlotKind.WORLD_CITY, 2), ContentSlot.parse("WORLD_CITY:2"))
        assertNull(ContentSlot.parse("WORLD_CITY"))
        assertNull(ContentSlot.parse("FACE:1"))
    }

    @Test fun tideFactsHoldUntilTheyFlip() {
        val ext = listOf(Extreme(10_000, 2.0, true), Extreme(32_000, 0.2, false))
        assertEquals(false to 6_400_000L, TideFacts.within(ext, 1_000, high = true))
        assertEquals(true to 10_060_000L, TideFacts.within(ext, 7_000, high = true))
        assertEquals(false to 28_400_000L, TideFacts.within(ext, 7_000, high = false))
        assertNull(TideFacts.within(ext, 40_000, high = true))
        assertEquals(mapOf(TideFacts.HIGH to (null to null), TideFacts.LOW to (null to null)), TideFacts.of(null, 0))
    }
}
