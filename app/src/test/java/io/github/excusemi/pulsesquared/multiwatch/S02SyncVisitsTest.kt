package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.catalog.SettingQueue
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WaitingStore
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G2
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Kind
import io.github.excusemi.pulsesquared.session.BackgroundConnection
import io.github.excusemi.pulsesquared.session.ConnectionCause
import io.github.excusemi.pulsesquared.session.LinkKeeper
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.WatchRoles
import io.github.excusemi.pulsesquared.session.currentConnectionCause
import io.github.excusemi.pulsesquared.sync.SyncVisitRunner
import io.github.excusemi.pulsesquared.sync.SyncVisits
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withTimeout
import org.avmedia.gshockapi.io.TransferGate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Section 2 of the matrix: a GMW's sync visits beside an always-connected GBX-H5600. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class S02SyncVisitsTest {
    private lateinit var w: TwoWatches
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() { w = TwoWatches(H1, G1, G2) }

    @After fun tearDown() {
        TransferGate.active = { false }
        BackgroundConnection.active = false
        w.close()
    }

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    @Test fun v1_gsCommandsGoAtOnceItsTransferWaitsForHsAndTheLogNamesBoth() = runBlocking {
        TransferGate.active = { true }
        w.connect(H1.address)
        w.connect(G1.address)
        val hEnd = CompletableDeferred<Unit>()
        val order = java.util.concurrent.CopyOnWriteArrayList<String>()
        val h = w.link(H1.address).transfer("LifeLog", 60_000) { order += "H starts"; hEnd.await(); order += "H ends" }
        withTimeout(5_000) { while (order.isEmpty()) delay(5) }
        // A command of G goes out at once, while H's transfer runs (its 0x28 read; its battery is a status transfer).
        val temperature = withTimeout(5_000) { w.link(G1.address).api.getWatchTemperature() }
        assertEquals(0x19, temperature)
        assertTrue(w.recorder.of(Kind.WRITE).any { it.watch == "G1" })
        // G's long read waits at the gate.
        val g = w.link(G1.address).transfer("LifeLog", 60_000) { order += "G starts" }
        delay(200)
        assertEquals(listOf("H starts"), order)
        hEnd.complete(Unit)
        h.await()
        g.await()
        assertEquals(listOf("H starts", "H ends", "G starts"), order)
        val gate = w.recorder.of(Kind.LOG).map { it.what }.filter { "Transfer gate" in it }
        // Each watch by its name, never by its address (emu479).
        assertTrue(gate.toString(), gate.any { "waits for" in it && "GMW-B5000" in it && "GBX-H5600" in it })
        assertTrue(gate.toString(), gate.none { G1.address in it || H1.address in it })
    }

    @Test fun v2_aVisitThatHangsEndsAtItsLimitLetsGoAndLeavesH() {
        val scope = TestScope(StandardTestDispatcher())
        val sh = w.connect(H1.address)
        w.connect(G1.address)
        val log = mutableListOf<String>()
        val visit = scope.async {
            SyncVisits.run(G1.address, "GMW-B5000", steps(G1.address, health = { w.repository.onWatch(G1.address) { awaitCancellation() } ?: "no link" }), { log += it })
        }
        scope.advanceTimeBy(SyncVisits.VISIT_LIMIT_MS + 1)
        scope.runCurrent()
        assertEquals("timed out after 4 min", visit.getCompleted())
        assertEquals(listOf("G1"), w.recorder.of(Kind.LET_GO).map { it.watch })
        assertTrue(sh.isActive)
        assertTrue(log.last(), log.last().startsWith("Sync visit: GMW-B5000 "))
    }

    @Test fun v3_aSyncWatchStuckConnectingIsLetGoAndMayTryAgain() {
        val scope = TestScope(StandardTestDispatcher())
        SyncVisitRunner(context, w.repository, w.sessions, scope.backgroundScope).start()
        scope.runCurrent()
        val stuck = w.sessions.onConnecting(w.device(G1.address), G1.address)
        scope.runCurrent()
        scope.advanceTimeBy(60_000 + SyncVisits.VISIT_LIMIT_MS + 1_000)
        scope.runCurrent()
        assertFalse("a session stuck connecting ends", stuck.isActive)
        assertTrue("its link is let go", LinkKeeper.intendedRecently(G1.address))
        assertTrue("it may visit again", SyncVisits.due(G1.address, w.clock.now()))
        assertTrue(w.recorder.of(Kind.LOG).any { "still connecting" in it.what && it.watch == "G1" })
    }

    @Test fun v4_aWriteThatFailsMidWayIsKeptForGAndSentAtItsNextVisitAndARefusalIsDropped() = runBlocking {
        val kv = Mem()
        val gKey = WatchIds.of(G1.address)
        val hKey = WatchIds.of(H1.address)
        var target = G1.address
        var refuse = false
        val light = SettingsCatalog.find("auto_light")!!
        val queue = SettingQueue(
            WaitingStore(WatchStore(kv)), read = { emptyMap() },
            write = { _, _ ->
                if (refuse) WriteOutcome.Failed(SettingReasons.NOT_KEPT)
                else w.repository.onWatch(target) {
                    val out = w.link(target).command(org.avmedia.gshockapi.ble.GetSetMode.SET, byteArrayOf(0x13, 0x01)).await()
                    if ((out as? org.avmedia.gshockapi.link.JobOutcome.Done)?.value?.ok == true) WriteOutcome.Done else WriteOutcome.Failed(SettingReasons.WRITE_FAILED)
                } ?: WriteOutcome.Failed(SettingReasons.WRITE_FAILED)
            },
            watch = { gKey }, connected = { w.isConnectedTo(target) }, busy = { false }, scope = this, log = {}, refused = {},
        )
        w.connect(H1.address)
        assertEquals(WriteOutcome.Waiting, queue.change(light, true, was = false))
        // G's visit: its write drops mid-way.
        w.connect(G1.address)
        w.gatt(G1.address).dropAtWrite = 1
        withTimeout(10_000) { queue.sendTo(gKey) { w.isConnectedTo(G1.address) } }
        assertEquals("kept after a link failure", true, queue.of(gKey)["auto_light"]?.value)
        assertTrue("H's queue untouched", queue.of(hKey).isEmpty())
        // Its next visit sends it, on G only.
        w.connect(G1.address)
        withTimeout(10_000) { queue.sendTo(gKey) { w.isConnectedTo(G1.address) } }
        assertTrue(queue.of(gKey).isEmpty())
        assertTrue(w.recorder.of(Kind.WRITE).none { it.watch == "H1" })
        // A refusal is never kept.
        w.drop(G1.address)
        queue.change(light, false, was = true).also { assertEquals(WriteOutcome.Waiting, it) }
        refuse = true
        w.connect(G1.address)
        withTimeout(10_000) { queue.sendTo(gKey) { w.isConnectedTo(G1.address) } }
        assertTrue(queue.of(gKey).isEmpty())
    }

    @Test fun v5_twoGsVisitingAtOnceEachHasItsStepsItsLastSyncItsLogAndOneTransferAtATime() = runBlocking {
        TransferGate.active = { true }
        w.connect(G1.address)
        w.connect(G2.address)
        val now = AtomicInteger()
        val most = AtomicInteger()
        val log = java.util.concurrent.CopyOnWriteArrayList<String>()
        val lets = java.util.concurrent.CopyOnWriteArrayList<String>()
        fun visit(a: String) = async {
            SyncVisits.run(a, a, steps(a, health = {
                w.repository.onWatch(a) {
                    w.link(a).transfer("LifeLog", 60_000) { most.updateAndGet { m -> maxOf(m, now.incrementAndGet()) }; delay(100); now.decrementAndGet() }.await()
                    "read on $a"
                } ?: "no link"
            }, release = { lets += a }), { log += it }, now = w.clock::now)
        }
        val v1 = visit(G1.address)
        val v2 = visit(G2.address)
        assertEquals("done", v1.await())
        assertEquals("done", v2.await())
        assertEquals("one transfer at a time", 1, most.get())
        assertEquals(setOf(G1.address, G2.address), lets.toSet())
        for (a in listOf(G1.address, G2.address)) {
            assertTrue(log.any { "health read: read on $a" in it })
            assertTrue(SyncVisits.lastVisit(a) != null)
        }
    }

    @Test fun v6_aVisitWhileGIsOpenedReadsOnceAndStillLetsGo() = runBlocking {
        w.withActionRunner()
        SyncVisitRunner(context, w.repository, w.sessions).start()
        w.connect(H1.address)
        OpenedWatch.open(G1.address)
        w.connect(G1.address)
        runCatching { withTimeout(30_000) { while (w.recorder.of(Kind.LET_GO).none { it.watch == "G1" }) delay(20) } }
            .onFailure { throw AssertionError("no let-go: " + w.recorder.all.joinToString("\n")) }
        val reads = w.recorder.of(Kind.WRITE).count { it.watch == "G1" && it.what.startsWith("w 28") }
        assertEquals("one battery read for the visit, none from the session work", 1, reads)
        assertTrue("no connection actions on a visit", w.recorder.of(Kind.ACTION).none { it.watch == "G1" })
        assertTrue(w.sessions.sessions.value.getValue(H1.address).isActive)
    }

    @Test fun v7_aVisitNeverMakesHABackgroundReadNorDropsItsHolderAndABlankAddressIsNotAlwaysConnected() = runBlocking {
        val sh = w.connect(H1.address)
        LinkKeeper.markUpForTest(H1.address)
        LinkKeeper.markUpForTest(G1.address)
        BackgroundConnection.during(true, G1.address) {
            assertEquals(ConnectionCause.USER, currentConnectionCause(watch = H1.address) { false })
            w.connect(G1.address)
        }
        assertTrue(sh.state.value.phase is SessionPhase.Ready)
        assertEquals(ConnectionCause.USER, sh.state.value.cause)
        w.sessions.letGo(G1.address, "sync visit done")
        assertEquals("H's holder stays", H1.address, LinkKeeper.otherHeld(G1.address))
        // A G session whose reported address is still blank: its map key still says it visits.
        val blank = w.sessions.onConnecting(null, G2.address)
        assertEquals(G2.address, w.sessions.addressOfSession(blank))
        assertTrue(WatchRoles.isSync(w.sessions.addressOfSession(blank)!!))
    }

    @Test fun v8_theGapBetweenVisitsIsEachWatchsOwn() = runBlocking {
        SyncVisits.run(G1.address, "G1", steps(G1.address), {}, now = w.clock::now)
        assertFalse(SyncVisits.due(G1.address, w.clock.now() + SyncVisits.FLICKER_MS - 1))
        assertTrue("G2 is due whatever G1 did", SyncVisits.due(G2.address, w.clock.now() + 1_000))
        assertTrue(SyncVisits.due(G1.address, w.clock.now() + SyncVisits.FLICKER_MS))
    }

    private fun steps(
        address: String,
        health: suspend () -> String = { "none" },
        release: (String) -> Unit = { w.sessions.letGo(address, it) },
    ) = object : SyncVisits.Steps {
        override suspend fun health(): String = health()
        override suspend fun settings(): String = "nothing waiting"
        override fun letGo(reason: String) = release(reason)
        override fun connected(): Boolean = true
    }
}
