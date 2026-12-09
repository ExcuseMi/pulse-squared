package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.conditions.RuleRunner
import io.github.excusemi.pulsesquared.conditions.RuleState
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenStore
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H2
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Kind
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.io.TransferGate
import org.avmedia.gshockapi.model.StepCounterData
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Sections 7 (rules and ownership) and 8 (health) of the matrix. */
class S07RulesAndHealthTest {
    private lateinit var w: TwoWatches

    @Before fun setUp() {
        w = TwoWatches(H1, H2, G1)
        H5600Session.onStored = null
        H5600Session.onDownloaded = null
        H5600Session.dayMerger = { it }
        H5600Session.dayMergerOf = null
    }

    @After fun tearDown() {
        TransferGate.active = { false }
        H5600Session.watch = { io.github.excusemi.pulsesquared.watch.CurrentWatch.key() }
        w.close()
    }

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private fun data(steps: Int) = StepCounterData(timestamp = LocalDateTime.now(), hourlySteps = emptyList(), dailyHistory = emptyList(), currentDaySteps = steps)

    @Test fun o1_o2_eachWatchsRuleStateHoldAndOwnerAreItsOwn() {
        val store = WhenStore(WatchStore(Mem()))
        val f = WhenFeature.STEP_REMINDER
        val a = H1.key
        val b = H2.key
        store.saveChoice(a, f, WhenChoice(on = true, preset = null))
        // A's rule switches; a manual hold on A, a dwell on B: each in its own state.
        store.saveState(a, f, RuleState(value = true, switchedAt = 1_000L))
        val held = RuleRunner.manual(store.state(a, f), v = false, waiting = null, now = 2_000L)!!
        store.saveState(a, f, held)
        store.saveState(b, f, RuleState(value = false, switchedAt = 1_500L, waitUntil = 9_000L))
        assertTrue(store.state(a, f).hold != null)
        assertNull("B has no hold of A's", store.state(b, f).hold)
        assertEquals(9_000L, store.state(b, f).waitUntil)
        assertNull("A waits for no dwell of B's", store.state(a, f).waitUntil)
        // B stays the person's: A's rule owns only A.
        assertEquals(io.github.excusemi.pulsesquared.conditions.Owner.RULE, RuleRunner.owner(store.choice(a, f).on, emptyList()))
        assertEquals(io.github.excusemi.pulsesquared.conditions.Owner.MANUAL, RuleRunner.owner(store.choice(b, f).on, emptyList()))
        assertFalse(RuleRunner.refusesPlugin(RuleRunner.owner(store.choice(b, f).on, emptyList())))
    }

    @Test fun o1_o3_aRuleCheckWritesTheLiveWatchesAsThemselvesAndKeepsTheGsSwitchForItsVisit() = runBlocking {
        w.connect(H1.address)
        w.connect(G1.address)
        // The check: each live watch as itself (written now), every other watch kept for its next connection.
        val live = mutableListOf<String>()
        PerWatch.eachLive { live += io.github.excusemi.pulsesquared.watch.CurrentWatch.key().also { assertTrue(SmartAlarmRunner.live != null) } }
        assertEquals(listOf(H1.key), live)
        assertFalse("the G is never written by a rule as a live watch", G1.key in live)
        val runner = File("src/main/java/io/github/excusemi/pulsesquared/conditions/WhenRunner.kt").readText()
        val check = runner.substringAfter("suspend fun check(context: Context)").substringBefore("\n    }\n")
        assertTrue(check, "for (w in watches(c) - done) checkWatch(c, w, live = false)" in check)
        val watchCheck = runner.substringAfter("private suspend fun checkWatch(").substringBefore("\n    }\n")
        assertTrue("an away watch's switch waits in its own queue", "catalog.queue.keepFor(w, setting, v)" in watchCheck)
    }

    @Test fun h1_todayShowsTheOpenedWatchsStepsNeverTheSum() = runBlocking {
        w.connect(H1.address)
        w.connect(H2.address)
        H5600Session.store(data(812), H1.key)
        H5600Session.store(data(5_000), H2.key)
        w.focus(H1.address)
        assertEquals(812, H5600Session.data?.currentDaySteps)
        w.focus(H2.address)
        assertEquals(5_000, H5600Session.data?.currentDaySteps)
        w.focus("CC:00:00:00:00:09")
        assertNull("an offline watch shows none of the others'", H5600Session.data)
    }

    @Test fun h1_theScreensSeeTheOpenedConnectedWatchAsConnected() {
        w.connect(H1.address)
        w.connect(H2.address)
        w.focus(H2.address)
        assertEquals(H2.key, SmartAlarmRunner.live)
        w.focus(G1.address)
        assertNull("the away G is not connected", SmartAlarmRunner.live)
    }

    @Test fun h2_healthConnectIdsHoldTheWatchKey() {
        val r1 = io.github.excusemi.pulsesquared.plugin.healthconnect.HcRecords.clientRecordId(H1.key, "steps/2026-12-01")
        val r2 = io.github.excusemi.pulsesquared.plugin.healthconnect.HcRecords.clientRecordId(H2.key, "steps/2026-12-01")
        assertNotEquals(r1, r2)
        assertTrue(H1.key in r1 && H2.key in r2)
    }

    @Test fun h3_twoLifeLogReadsOneAtATimeEachStoredUnderItsOwnWatch() = runBlocking {
        TransferGate.active = { true }
        w.connect(H1.address)
        w.connect(H2.address)
        val now = AtomicInteger()
        val most = AtomicInteger()
        val stored = java.util.concurrent.CopyOnWriteArrayList<String>()
        H5600Session.onStored = { _, k -> stored += k }
        fun read(a: String, steps: Int) = async {
            w.repository.onWatch(a) {
                val key = WatchIds.of(a)
                w.link(a).transfer("LifeLog", 60_000) { most.updateAndGet { maxOf(it, now.incrementAndGet()) }; delay(100); now.decrementAndGet() }.await()
                H5600Session.store(data(steps), key)
            }
        }
        read(H1.address, 1).await()
        val x = read(H1.address, 11)
        val y = read(H2.address, 22)
        x.await(); y.await()
        assertEquals(1, most.get())
        assertEquals(11, H5600Session.dataOf(H1.key)?.currentDaySteps)
        assertEquals(22, H5600Session.dataOf(H2.key)?.currentDaySteps)
        assertEquals(setOf(H1.key, H2.key), stored.toSet())
        assertTrue(w.recorder.of(Kind.LOG).any { "Transfer gate" in it.what })
    }
}
