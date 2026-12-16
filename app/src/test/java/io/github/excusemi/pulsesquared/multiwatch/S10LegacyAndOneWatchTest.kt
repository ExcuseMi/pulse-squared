package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H2
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Kind
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.ui.health.HealthReadWorker
import io.github.excusemi.pulsesquared.watch.PerWatch
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.avmedia.gshockapi.io.TransferGate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sections 10 (the library's address-less facade) and 11 (one watch: the same day every time) of the matrix. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class S10LegacyAndOneWatchTest {
    private var w: TwoWatches? = null

    @After fun tearDown() {
        TransferGate.active = { false }
        w?.close()
    }

    private fun watches(vararg specs: TwoWatches.Spec): TwoWatches {
        w?.close()
        return TwoWatches(*specs).also { w = it }
    }

    @Test fun x1_withoutKeyedLinksTheFacadeWorksAsUpstream() = runBlocking {
        val t = watches(H1)
        t.connect(H1.address)
        // One watch: a call that names no watch reaches the only watch with a link (Watches.only).
        assertEquals(H1.address, io.github.excusemi.pulsesquared.data.repository.Watches.only())
        val level = withTimeout(5_000) { t.repository.getBatteryLevel() }
        assertTrue(level > 0)
        assertEquals(setOf("H1"), t.recorder.of(Kind.WRITE).map { it.watch }.toSet())
    }

    @Test fun x2_withKeyedLinksAFacadeCallReachesNoneOfThemAndAKeyedDropNeverEndsTheFacadeLink() = runBlocking {
        val t = watches(H1, H2)
        val sa = t.connect(H1.address)
        t.connect(H2.address)
        val out = runCatching { withTimeout(2_000) { t.repository.getHomeTime() } }
        assertTrue("no watch is on the facade's link", out.isFailure)
        assertTrue(t.recorder.of(Kind.WRITE).isEmpty())
        val api = File("../gshockapi/api/src/main/java/org/avmedia/gshockapi/GShockAPI.kt").readText()
        val watch = api.lines().single { it.trim().startsWith("override fun watch(key: String)") }
        assertFalse("watch(key) never falls back to the single-watch link: $watch", "single" in watch || "one" in watch.substringAfter("="))
        // A stays when the other watch drops.
        t.drop(H2.address)
        assertTrue(t.isConnectedTo(H1.address))
        assertTrue(sa.isActive)
        assertTrue(sa.state.value.phase is SessionPhase.Ready)
    }

    @Test fun x3_eventsWithAndWithoutTheirWatchAreBothDelivered() {
        val t = watches(H1, H2)
        // Without its address (one watch so far): the session is made, then named by the address event.
        val s = t.sessions.onConnecting(null, null)
        t.sessions.onDeviceAddress(H1.address, of = null)
        assertSame(s, t.sessions.sessions.value[H1.address])
        t.sessions.onConnected(address = H1.address)
        assertTrue(s.state.value.phase is SessionPhase.Ready)
        // With its address: its own.
        val s2 = t.connect(H2.address)
        assertSame(s2, t.sessions.sessions.value[H2.address])
    }

    /** The same day of one watch: it connects, its session work runs, a read, a drop, its return, a let-go. */
    private fun day(): List<TwoWatches.Effect> = runBlocking {
        // Each day starts as a fresh app: the heart rate sensor's choice of the other day is not held in memory.
        io.github.excusemi.pulsesquared.hrsensor.HrSensor.use(null)
        // ... nor in its stores (an earlier test in this sandbox may have kept one): both days start from the watch's value.
        val kv = io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        for (k in listOf("hr_sensor", "hr_sensor_set_at")) { kv.delete(k); kv.delete("${H1.key}/$k") }
        val t = watches(H1).withActionRunner()
        t.connect(H1.address)
        delay(1_500)
        withTimeout(5_000) { t.repository.onWatch(H1.address) { t.repository.getBatteryLevel() } }
        t.drop(H1.address)
        t.connect(H1.address)
        delay(1_500)
        t.sessions.letGo(H1.address, "another watch chosen")
        delay(1_000)
        t.recorder.all.toList()
    }

    private fun normal(e: TwoWatches.Effect) = e.copy(what = e.what.replace(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"), "<id>"))

    @Test fun g1_oneWatchsDayGivesTheSameTraceEveryTimeAndReachesOnlyIt() {
        val first = day()
        val second = day()
        val work = setOf(Kind.WRITE, Kind.PLUGIN, Kind.ACTION, Kind.LET_GO, Kind.DIAL, Kind.LINK)
        fun of(trace: List<TwoWatches.Effect>, k: Kind) = trace.filter { it.kind == k }.map { it.toString() }.sorted()
        for (k in work) assertEquals("$k on two days", of(first, k), of(second, k))
        assertTrue(first.filter { it.kind == Kind.WRITE }.isNotEmpty())
        assertTrue(first.filter { it.kind in work }.all { it.watch == null || it.watch == "H1" })
        // Only the one let-go the day asks for.
        assertEquals(listOf("H1"), first.filter { it.kind == Kind.LET_GO }.map { it.watch })
        // The App log's lines (App and Watch) are the same both days. "Quiet night: on" is said once when the night
        // begins (by the wall clock), so a run at night has it on the first day only: left out of the comparison.
        fun appLog(trace: List<TwoWatches.Effect>) = trace.filter { it.kind == Kind.LOG && (it.what.startsWith("App: ") || it.what.startsWith("Watch: ")) }
            .filterNot { it.what.startsWith("App: Quiet night:") }
            .map { normal(it).what.lines().first() }.sorted()
        assertEquals(appLog(first), appLog(second))
    }

    @Test fun g2_aGateThatIsOffAddsNoWaitAndNoLine() = runBlocking {
        val t = watches(H1)
        t.connect(H1.address)
        TransferGate.active = { false }
        val start = System.nanoTime()
        t.link(H1.address).transfer("LifeLog", 60_000) { }.await()
        assertTrue((System.nanoTime() - start) / 1_000_000 < 2_000)
        assertNull(TransferGate.holder())
        assertTrue(t.recorder.of(Kind.LOG).none { "Transfer gate" in it.what })
    }

    @Test fun g3_aSecondWatchNeverReplacesTheFirst() {
        val t = watches(H1, H2)
        val sa = t.connect(H1.address)
        t.focus(H2.address)
        val sb = t.connect(H2.address)
        assertTrue(sa.isActive && sb.isActive)
        assertTrue(t.recorder.of(Kind.LET_GO).isEmpty())
        assertTrue(t.isConnectedTo(H1.address) && t.isConnectedTo(H2.address))
    }

    @Test fun g4_oneWatchWithNoWatchOpenedNotificationsHealthAndBuzzRunOnce() = runBlocking {
        val t = watches(H1)
        t.connect(H1.address)
        assertEquals(listOf(H1.address), HealthReadWorker.watchesToRead(live = PerWatch.live()))
        var runs = 0
        PerWatch.eachLive { watch -> runs++; assertEquals("one watch: its own link", H1.address, watch) }
        assertEquals(1, runs)
    }
}
