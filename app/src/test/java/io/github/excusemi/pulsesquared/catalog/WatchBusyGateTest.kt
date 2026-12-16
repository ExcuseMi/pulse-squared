package io.github.excusemi.pulsesquared.catalog

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.avmedia.gshockapi.io.WatchDataTap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 0x28 b8 bit 04: the watch asks not to be changed (the time and DST update is skipped while it is set). Every settings
 * write of the app to that watch waits until a 0x28 with the bit clear comes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WatchBusyGateTest {
    private fun frame(b8: Int) = byteArrayOf(0x28, 0x05, 0x20, 0, 0, 0xFA.toByte(), 0, 0, b8.toByte(), 0)

    private var now = 0L
    private val lines = mutableListOf<String>()
    private val released = mutableListOf<String>()
    private val gate = WatchBusyGate(clock = { now }, log = { lines += it }).also { g ->
        g.onRelease = { w, _ -> released += w }
    }
    private val a = "gshock-aaaaaaaaaa01"
    private val b = "gshock-bbbbbbbbbb02"

    @Test fun heldWhileBusyReleasedWhenB8Clears() {
        gate.onCondition(a, "AA:01", frame(0x00))
        assertFalse(gate.holds(a))
        gate.onCondition(a, "AA:01", frame(0x04))
        assertTrue(gate.holds(a))
        gate.held(a, "auto_light")
        assertTrue(lines.last(), lines.last() == "Watch asks not to be changed (0x28 b8 bit 04): auto_light waits [$a]")
        now += 5 * 60_000
        gate.onCondition(a, "AA:01", frame(0x04))
        assertTrue("still busy", gate.holds(a))
        gate.onCondition(a, "AA:01", frame(0x00))
        assertFalse(gate.holds(a))
        assertEquals(listOf(a), released)
        assertTrue(lines.last(), lines.last().startsWith("Watch asks not to be changed (0x28 b8 bit 04) released (0x28 b8 bit 04 clear):"))
    }

    /** Busy with reason 4 (a LifeLog poll): the watch refuses writes until it ends the link, a clear 0x28 does not end it. */
    @Test fun aWatchBusyUntilItsNextLinkHoldsWritesUntilThen() {
        gate.busyUntilLink(a, "AA:01")
        assertTrue(gate.holds(a))
        assertFalse(gate.holds(b))
        gate.held(a, "workout_screens_1")
        assertEquals("Watch asks not to be changed (watch busy, reason 4): workout_screens_1 waits [$a]", lines.last())
        gate.onCondition(a, "AA:01", frame(0x00))
        assertTrue("a clear 0x28 does not end it", gate.holds(a))
        assertEquals(emptyList<String>(), released)
        gate.onLink(b)
        assertTrue(gate.holds(a))
        gate.onLink(a)
        assertFalse(gate.holds(a))
        assertEquals(listOf(a), released)
        // A bit hold is not ended by a new link.
        gate.onCondition(b, "BB:02", frame(0x04))
        gate.onLink(b)
        assertTrue(gate.holds(b))
    }

    @Test fun theStartLineSaysWhatTheBitMeans() {
        gate.onCondition(a, "AA:01", frame(0x05))
        assertTrue(gate.holds(a))
        assertEquals("Watch asks not to be changed (0x28 b8 bit 04): settings writes wait [$a]", lines.single())
        assertEquals(0x05, gate.state().getValue(a).b8)
    }

    @Test fun aStuckFlagIsLetGoAfterTheBoundAndHoldsOnlyAfterAClear() {
        gate.onCondition(a, "AA:01", frame(0x04))
        now += WatchBusyGate.MAX_HOLD_MS - 1
        gate.checkBound(a)
        assertTrue(gate.holds(a))
        now += 1
        gate.checkBound(a)
        assertFalse(gate.holds(a))
        assertEquals(listOf(a), released)
        assertTrue(lines.last(), lines.last().contains("still set after 45 min, let go as a safety net"))
        gate.onCondition(a, "AA:01", frame(0x04))
        assertFalse("the stuck flag does not hold again", gate.holds(a))
        gate.onCondition(a, "AA:01", frame(0x00))
        gate.onCondition(a, "AA:01", frame(0x04))
        assertTrue("a new busy spell after a clear holds", gate.holds(a))
    }

    @Test fun anotherWatchIsNotHeld() {
        gate.onCondition(a, "AA:01", frame(0x04))
        assertTrue(gate.holds(a))
        assertFalse(gate.holds(b))
        gate.onCondition(b, "BB:02", frame(0x00))
        assertTrue("b's clear does not release a", gate.holds(a))
        assertEquals(emptyList<String>(), released)
    }

    @Test fun otherBitsAndShortFramesAreNoHold() {
        gate.onCondition(a, "AA:01", frame(0x01))
        gate.onCondition(a, "AA:01", byteArrayOf(0x28, 0x05))
        gate.onCondition(a, "AA:01", byteArrayOf(0x26, 0, 0, 0, 0, 0, 0, 0, 0x04))
        assertFalse(gate.holds(a))
    }

    @Test fun theReadsOfTheLibraryFeedTheGate() {
        fun read(kind: String, raw: ByteArray, code: Int? = null, watch: String = "AA:01") = WatchDataTap.Read(kind, raw, null, code = code, watch = watch)
        val key = { addr: String -> if (addr == "AA:01") a else b }
        WatchBusyGateRuntime.onRead(gate, read("condition", frame(0x04)), key)
        assertTrue("the LifeLog's 0x28", gate.holds(a))
        WatchBusyGateRuntime.onRead(gate, read("setting", frame(0x00), code = 0x13), key)
        assertTrue("another setting read is no 0x28", gate.holds(a))
        WatchBusyGateRuntime.onRead(gate, read("sleep", byteArrayOf(0x26, 0x12, 0x02)), key)
        assertTrue("a night read is no release: only a clear 0x28 is", gate.holds(a))
        WatchBusyGateRuntime.onRead(gate, read("notice", frame(0x00), code = 0x28), key)
        assertFalse("the watch's own clear 0x28", gate.holds(a))
        WatchBusyGateRuntime.onRead(gate, read("setting", frame(0x04), code = 0x28, watch = "BB:02"), key)
        assertTrue("an 0x28 setting read", gate.holds(b))
        assertFalse(gate.holds(a))
    }

    // The queue: held writes wait as waiting changes and go out on release.

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val written = mutableListOf<Pair<String, Any>>()
    private val light = SettingsCatalog.find("auto_light")!!
    private val face = SettingsCatalog.find("watch_face")!!

    private fun TestScope.queue(watch: String = a) = SettingQueue(
        WaitingStore(WatchStore(Mem())),
        read = { emptyMap() },
        write = { s, v -> written += s.id to v; WriteOutcome.Done },
        watch = { watch }, connected = { true }, busy = { false }, scope = backgroundScope,
        log = { lines += it }, busyGate = gate,
    )

    @Test fun theAppsWriteWaitsAndGoesOutWhenReleased() = runTest {
        val q = queue()
        gate.onRelease = { w, _ -> kotlinx.coroutines.runBlocking { q.sendTo(w) { true } } }
        gate.waitingCount = { q.of(it).size }
        gate.onCondition(a, "AA:01", frame(0x04))
        assertTrue(q.holdFor(a, light, true))
        assertTrue(q.holdFor(a, face, "time_only"))
        assertEquals(WriteOutcome.Waiting, q.change(light, false, was = true))
        assertEquals("nothing reaches the watch while it asks to wait", emptyList<Pair<String, Any>>(), written)
        assertEquals(mapOf("auto_light" to false, "watch_face" to "time_only"), q.of(a).mapValues { it.value.value })
        q.sendTo(a) { true }
        assertEquals("a send while held sends nothing", emptyList<Pair<String, Any>>(), written)
        gate.onCondition(a, "AA:01", frame(0x00))
        assertEquals(setOf("auto_light" to false, "watch_face" to "time_only"), written.toSet())
        assertTrue(q.of(a).isEmpty())
        assertTrue(lines.any { it == "Watch asks not to be changed (0x28 b8 bit 04) released (0x28 b8 bit 04 clear): 2 waiting changes sent [$a]" })
    }

    @Test fun aWriteToAnotherWatchIsNotHeld() = runTest {
        val q = queue(watch = b)
        gate.onCondition(a, "AA:01", frame(0x04))
        assertFalse(q.holdFor(b, light, true))
        assertEquals(WriteOutcome.Done, q.change(light, true, was = false))
        assertEquals(listOf("auto_light" to true), written)
    }

    @Test fun theWakeUpBuzzIsNoWriteAndNeverPassesTheGate() {
        val src = File("src/main/java/io/github/excusemi/pulsesquared/plugins/PluginHubDelivery.kt").readText()
        val buzz = src.substringAfter("suspend fun PluginHub.sendBuzz(").substringBefore("suspend fun PluginHub.writeSettingsOnLink(")
        assertTrue("sent straight", "sendNotificationNow" in buzz)
        assertFalse("not held", "busy" in buzz.lowercase())
        val settings = src.substringAfter("suspend fun PluginHub.writeSettingsOnLink(").substringBefore("fun PluginHub.actingAddress")
        assertTrue("the plugins' settings writes are", "busyHold(" in settings)
    }
}
