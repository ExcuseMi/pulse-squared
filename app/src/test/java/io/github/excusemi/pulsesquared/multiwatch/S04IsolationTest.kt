package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.catalog.SettingQueue
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WaitingStore
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H2
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Kind
import io.github.excusemi.pulsesquared.session.LinkDropCause
import io.github.excusemi.pulsesquared.session.LinkKeeper
import io.github.excusemi.pulsesquared.session.LinkState
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Section 4 of the matrix: whatever happens to B leaves A as it was, and every line names its watch. */
@RunWith(RobolectricTestRunner::class)
class S04IsolationTest {
    private lateinit var w: TwoWatches
    private val a = H1.address
    private val b = H2.address
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() { w = TwoWatches(H1, H2) }

    @After fun tearDown() = w.close()

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    @Test fun i1_bsErrorDropFailedWriteAndTimeOutLeaveAAsItWas() = runBlocking {
        val sa = w.connect(a)
        w.connect(b)
        val kv = Mem()
        val queue = SettingQueue(WaitingStore(WatchStore(kv)), read = { emptyMap() }, write = { _, _ -> WriteOutcome.Done },
            watch = { WatchIds.of(a) }, connected = { false }, busy = { false }, scope = this, log = {}, refused = {})
        queue.change(SettingsCatalog.find("auto_light")!!, true, was = false)
        LinkKeeper.markUpForTest(a)
        LinkKeeper.markUpForTest(b)
        val before = sa.state.value
        fun assertAUnchanged(after: String) {
            assertSame(after, sa, w.sessions.sessions.value[a])
            assertEquals(after, before.phase, sa.state.value.phase)
            assertEquals(after, LinkState.UP, sa.state.value.link)
            assertEquals(after, true, queue.of(WatchIds.of(a))["auto_light"]?.value)
            assertTrue(after, a in PerWatch.live())
            assertEquals("$after: A's holder", a, LinkKeeper.otherHeld(b))
            assertTrue(after, w.recorder.of(Kind.LET_GO).none { it.watch == "H1" })
        }
        w.error(b); assertAUnchanged("error"); w.connect(b)
        w.drop(b); assertAUnchanged("drop"); w.connect(b)
        w.gatt(b).dropAtWrite = 1
        runCatching { w.repository.onWatch(b) { withTimeout(3_000) { w.repository.getBatteryLevel() } } }
        assertAUnchanged("failed write"); w.connect(b)
        w.forgetCaches()
        w.gatt(b).answers = emptyMap(); w.gatt(b).echoReads = false
        val timedOut = runCatching { w.repository.onWatch(b) { withTimeout(1_000) { w.repository.getBatteryLevel() } } }
        assertTrue(timedOut.isFailure)
        assertAUnchanged("time-out")
    }

    @Test fun i2_everySettingQueueLineNamesItsWatch() = runBlocking {
        val kv = Mem()
        val logs = mutableListOf<String>()
        val key = WatchIds.of(b)
        val queue = SettingQueue(WaitingStore(WatchStore(kv)), read = { emptyMap() }, write = { _, _ -> WriteOutcome.Done },
            watch = { key }, connected = { false }, busy = { false }, scope = this, log = { logs += it }, refused = { logs += it })
        queue.register("alarms", SettingQueue.Value { WriteOutcome.Done })
        queue.change(SettingsCatalog.find("auto_light")!!, true, was = false)
        queue.changeValue("alarms", "[]", was = null)
        queue.sendTo(key) { true }
        assertTrue(logs.isNotEmpty())
        assertEquals("lines without their watch: $logs", emptyList<String>(), logs.filter { key !in it && b !in it })
    }

    @Test fun i2_theSmartAlarmAndSyncLinesNameTheirWatch() {
        val alarm = File("src/main/java/io/github/excusemi/pulsesquared/smartalarm/SmartAlarmRunner.kt").readText()
        val lines = Regex("""AppLog\.(?:log|failure)\(LogSource\.App, "Wake-up alarms([^"]*)""").findAll(alarm).map { it.groupValues[1] }.toList()
        assertTrue(lines.isNotEmpty())
        assertEquals(emptyList<String>(), lines.filter { !it.startsWith("\${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(") })
        val sync = File("src/main/java/io/github/excusemi/pulsesquared/session/SyncLog.kt").readText()
        assertTrue("each sync line can name its watch", "watch: String?" in sync)
    }

    @Test fun i4_aDropIsExcusedOnlyByThatWatchsOwnTransferEnd() {
        // The library keeps each link's transfer end and disconnect apart (DisconnectReason.Watch, per link); the
        // app must ask the record of the watch that dropped. Its single-watch record is never updated while every
        // watch has a link of its own, so asking it counted each H5600 hang-up after its LifeLog as a real drop.
        val keeper = File("src/main/java/io/github/excusemi/pulsesquared/session/LinkKeeper.kt").readText()
        val dropped = keeper.substringAfter("fun onDropped(").substringBefore("\n    }\n")
        assertTrue(dropped, "DisconnectReason.endedAfterTransfer(a, clock())" in dropped)
        assertTrue("never the single-watch record", "DisconnectReason.endedAfterTransfer(clock())" !in dropped)
        // The per-watch records themselves are apart: A's transfer end is never B's.
        val ra = org.avmedia.gshockapi.ble.DisconnectReason.Watch()
        val rb = org.avmedia.gshockapi.ble.DisconnectReason.Watch()
        ra.onTransferEnded(w.clock.now() - 1_000)
        rb.onDisconnect(19, w.clock.now(), null, null, null)
        assertFalse(rb.endedAfterTransfer(w.clock.now()))
        // Each watch's outages and drops are by its key.
        val src = File("src/main/java/io/github/excusemi/pulsesquared/session/LinkKeeper.kt").readText()
        assertTrue("LinkOutages.up(context, clock(), io.github.excusemi.pulsesquared.watch.WatchIds.of(a))" in src)
    }

    @Test fun i5_sameModelNeverSharesRawSettingsFactsOrLastSeen() {
        val kv = Mem()
        val store = WatchStore(kv)
        store.put(WatchIds.of(a), "raw.0x13", "01")
        assertNull(store.get(WatchIds.of(b), "raw.0x13"))
        val seen = io.github.excusemi.pulsesquared.watch.LastSeenStore(store)
        seen.add(WatchIds.of(a), io.github.excusemi.pulsesquared.watch.LastSeenPoint(1_000L))
        assertNull(seen.last(WatchIds.of(b)))
        assertEquals(1_000L, seen.last(WatchIds.of(a))?.atMs)
    }
}
