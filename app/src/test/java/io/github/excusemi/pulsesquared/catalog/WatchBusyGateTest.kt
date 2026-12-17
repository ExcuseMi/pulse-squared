package io.github.excusemi.pulsesquared.catalog

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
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
        assertTrue(lines.last(), lines.last() == "Watch busy (0x28 b8 bit 04): auto_light waits [$a]")
        now += 5 * 60_000
        gate.onCondition(a, "AA:01", frame(0x04))
        assertTrue("still busy", gate.holds(a))
        gate.onCondition(a, "AA:01", frame(0x00))
        assertFalse(gate.holds(a))
        assertEquals(listOf(a), released)
        assertTrue(lines.last(), lines.last().startsWith("Watch free again (0x28 b8 bit 04 clear) after 5 min: waited: auto_light;"))
    }

    /** Busy with reason 4 (a LifeLog poll): a clear 0x28 on that link does not end it, nor does a new link alone. */
    @Test fun aWatchBusyUntilItsNextLinkHoldsWritesUntilThen() {
        gate.busyUntilLink(a, "AA:01")
        assertTrue(gate.holds(a))
        assertFalse(gate.holds(b))
        gate.held(a, "workout_screens_1")
        assertEquals("Watch busy (watch busy, reason 4): workout_screens_1 waits [$a]", lines.last())
        gate.onCondition(a, "AA:01", frame(0x00))
        assertTrue("a clear 0x28 does not end it", gate.holds(a))
        assertEquals(emptyList<String>(), released)
        gate.onLink(b)
        assertTrue(gate.holds(a))
        // A new link alone frees nothing: the watch may be in a measurement screen again; a clear 0x28 does.
        val asked = mutableListOf<Pair<String, String>>()
        gate.onCheckNow = { w, address -> asked += w to address }
        gate.onLink(a)
        assertTrue("a new link is no release", gate.holds(a))
        assertTrue("it waits like the bit now", gate.measuring(a))
        assertEquals(emptyList<String>(), released)
        assertEquals("its 0x28 is read at once", listOf(a to "AA:01"), asked)
        assertEquals("not counted as a check", 0, gate.state().getValue(a).checks)
        gate.onCondition(a, "AA:01", frame(0x00))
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
        assertEquals("Watch busy (0x28 b8 bit 04, a measurement or exercise screen): no LifeLog reads, settings reads or writes until it ends; its 0x28 is read again in 2 min [$a]", lines.single())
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
        assertTrue(lines.any { it == "Watch free again (0x28 b8 bit 04 clear) after 0 min: waited: auto_light, watch_face; 2 waiting changes sent [$a]" })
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

    @Test fun aWaitLineIsSaidOncePerHold() {
        gate.onCondition(a, "AA:01", frame(0x04))
        gate.held(a, WatchBusyGate.LIFELOG)
        gate.held(a, WatchBusyGate.LIFELOG)
        assertEquals(1, lines.count { it.endsWith("the LifeLog read waits [$a]") })
    }

    @Test fun measuringIsTheBitNotAReason4Hold() {
        gate.busyUntilLink(a, "AA:01")
        assertTrue(gate.holds(a))
        assertFalse("reason 4 is no measurement", gate.measuring(a))
        gate.onCondition(a, "AA:01", frame(0x04))
        assertTrue("the bit turns it into one", gate.measuring(a))
        assertTrue(gate.measuringAt("aa:01"))
        assertFalse(gate.measuringAt("BB:02"))
        gate.busyUntilLink(b, "BB:02")
        assertFalse(gate.measuringAt("BB:02"))
        assertTrue("the setup's writes wait for a reason 4 hold too", gate.heldAt("BB:02"))
    }

    @Test fun checksBackOff2Then5Then10Minutes() {
        gate.onCondition(a, "AA:01", frame(0x04))
        assertEquals(emptyList<Pair<String, String>>(), gate.dueChecks(now + 60_000))
        now += 2 * 60_000
        assertEquals(listOf(a to "AA:01"), gate.dueChecks(now))
        assertEquals("not again at once", emptyList<Pair<String, String>>(), gate.dueChecks(now + 60_000))
        now += 5 * 60_000
        assertEquals(listOf(a to "AA:01"), gate.dueChecks(now))
        now += 9 * 60_000
        assertEquals(emptyList<Pair<String, String>>(), gate.dueChecks(now))
        now += 60_000
        assertEquals(listOf(a to "AA:01"), gate.dueChecks(now))
        now += 10 * 60_000
        assertEquals("10 min from then on", listOf(a to "AA:01"), gate.dueChecks(now))
    }

    @Test fun aReconnectWaitsTheGapAndEachTryMovesItOn() {
        assertEquals("a free watch: no wait", 0L, gate.reconnectGapMs(a))
        gate.onCondition(a, "AA:01", frame(0x04))
        assertEquals(2 * 60_000L, gate.reconnectGapMs(a))
        gate.reconnectTried(a)
        assertEquals(5 * 60_000L, gate.reconnectGapMs(a))
        gate.reconnectTried(a)
        gate.reconnectTried(a)
        assertEquals(10 * 60_000L, gate.reconnectGapMs(a))
    }

    /**
     * Checks and reconnects mixed: the minute timer's checks while unlinked are no checks (not counted), the tries have
     * their own count (2 then 5 min, not 2, 10, 10), and once unlinked 5 min the normal pace takes over (no floor).
     */
    @Test fun checksWhileUnlinkedDoNotMoveTheReconnectGaps() {
        var linked = true
        gate.onCondition(a, "AA:01", frame(0x04))
        now += 2 * 60_000
        assertEquals("a linked check", listOf(a to "AA:01"), gate.dueChecks(now) { linked })
        // The link ends: the redial asks its first gap.
        linked = false
        assertEquals(2 * 60_000L, gate.reconnectGapMs(a, now))
        for (m in 1..2) { now += 60_000; assertEquals("no check while unlinked", emptyList<Pair<String, String>>(), gate.dueChecks(now) { linked }) }
        gate.reconnectTried(a, now)
        assertEquals("the second try: 5 min", 5 * 60_000L, gate.reconnectGapMs(a, now))
        for (m in 1..2) { now += 60_000; gate.dueChecks(now) { linked } }
        assertEquals("still 5 min: the checks did not count", 5 * 60_000L, gate.reconnectGapMs(a, now))
        now += 2 * 60_000
        gate.reconnectTried(a, now)
        assertEquals("unlinked 6 min: the normal pace", 0L, gate.reconnectGapMs(a, now))
        assertEquals("the checks kept their own count", 1, gate.state().getValue(a).checks)
        // Back: the count starts over and its 0x28 is read at once.
        val asked = mutableListOf<String>()
        gate.onCheckNow = { w, _ -> asked += w }
        linked = true
        gate.onLink(a)
        assertEquals(listOf(a), asked)
        assertEquals("the link's read is no check", 1, gate.state().getValue(a).checks)
        assertEquals(listOf(a to "AA:01"), gate.dueChecks(now) { linked })
        assertEquals(0, gate.state().getValue(a).reconnects)
        assertEquals(2 * 60_000L, gate.reconnectGapMs(a, now))
    }

    /** The library asks the gate about the 0x28 it read: a bit let go by the safety net is not busy. */
    @Test fun theVerdictOfTheGateLetsAStuckBitGo() {
        val key = { _: String -> a }
        assertTrue(WatchBusyGateRuntime.verdict(gate, "AA:01", frame(0x04), key))
        now += WatchBusyGate.MAX_HOLD_MS
        assertFalse("let go after the bound", WatchBusyGateRuntime.verdict(gate, "AA:01", frame(0x04), key))
        assertFalse(WatchBusyGateRuntime.verdict(gate, "AA:01", frame(0x00), key))
        assertTrue("a new spell after a clear", WatchBusyGateRuntime.verdict(gate, "AA:01", frame(0x04), key))
    }

    /** A reason 4 hold is no measurement: the library's reads go on, only its setup waits. */
    @Test fun reason4HoldsTheSetupNotTheReads() {
        gate.busyUntilLink(a, "AA:01")
        assertFalse(WatchBusyGateRuntime.verdict(gate, "AA:01", null) { a })
        assertFalse(gate.measuringAt("AA:01"))
        assertTrue(gate.heldAt("AA:01"))
        val src = File("src/main/java/io/github/excusemi/pulsesquared/catalog/WatchBusyGateRuntime.kt").readText()
        assertTrue("reads ask measuringAt", "WatchQuiet.busy = { address -> gate.measuringAt(address) }" in src)
        assertTrue("the setup asks heldAt", "WatchQuiet.setupHeld = { address -> gate.heldAt(address) }" in src)
        val sync = File("src/main/java/io/github/excusemi/pulsesquared/ui/health/BackgroundHealthSync.kt").readText()
        assertFalse("no made-up bit-04 frame turns reason 4 into a measurement", "0x04, 0)" in sync)
    }

    /** A tap written through to a busy watch ends the waiting change of the same setting: it does not undo the tap later. */
    @Test fun aTapThroughClearsTheWaitingChangeOfItsSetting() = runTest {
        val q = queue()
        gate.onCondition(a, "AA:01", frame(0x04))
        assertTrue(q.holdFor(a, light, true))
        assertTrue(q.holdFor(a, face, "time_only"))
        q.afterThrough(a, "auto_light", WriteOutcome.Failed("no answer"))
        assertEquals("a failed tap leaves it", setOf("auto_light", "watch_face"), q.of(a).keys)
        q.afterThrough(a, "auto_light", WriteOutcome.Done)
        assertEquals(setOf("watch_face"), q.of(a).keys)
        val src = File("src/main/java/io/github/excusemi/pulsesquared/catalog/CatalogStore.kt").readText()
        assertTrue("the tap's write calls it", "queue.afterThrough(watchKeyOf(address), setting.id, it)" in src)
    }

    @Test fun theFreeLineNamesWhatWaitedAndRunsIt() {
        val ran = mutableListOf<Set<String>>()
        gate.onFree += { _, _, w -> ran += w }
        gate.onCondition(a, "AA:01", frame(0x04))
        gate.held(a, WatchBusyGate.LIFELOG)
        gate.held(a, WatchBusyGate.ALARM_CHECK)
        now += 12 * 60_000
        gate.onCondition(a, "AA:01", frame(0x00))
        assertEquals(listOf(setOf(WatchBusyGate.LIFELOG, WatchBusyGate.ALARM_CHECK)), ran)
        assertEquals("Watch free again (0x28 b8 bit 04 clear) after 12 min: waited: the LifeLog read, the watch alarm check; 0 waiting changes sent [$a]", lines.last())
    }

    @Test fun theSetupsOwn0x28AnswerFeedsTheGate() {
        val key = { _: String -> a }
        WatchBusyGateRuntime.onRead(gate, WatchDataTap.Read("answer", frame(0x04), null, code = 0x28, watch = "AA:01"), key)
        assertTrue(gate.measuring(a))
    }

    /** The read at a new link waits until the link counts as connected, not for the next check minutes later. */
    @Test fun aNewLinksReadWaitsForTheLinkToCount() = runTest {
        var linked = false
        val r = async { WatchBusyGateRuntime.whenLinked({ linked }, { true }) }
        advanceTimeBy(1_000)
        assertFalse("still waiting for the link", r.isCompleted)
        linked = true
        advanceTimeBy(300)
        assertTrue("read once it is linked", r.await())
        assertFalse("never linked: no read after the wait", WatchBusyGateRuntime.whenLinked({ false }, { true }))
        assertFalse("free meanwhile: no read", WatchBusyGateRuntime.whenLinked({ true }, { false }))
    }

    /** A link that comes and goes does not count as checks: the gaps stay at 2 min, not 10 min after a few links. */
    @Test fun aFlappingLinkDoesNotMoveTheCheckGaps() {
        val asked = mutableListOf<String>()
        gate.onCheckNow = { w, _ -> asked += w }
        gate.onCondition(a, "AA:01", frame(0x04))
        gate.onCondition(b, "BB:02", frame(0x04))
        repeat(10) { now += 5_000; gate.onLink(a) }
        assertEquals("each link reads only that watch's 0x28", List(10) { a }, asked)
        assertEquals(0, gate.state().getValue(a).checks)
        assertEquals(0, gate.state().getValue(b).checks)
        assertEquals("the first gap is still 2 min", emptyList<Pair<String, String>>(), gate.dueChecks(2 * 60_000L - 1))
        assertEquals(setOf(a to "AA:01", b to "BB:02"), gate.dueChecks(2 * 60_000L).toSet())
        val src = File("src/main/java/io/github/excusemi/pulsesquared/catalog/WatchBusyGateRuntime.kt").readText()
        val checkNow = src.substringAfter("gate.onCheckNow = ").substringBefore("\n")
        assertFalse("the link's read counts no other watch", "dueChecks" in checkNow)
    }

    /**
     * A bit that stays set past the bound (a workout longer than 45 min): its end runs the free hooks with the address
     * (the library's held setup starts from it), the setup is no longer held, and a new link's set 0x28 is not busy.
     */
    @Test fun theSafetyNetEndsTheHoldForTheLibrarysSetup() {
        val freed = mutableListOf<String>()
        gate.onFree += { _, address, _ -> freed += address }
        gate.onCondition(a, "AA:01", frame(0x04))
        assertTrue(gate.heldAt("AA:01"))
        now += WatchBusyGate.MAX_HOLD_MS
        gate.checkBound(a)
        assertEquals(listOf("AA:01"), freed)
        assertFalse(gate.heldAt("AA:01"))
        // Another link later, the bit still set: the setup's first 0x28 gets "not busy" from the app.
        now += 30 * 60_000
        assertFalse(WatchBusyGateRuntime.verdict(gate, "AA:01", frame(0x04)) { a })
        assertFalse(gate.heldAt("AA:01"))
        val src = File("src/main/java/io/github/excusemi/pulsesquared/catalog/WatchBusyGateRuntime.kt").readText()
        assertTrue("the end of a hold reaches the library's setup", "WatchQuiet.holdEnded(address)" in src)
    }
}
