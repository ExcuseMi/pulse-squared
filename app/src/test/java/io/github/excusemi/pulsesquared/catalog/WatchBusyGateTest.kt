package io.github.excusemi.pulsesquared.catalog

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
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
        assertEquals("Watch busy (0x28 b8 bit 04, a measurement, exercise or alert screen): no LifeLog reads, settings reads or writes until it ends; its 0x28 is read again in 2 min [$a]", lines.single())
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

    /** Paired again while its screen was busy: the hold was under the new address's own id, the clear 0x28 came under the old one. */
    @Test fun aHoldFollowsAWatchPairedAgain() {
        gate.onCondition(b, "BB:02", frame(0x04))
        gate.held(b, "the LifeLog read")
        gate.joined(b, a)
        assertTrue("still busy", gate.measuringAt("BB:02"))
        gate.held(a, "auto_light")
        now += 2 * 60_000
        assertEquals(listOf(a to "BB:02"), gate.dueChecks())
        gate.onCondition(a, "BB:02", frame(0x00))
        assertFalse(gate.measuringAt("BB:02"))
        assertFalse(gate.anyHeld())
        assertEquals(listOf(a), released)
        assertTrue(lines.last(), "waited: the LifeLog read, auto_light;" in lines.last())
        gate.joined(b, a)
        assertFalse("nothing to move", gate.anyHeld())
    }

    /** The clear 0x28 came under the id it keeps before the hold moved there: free at once, not at the next check. */
    @Test fun aClearUnderTheKeptIdBeforeTheHoldMovesEndsIt() {
        val free = mutableListOf<Set<String>>()
        gate.onFree += { _, _, waited -> free += waited }
        gate.onCondition(b, "BB:02", frame(0x04))
        gate.held(b, "the LifeLog read")
        now += 60_000
        gate.onCondition(a, "BB:02", frame(0x00))
        gate.joined(b, a)
        assertFalse(gate.anyHeld())
        assertEquals(listOf(a), released)
        assertEquals(listOf(setOf("the LifeLog read")), free)
        // One older than the hold ends nothing, nor does it a hold until the next link.
        gate.onCondition(b, "BB:02", frame(0x04), at = now + 1)
        now += 60_000
        gate.onCondition(b, "BB:02", frame(0x04))
        gate.joined(b, a)
        assertTrue("busy since the clear", gate.measuring(a))
        gate.onCondition(a, "BB:02", frame(0x00))
        gate.busyUntilLink(b, "BB:02")
        now += 60_000
        gate.onCondition(a, "BB:02", frame(0x00))
        gate.joined(b, a)
        assertTrue("until its next link", gate.holds(a))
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
        // Bit 0x01 (the time was changed on the watch) holds nothing.
        WatchBusyGateRuntime.onRead(gate, read("answer", frame(0x01), code = 0x28), key)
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
        assertFalse(WatchBusyGateRuntime.verdict(gate, "AA:01", null, { a }))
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

    /**
     * A LifeLog read's 0x28, read at its setup and passed on at its end, came before a busy notice during the read: it
     * does not end the hold. A clear 0x28 after the notice does.
     */
    @Test fun aClear0x28OlderThanTheBusyNoticeKeepsTheHold() {
        val key = { _: String -> a }
        now = 10_000L
        WatchBusyGateRuntime.onRead(gate, WatchDataTap.Read("answer", frame(0x01), null, code = 0x28, watch = "AA:01", at = 10_000L), key)
        WatchBusyGateRuntime.onRead(gate, WatchDataTap.Read("notice", frame(0x05), null, code = 0x28, watch = "AA:01", at = 11_000L), key)
        assertTrue(gate.measuring(a))
        now = 14_000L
        WatchBusyGateRuntime.onRead(gate, WatchDataTap.Read("condition", frame(0x01), null, watch = "AA:01", at = 10_000L), key)
        assertTrue("the transfer's older 0x28 keeps the hold", gate.measuring(a))
        assertTrue("the library's verdict on it is busy", WatchBusyGateRuntime.verdict(gate, "AA:01", frame(0x01), at = 10_000L, keyOf = key))
        assertTrue(released.isEmpty())
        assertTrue(lines.last(), lines.last().startsWith("Watch busy: an older 0x28 (b8 bit 04 clear, 1000 ms before the newest) ignored"))
        WatchBusyGateRuntime.onRead(gate, WatchDataTap.Read("answer", frame(0x01), null, code = 0x28, watch = "AA:01", at = 14_500L), key)
        assertFalse("a newer clear 0x28 ends it", gate.measuring(a))
        assertEquals(listOf(a), released)
    }

    /** An 0x28 that came at the same time as the newest one is no older: it is taken. */
    @Test fun a0x28AtTheSameTimeAsTheNewestIsTaken() {
        gate.onCondition(a, "AA:01", frame(0x04), at = 5_000L)
        gate.onCondition(a, "AA:01", frame(0x00), at = 5_000L)
        assertFalse(gate.holds(a))
        assertEquals(listOf(a), released)
        gate.onCondition(a, "AA:01", frame(0x04), at = 5_000L)
        assertTrue(gate.measuring(a))
    }

    /**
     * The phone's clock steps back an hour during a hold: the 0x28 times and the safety bound are on the library's
     * monotonic clock, so a clear 0x28 after the step still ends the hold and the bound is 45 min of real time.
     */
    @Test fun aStepBackOfThePhonesClockChangesNothing() {
        var mono = 1_000_000L
        var wallNow = 1_800_000_000_000L
        val saved = org.avmedia.gshockapi.io.WatchQuiet.clock
        org.avmedia.gshockapi.io.WatchQuiet.clock = { mono }
        try {
            val g = WatchBusyGate(log = { lines += it }, wall = { wallNow }).also { it.onRelease = { w, _ -> released += w } }
            val key = { _: String -> a }
            fun read(kind: String, b8: Int) = WatchBusyGateRuntime.onRead(g, WatchDataTap.Read(kind, frame(b8), null, code = 0x28, watch = "AA:01"), key)
            read("notice", 0x05)
            assertTrue(g.measuring(a))
            assertEquals("since, as a wall time for text", wallNow, g.wallAt(g.state().getValue(a).since))
            wallNow -= 3_600_000L
            mono += 60_000L
            read("notice", 0x05)
            mono += 60_000L
            read("answer", 0x01)
            assertFalse("a clear 0x28 after the step ends the hold", g.measuring(a))
            assertEquals(listOf(a), released)
            read("notice", 0x05)
            wallNow -= 3_600_000L
            mono += WatchBusyGate.MAX_HOLD_MS - 1
            assertTrue(g.holds(a))
            mono += 1
            assertFalse("let go after 45 min, the step not counted", g.holds(a))
        } finally {
            org.avmedia.gshockapi.io.WatchQuiet.clock = saved
        }
    }

    /**
     * The tap's 0x28 and the library's verdict at once: a busy 0x28 and an older clear one race. Whichever runs first,
     * the newer busy one wins, so the watch stays held.
     */
    @Test fun anOlderClearRacingANewerBusyNeverEndsTheHold() {
        val g = WatchBusyGate(clock = { 0L })
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            for (i in 1..2_000) {
                g.onCondition(a, "AA:01", frame(0x00), at = 4L * i)
                val start = java.util.concurrent.CountDownLatch(1)
                val busy = pool.submit { start.await(); g.onCondition(a, "AA:01", frame(0x04), at = 4L * i + 2) }
                val older = pool.submit { start.await(); g.onCondition(a, "AA:01", frame(0x00), at = 4L * i + 1) }
                start.countDown()
                busy.get(); older.get()
                assertTrue("round $i: the newer busy 0x28 holds", g.measuring(a))
            }
        } finally {
            pool.shutdownNow()
        }
    }

    /** What follows a release runs outside the gate's lock: it may reach the gate from another thread (the library's setup). */
    @Test fun theReleasesWorkRunsOutsideTheLock() {
        var reached = false
        gate.onRelease = { _, _ ->
            val t = Thread { gate.onCondition(b, "BB:02", frame(0x04), at = 7_000L) }.also { it.start() }
            t.join(5_000)
            reached = !t.isAlive
        }
        gate.onCondition(a, "AA:01", frame(0x04), at = 6_000L)
        gate.onCondition(a, "AA:01", frame(0x00), at = 6_500L)
        assertTrue("another thread reached the gate during the release", reached)
        assertTrue(gate.measuring(b))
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
        assertFalse(WatchBusyGateRuntime.verdict(gate, "AA:01", frame(0x04), { a }))
        assertFalse(gate.heldAt("AA:01"))
        val src = File("src/main/java/io/github/excusemi/pulsesquared/catalog/WatchBusyGateRuntime.kt").readText()
        assertTrue("the end of a hold reaches the library's setup", "WatchQuiet.holdEnded(address)" in src)
    }

    /** The times (s after the bit came) at which a 0x28 is read while it stays set, over [forMs]. */
    private fun checkTimes(forMs: Long): List<Long> {
        val from = now
        val out = mutableListOf<Long>()
        while (now - from < forMs) { now += 1_000; if (gate.dueChecks(now).isNotEmpty()) out += (now - from) / 1_000 }
        return out
    }

    /** 2027-01-01 12:17: the bit came 26 s after a message of ours and was looked at again only after 2 min. */
    @Test fun afterOurMessageTheBitIsLookedAtSoonerThenAtTheNormalGaps() {
        gate.afterMessage = { _, _ -> true }
        gate.onCondition(a, "AA:01", frame(0x04))
        gate.held(a, WatchBusyGate.LIFELOG)
        assertEquals(listOf(5L, 15L, 35L, 75L, 75L + 120, 75L + 120 + 300), checkTimes(600_000))
    }

    @Test fun afterOurMessageWithNothingWaitingTheGapsAreTheNormalOnes() {
        gate.afterMessage = { _, _ -> true }
        gate.onCondition(a, "AA:01", frame(0x04))
        assertEquals(listOf(120L, 420L), checkTimes(600_000))
    }

    @Test fun theAppsOwnWaitingWorkAloneIsNoReason() {
        gate.onCondition(a, "AA:01", frame(0x04))
        gate.held(a, WatchBusyGate.LIFELOG)
        gate.held(a, "watch_face")
        assertEquals(listOf(120L, 420L), checkTimes(600_000))
    }

    @Test fun aPersonsChangeBeginsTheSoonerChecksOncePerHold() = runTest {
        val q = queue()
        gate.personWaits = q::personWaits
        gate.onCondition(a, "AA:01", frame(0x04))
        assertTrue("a routine's change is no reason", q.holdFor(a, face, "time_only"))
        assertEquals(emptyList<Long>(), checkTimes(60_000))
        assertEquals(WriteOutcome.Waiting, q.change(light, true, was = false))
        assertEquals(listOf(5L, 15L, 35L, 75L), checkTimes(100_000))
        assertEquals(WriteOutcome.Waiting, q.change(light, false, was = false))
        assertEquals("a second tap in the same hold begins no second row", emptyList<Long>(), checkTimes(60_000))
        gate.onCondition(a, "AA:01", frame(0x00))
        q.clearFor(a, "auto_light")
        q.clearFor(a, "watch_face")
        gate.onCondition(a, "AA:01", frame(0x04))
        assertEquals(WriteOutcome.Waiting, q.change(light, true, was = false))
        assertEquals("a new hold has its own", listOf(5L, 15L, 35L, 75L), checkTimes(100_000))
    }

    /** A change that waited before the bit came (a write the watch did not take) is a reason at once. */
    @Test fun aPersonsChangeThatWaitsAlreadyBeginsThemToo() {
        gate.personWaits = { it == a }
        gate.onCondition(a, "AA:01", frame(0x04))
        gate.onCondition(b, "BB:02", frame(0x04))
        now += 5_000
        assertEquals("only that watch", listOf(a to "AA:01"), gate.dueChecks(now))
    }

    @Test fun aCancelledChangeEndsTheSoonerChecks() = runTest {
        val q = queue()
        gate.personWaits = q::personWaits
        gate.onCondition(a, "AA:01", frame(0x04))
        q.change(light, true, was = false)
        q.cancel("auto_light")
        assertEquals("the normal gap from then on", listOf(125L), checkTimes(200_000))
    }

    /** The timer of the sooner checks: each at its time, no more after a clear 0x28, none while the link is away. */
    @Test fun theSoonerChecksRunUntilTheWatchIsFreeOrAway() = runTest {
        gate.personWaits = { true }
        val at = mutableListOf<Long>()
        suspend fun run(linked: () -> Boolean, freeAfter: Int) {
            at.clear()
            val from = testScheduler.currentTime
            now = from
            gate.onCondition(a, "AA:01", frame(0x04))
            val tick = backgroundScope.launch { while (true) { now = testScheduler.currentTime; kotlinx.coroutines.delay(1) } }
            WatchBusyGateRuntime.soonChecks(gate, a, linked) { _, address ->
                at += (testScheduler.currentTime - from + 500) / 1_000
                now = testScheduler.currentTime
                if (at.size == freeAfter) gate.onCondition(a, address, frame(0x00))
            }
            tick.cancel()
        }
        run({ true }, freeAfter = 2)
        assertEquals(listOf(5L, 15L), at)
        assertFalse(gate.holds(a))
        run({ false }, freeAfter = 1)
        assertEquals("away: nothing is read", emptyList<Long>(), at)
        // Its next link reads the 0x28 itself and begins the rest again.
        val begun = mutableListOf<String>()
        gate.onSoon = { w, _ -> begun += w }
        gate.onLink(a)
        assertEquals(listOf(a), begun)
        assertEquals(5_000L, gate.soonInMs(a))
    }

    @Test fun aMessageOfOursCountsAMinuteAndHidesNothing() {
        val alerts = OwnAlerts { now }
        assertFalse(alerts.messagedLately("AA:01"))
        alerts.messaged("aa:01")
        now += 60_000
        assertTrue(alerts.messagedLately("AA:01"))
        assertFalse("another watch", alerts.messagedLately("BB:02"))
        assertEquals("the bit still holds", null, alerts.showing("AA:01"))
        now += 1
        assertFalse(alerts.messagedLately("AA:01"))
    }
}
