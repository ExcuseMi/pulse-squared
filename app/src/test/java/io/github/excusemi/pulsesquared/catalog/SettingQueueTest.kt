package io.github.excusemi.pulsesquared.catalog

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchKeys
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The person's watch setting changes wait for the watch while it is away, and go out at the next connection. */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingQueueTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val watch = WatchKeys.of("AA:AA:AA:AA:AA:01")
    private val kv = Mem()
    private var connected = false
    private var busy = false
    private val onWatch = HashMap<String, Any?>()
    private val written = mutableListOf<Pair<String, Any>>()
    private var answer: (String) -> WriteOutcome = { WriteOutcome.Done }
    private val logs = mutableListOf<String>()
    private val refusals = mutableListOf<String>()
    private val light = SettingsCatalog.find("auto_light")!!
    private val goal = SettingsCatalog.find("step_goal")!!

    private fun TestScope.queue() = SettingQueue(
        WaitingStore(WatchStore(kv)),
        read = { list -> list.associate { it.id to onWatch[it.id] } },
        write = { s, v -> written += s.id to v; answer(s.id).also { if (it == WriteOutcome.Done) onWatch[s.id] = v } },
        watch = { watch }, connected = { connected }, busy = { busy }, scope = backgroundScope,
        log = { logs += it }, refused = { refusals += it },
    )

    @Test fun aChangeWhileTheWatchIsAwayWaitsAndSurvivesARestart() = runTest {
        val q = queue()
        assertEquals(WriteOutcome.Waiting, q.change(light, true, was = false))
        assertEquals(emptyList<Pair<String, Any>>(), written)
        assertEquals(true, q.of()["auto_light"]?.value)
        // A new app start reads it back from the per-watch store.
        assertEquals(mapOf("auto_light" to Waiting(true, false)), queue().of())
        assertTrue(logs.single().contains("auto_light waits for the watch"))
    }

    @Test fun theLastValueWinsAndIsWrittenAtTheNextConnection() = runTest {
        val q = queue()
        onWatch["step_goal"] = 8000
        q.change(goal, 9000, was = 8000)
        q.change(goal, 10000, was = 9000)
        connected = true
        q.send()
        assertEquals(listOf("step_goal" to 10000), written)
        assertEquals(emptyMap<String, Waiting>(), q.of())
        assertEquals(emptyMap<String, Waiting>(), queue().of())
        assertTrue(logs.any { it.startsWith("Settings: step_goal written after waiting") })
    }

    @Test fun aLinkFailureKeepsItForTheNextConnection() = runTest {
        val q = queue()
        q.change(light, true, was = false)
        connected = true
        answer = { WriteOutcome.Failed(SettingReasons.NO_ANSWER_UNCHANGED) }
        q.send()
        assertEquals(true, q.of()["auto_light"]?.value)
        assertTrue(logs.any { it.contains("kept, tried again within 1 min while the link stays up, else at the next connection") })
        answer = { WriteOutcome.Done }
        q.send()
        assertEquals(emptyMap<String, Waiting>(), q.of())
    }

    @Test fun aLinkFailureOfAWriteWhileConnectedWaitsToo() = runTest {
        val q = queue()
        connected = true
        answer = { WriteOutcome.Failed(SettingReasons.WRITE_FAILED) }
        assertEquals(WriteOutcome.Waiting, q.change(light, true, was = false))
        assertEquals(true, q.of()["auto_light"]?.value)
    }

    @Test fun aRefusalIsNeverKeptAndAtTheConnectionItIsDroppedAndSaid() = runTest {
        val q = queue()
        connected = true
        answer = { WriteOutcome.Failed(SettingReasons.NOT_TAKEN) }
        assertEquals(WriteOutcome.Failed(SettingReasons.NOT_TAKEN), q.change(light, true, was = false))
        assertEquals(emptyMap<String, Waiting>(), q.of())
        connected = false
        q.change(light, true, was = false)
        connected = true
        answer = { WriteOutcome.Failed(SettingReasons.NOT_KEPT) }
        q.send()
        assertEquals(emptyMap<String, Waiting>(), q.of())
        assertEquals(1, refusals.size)
        assertTrue(refusals.single().contains("auto_light"))
    }

    @Test fun cancelLeavesTheWatchsValue() = runTest {
        val q = queue()
        q.change(light, true, was = false)
        q.cancel("auto_light")
        assertEquals(emptyMap<String, Waiting>(), queue().of())
        connected = true
        q.send()
        assertEquals(emptyList<Pair<String, Any>>(), written)
    }

    @Test fun aValueTheWatchAlreadyHasIsClearedWithoutAWrite() = runTest {
        val q = queue()
        q.change(light, true, was = false)
        onWatch["auto_light"] = true
        connected = true
        q.send()
        assertEquals(emptyList<Pair<String, Any>>(), written)
        assertEquals(emptyMap<String, Waiting>(), q.of())
    }

    @Test fun aChangeOnTheWatchMeanwhileLosesToTheWaitingOne() = runTest {
        val q = queue()
        q.change(goal, 9000, was = 8000)
        onWatch["step_goal"] = 7000
        connected = true
        q.send()
        assertEquals(listOf("step_goal" to 9000), written)
        assertTrue(logs.any { it.contains("changed on the watch meanwhile") })
    }

    @Test fun duringATransferItWaitsAndGoesOutWhenTheTransferEnds() = runTest {
        val q = queue()
        connected = true
        busy = true
        assertEquals(WriteOutcome.Waiting, q.change(light, true, was = false))
        runCurrent()
        assertEquals(emptyList<Pair<String, Any>>(), written)
        busy = false
        advanceTimeBy(SettingQueue.STEP_MS + 1)
        runCurrent()
        assertEquals(listOf("auto_light" to true), written)
        assertEquals(emptyMap<String, Waiting>(), q.of())
    }

    @Test fun aPhoneSettingNeverWaits() = runTest {
        val q = queue()
        val phone = SettingsCatalog.find("phone_adjustment_notify")!!
        assertEquals(WriteOutcome.Done, q.change(phone, true, was = false))
        assertEquals(listOf("phone_adjustment_notify" to true), written)
        assertTrue(SettingsCatalog.globalRules(phone).isNotEmpty())
        assertTrue(SettingsCatalog.globalRules(light).isEmpty())
    }

    @Test fun aWaitingValueIsHeldAtNightAndGoesAfterTheNightRead() = runTest {
        var night: String? = "the night window"
        val modes = mutableListOf<Any>()
        val q = SettingQueue(
            WaitingStore(WatchStore(kv)), read = { emptyMap() }, write = { _, _ -> WriteOutcome.Done },
            watch = { watch }, connected = { connected }, busy = { busy }, scope = backgroundScope,
            log = { logs += it }, refused = { refusals += it }, night = { _, _ -> night },
        )
        q.register("watch_modes", SettingQueue.Value { v -> modes += v; WriteOutcome.Done })
        assertEquals(WriteOutcome.Waiting, q.changeValue("watch_modes", "00,01", was = null))
        // The reconnect inside the quiet night: held, one line however often it reconnects.
        connected = true
        q.send()
        q.send()
        assertEquals(emptyList<Any>(), modes)
        assertEquals(1, logs.count { it.startsWith("Settings: held for the quiet night: watch_modes") })
        assertTrue(logs.none { it.contains("written after waiting") })
        night = null
        q.send()
        assertEquals(listOf<Any>("00,01"), modes)
        assertTrue(logs.toString(), logs.any { it.startsWith("Settings: watch_modes written after the night read") })
    }

    @Test fun remoteHelpsChangeAtNightIsHeldNotWritten() = runTest {
        var night: String? = "the night window"
        val q = SettingQueue(
            WaitingStore(WatchStore(kv)), read = { list -> list.associate { it.id to onWatch[it.id] } },
            write = { s, v -> written += s.id to v; WriteOutcome.Done },
            watch = { watch }, connected = { true }, busy = { false }, scope = backgroundScope,
            log = { logs += it }, refused = { refusals += it }, night = { _, _ -> night },
        )
        assertEquals("the night window", q.holdForNight(goal, 9000))
        assertEquals(emptyList<Pair<String, Any>>(), written)
        assertEquals(Waiting(9000), q.of()["step_goal"])
        assertTrue(logs.single().startsWith("Settings: held for the quiet night: step_goal"))
        night = null
        // Not held by day: written now as before.
        assertEquals(null, q.holdForNight(goal, 9500))
        q.send()
        assertEquals(listOf("step_goal" to 9000), written)
    }

    /**
     * 23:10 the person turns auto light on during a LifeLog read (the watch busy for about 20 s): it goes once the read
     * is over, as the same tap without a transfer would have; before, it was held until the night was read.
     */
    @Test fun thePersonsChangeAtNightKeptForATransferGoesWhenTheWatchIsFree() = runTest {
        val night: String? = "the night window"
        val q = SettingQueue(
            WaitingStore(WatchStore(kv)), read = { list -> list.associate { it.id to onWatch[it.id] } },
            write = { s, v -> written += s.id to v; WriteOutcome.Done },
            watch = { watch }, connected = { connected }, busy = { busy }, scope = backgroundScope,
            log = { logs += it }, refused = { refusals += it }, night = { _, _ -> night },
        )
        connected = true
        busy = true
        assertEquals(WriteOutcome.Waiting, q.change(light, true, was = false))
        assertEquals(true, WaitingStore(WatchStore(kv)).load(watch)["auto_light"]?.atNight)
        busy = false
        q.send()
        assertEquals(listOf("auto_light" to true), written)
        assertTrue(logs.toString(), logs.none { it.startsWith("Settings: held for the quiet night") })
        // Made while the watch was away: still held for the night's read.
        connected = false
        q.change(goal, 9000, was = 8000)
        connected = true
        q.send()
        assertEquals(listOf("auto_light" to true), written)
        assertEquals(1, logs.count { it.startsWith("Settings: held for the quiet night: step_goal") })
    }

    /** App settings > Units at night: the watch's length unit (0x13) is held as the person's change, written after the read. */
    @Test fun theUnitsChangeAtNightWaitsForTheNightReadAndGoesThen() = runTest {
        var night: String? = "the night window"
        val unit = SettingsCatalog.find("length_unit")!!
        val q = SettingQueue(
            WaitingStore(WatchStore(kv)), read = { list -> list.associate { it.id to onWatch[it.id] } },
            write = { s, v -> written += s.id to v; WriteOutcome.Done },
            watch = { watch }, connected = { true }, busy = { false }, scope = backgroundScope,
            log = { logs += it }, refused = { refusals += it }, night = { _, _ -> night },
        )
        val out = io.github.excusemi.pulsesquared.ui.settings.WatchUnits.writeTo(true, onWatchNow = "km",
            holdForNight = { v -> q.holdForNight(unit, v) }, writeNow = { error("not written at night") })
        assertEquals(io.github.excusemi.pulsesquared.ui.settings.WatchUnits.Result.HELD, out)
        assertEquals(emptyList<Pair<String, Any>>(), written)
        night = null
        q.send()
        assertEquals(listOf("length_unit" to "miles"), written)
        assertTrue(logs.toString(), logs.any { it.startsWith("Settings: length_unit written after the night read") })
    }

    @Test fun theStoredFormKeepsTheTypes() {
        val all = mapOf("a" to Waiting(true, false), "b" to Waiting(9000, 8000), "c" to Waiting("custom"), "d" to Waiting(1, atNight = true))
        assertEquals(all, WaitingStore.decode(WaitingStore.encode(all)))
    }

    @Test fun anAutomaticWaitingChangeIsDroppedAtNightThePersonsWaitsForTheNightRead() = runTest {
        var night: String? = "the night window"
        val q = SettingQueue(
            WaitingStore(WatchStore(kv)),
            read = { list -> list.associate { it.id to onWatch[it.id] } },
            write = { s, v -> written += s.id to v; WriteOutcome.Done },
            watch = { watch }, connected = { connected }, busy = { busy }, scope = backgroundScope,
            log = { logs += it }, refused = { refusals += it }, night = { _, _ -> night },
        )
        val lines = mutableListOf<String>()
        NightRefusals.clear()
        NightRefusals.log = { lines += it }
        try {
            assertTrue(q.keepFor(watch, light, true, auto = true))
            q.change(goal, 9000, was = 8000)
            // Kept with whose it is, also across a restart.
            assertEquals(Waiting(true, null, auto = true), WaitingStore(WatchStore(kv)).load(watch)["auto_light"])
            connected = true
            q.send()
            // The app's is dropped, never written later; the person's waits for the night read, nothing is read meanwhile.
            assertEquals(emptyList<Pair<String, Any>>(), written)
            assertEquals(mapOf("step_goal" to Waiting(9000, 8000)), q.of())
            assertEquals(1, lines.count { it.startsWith("Night guard: auto_light not written, the night window") })
            q.send()
            assertEquals(1, logs.count { it.startsWith("Settings: held for the quiet night: step_goal") })
            night = null
            q.send()
            assertEquals(listOf("step_goal" to 9000), written)
            assertEquals(emptyMap<String, Waiting>(), q.of())
            assertTrue(logs.toString(), logs.any { it.startsWith("Settings: step_goal written after the night read") })
        } finally {
            NightRefusals.clear()
            NightRefusals.log = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }
        }
    }

    @Test fun aHeldChangeNeverUndoesANewerWriteMadeWhileItWaited() = runTest {
        // 12-21: auto light off held for the night; at the night's end a routine writes on while the held change waits.
        SettingWrites.clearWritten()
        val q = queue()
        onWatch["auto_light"] = true
        q.change(light, false, was = true)
        connected = true
        val routine = kotlinx.coroutines.CompletableDeferred<Unit>()
        // The routine's write of the same packet runs: the queue waits for it.
        val writing = launch { SettingWrites.during(setOf("auto_light")) { routine.await() } }
        runCurrent()
        val sending = launch { q.send() }
        runCurrent()
        onWatch["auto_light"] = true
        SettingWrites.wrote(watch, "auto_light")
        routine.complete(Unit)
        writing.join()
        advanceTimeBy(1_000)
        sending.join()
        // The held value is not written after the newer one: the watch keeps the routine's.
        assertEquals(emptyList<Pair<String, Any>>(), written)
        assertEquals(true, onWatch["auto_light"])
        assertEquals(emptyMap<String, Waiting>(), q.of())
        assertTrue(logs.any { it.contains("auto_light waiting change dropped, a newer write of it went out first") })
        SettingWrites.clearWritten()
    }

    @Test fun aHeldChangeWithNoNewerWriteStillGoesOut() = runTest {
        SettingWrites.clearWritten()
        val q = queue()
        onWatch["auto_light"] = true
        SettingWrites.wrote(watch, "auto_light")
        // Kept after that write: it is the newer one.
        q.change(light, false, was = true)
        connected = true
        q.send()
        assertEquals(listOf("auto_light" to false), written)
        SettingWrites.clearWritten()
    }

    /** The link can stay up for hours: a write it let down is tried again on it, a few times. */
    @Test fun aLinkFailureIsTriedAgainOnTheSameLinkWithALimit() = runTest {
        val q = queue()
        connected = true
        answer = { WriteOutcome.Failed(SettingReasons.NO_ANSWER_UNCHANGED) }
        q.change(light, true, was = false)
        assertEquals(1, written.size)
        for ((i, wait) in SettingQueue.AGAIN_MS.withIndex()) {
            advanceTimeBy(wait - 1)
            runCurrent()
            assertEquals("not before its time", i + 1, written.size)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(i + 2, written.size)
        }
        advanceTimeBy(24 * 3_600_000L)
        runCurrent()
        assertEquals("each line says when the next one comes", listOf("within 1 min", "within 5 min", "within 15 min", "or the end of the quiet night"),
            logs.filter { "not written (" in it }.map { l -> listOf("within 1 min", "within 5 min", "within 15 min", "or the end of the quiet night").single { it in l } })
        assertEquals("then no more", 1 + SettingQueue.AGAIN_MS.size, written.size)
        assertEquals(true, q.of()["auto_light"]?.value)
        answer = { WriteOutcome.Done }
        q.send()
        assertEquals(emptyMap<String, Waiting>(), q.of())
    }

    @Test fun theNextTryOnTheSameLinkWritesIt() = runTest {
        val q = queue()
        connected = true
        answer = { WriteOutcome.Failed(SettingReasons.WRITE_FAILED) }
        q.change(light, true, was = false)
        answer = { WriteOutcome.Done }
        advanceTimeBy(SettingQueue.AGAIN_MS[0] + 1)
        runCurrent()
        assertEquals(true, onWatch["auto_light"])
        assertEquals(emptyMap<String, Waiting>(), q.of())
        advanceTimeBy(24 * 3_600_000L)
        assertEquals(2, written.size)
    }

    /** The night's end and a busy watch's release start a health read too: what the send finds busy goes after it. */
    @Test fun aSendThatFindsATransferGoesOutAfterIt() = runTest {
        val q = queue()
        q.change(light, true, was = false)
        connected = true
        busy = true
        q.send()
        assertEquals(emptyList<Pair<String, Any>>(), written)
        advanceTimeBy(SettingQueue.AGAIN_MS[0] + 1)
        busy = false
        advanceTimeBy(SettingQueue.STEP_MS + 1)
        runCurrent()
        assertEquals(listOf("auto_light" to true), written)
    }

    @Test fun aChangeThatFailsInTheLastWaitOfAnOlderRunGetsAllItsTries() = runTest {
        val q = queue()
        connected = true
        answer = { WriteOutcome.Failed(SettingReasons.WRITE_FAILED) }
        q.change(light, true, was = false)
        advanceTimeBy(SettingQueue.AGAIN_MS[0] + SettingQueue.AGAIN_MS[1] + 1)
        runCurrent()
        assertEquals("the older run waits for its last try", 3, written.size)
        q.change(goal, 9000, was = 8000)
        assertTrue(logs.last { "step_goal" in it }.contains("within 1 min"))
        fun tries() = written.count { it.first == "step_goal" }
        for ((i, wait) in SettingQueue.AGAIN_MS.withIndex()) {
            assertEquals(i + 1, tries())
            advanceTimeBy(wait)
            runCurrent()
            assertEquals(i + 2, tries())
        }
        advanceTimeBy(24 * 3_600_000L)
        runCurrent()
        assertEquals("then no more", 1 + SettingQueue.AGAIN_MS.size, tries())
    }
}
