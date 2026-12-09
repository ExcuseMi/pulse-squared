package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Kind
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.sync.HeldVisits
import io.github.excusemi.pulsesquared.sync.SyncVisitRunner
import io.github.excusemi.pulsesquared.sync.SyncVisits
import io.github.excusemi.pulsesquared.utils.AppForeground
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.withTimeout
import org.avmedia.gshockapi.io.IO
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A short-link watch acts on why it connected, as the watch's own app does, beside an always-connected
 * GBX-H5600 that is never disturbed: its time adjustment is a visit, its lower-right button runs its actions and the
 * visit, its find phone button rings the phone, a long press of its connect button holds it while its pages are used.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class S12VisitButtonsTest {
    private lateinit var w: TwoWatches
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    private var front = false

    @Before fun setUp() {
        w = TwoWatches(H1, G1)
    }

    @After fun tearDown() {
        if (front) AppForeground.activityStopped()
        w.close()
    }

    private fun inFront() { AppForeground.activityStarted(); front = true }

    private fun runner() = SyncVisitRunner(context, w.repository, w.sessions, actionContainer = { w.actions }).start()

    private fun visitLog(): List<String> = w.recorder.of(Kind.LOG).filter { "Sync visit: " in it.what && "(${G1.address})" in it.what }.map { it.what }

    private suspend fun until(what: String, check: () -> Boolean) {
        runCatching { withTimeout(30_000) { while (!check()) delay(20) } }
            .onFailure { throw AssertionError("$what: " + w.recorder.all.joinToString("\n")) }
    }

    private suspend fun visitOf(button: IO.WatchButton?): List<String> {
        runner()
        val sh = w.connect(H1.address)
        w.connect(G1.address, button)
        until("G1 let go") { w.recorder.of(Kind.LET_GO).any { it.watch == "G1" } && visitLog().any { "ended (" in it } }
        assertHUndisturbed(sh)
        return visitLog()
    }

    private fun assertHUndisturbed(sh: io.github.excusemi.pulsesquared.session.Session) {
        assertTrue(sh.isActive)
        assertTrue(sh.state.value.phase is SessionPhase.Ready)
        assertTrue("H is never let go", w.recorder.of(Kind.LET_GO).none { it.watch == "H1" })
        assertTrue("nothing of G reaches H", w.recorder.of(Kind.ACTION).none { it.watch == "H1" })
    }

    @Test fun timeAdjustmentIsAPlainVisit() = runBlocking {
        val log = visitOf(IO.WatchButton.NO_BUTTON)
        assertTrue(log.toString(), log.first().contains("started by its automatic time adjustment"))
        assertTrue(log.any { "battery:" in it } && log.any { "settings:" in it })
        assertTrue(w.recorder.of(Kind.ACTION).none { it.watch == "G1" })
        assertTrue(log.last(), log.last().endsWith("ended (done)"))
    }

    @Test fun lowerRightRunsItsActionsThenTheVisitThenLetsGo() = runBlocking {
        val log = visitOf(IO.WatchButton.LOWER_RIGHT)
        assertTrue(log.first().contains("started by a short press of its lower-right button"))
        assertEquals(listOf("visit actions"), w.recorder.of(Kind.ACTION).filter { it.watch == "G1" }.map { it.what })
        val actions = log.indexOfFirst { "actions:" in it }
        assertTrue(log.toString(), actions in 1 until log.indexOfFirst { "battery:" in it })
        assertTrue(log.last().endsWith("ended (done)"))
    }

    @Test fun findPhoneRingsThenLetsGoWithoutTheVisitSteps() = runBlocking {
        val log = visitOf(IO.WatchButton.FIND_PHONE)
        assertTrue(log.first().contains("started by its find phone button"))
        assertEquals(listOf("visit find phone"), w.recorder.of(Kind.ACTION).filter { it.watch == "G1" }.map { it.what })
        assertTrue(log.toString(), log.any { "phone finder:" in it })
        assertTrue(log.none { "battery:" in it || "settings:" in it })
    }

    @Test fun anUnknownButtonIsAPlainVisit() = runBlocking {
        val log = visitOf(null)
        assertTrue(log.first(), log.first().contains("started by an unknown button"))
        assertTrue(log.any { "settings:" in it })
        assertTrue(w.recorder.of(Kind.ACTION).none { it.watch == "G1" })
    }

    @Test fun aLongPressHoldsItShowsItsPagesConnectedAndAnotherWatchsPagesLetItGo() = runBlocking {
        inFront()
        runner()
        val sh = w.connect(H1.address)
        val sg = w.connect(G1.address, IO.WatchButton.LOWER_LEFT)
        until("G1 held") { visitLog().any { "held: it stays connected" in it } }
        until("its pages opened") { OpenedWatch.address.value == G1.address }
        delay(300)
        assertTrue("held: not let go", w.recorder.of(Kind.LET_GO).none { it.watch == "G1" })
        assertTrue(HeldVisits.holds(G1.address))
        assertTrue(visitLog().any { "its pages opened" in it })
        // Shown connected, and the screens' watch is G (its changes go out on its own link).
        assertEquals(WatchStatus.CONNECTED, WatchStatus.of(G1.address, sg.state.value, keepsConnected = false, sync = true))
        assertEquals(sg, w.sessions.currentSession.value)
        assertTrue(w.recorder.of(Kind.ACTION).none { it.watch == "G1" })
        // The person opens H's pages: G is let go, H stays.
        OpenedWatch.open(H1.address)
        until("G1 let go") { w.recorder.of(Kind.LET_GO).any { it.watch == "G1" } && visitLog().any { "ended (" in it } }
        val ended = visitLog().first { "ended (" in it }
        assertTrue(ended, ended.contains("ended (held, let go: ") && ended.contains("pages were opened"))
        assertFalse(HeldVisits.holds(G1.address))
        assertHUndisturbed(sh)
    }

    @Test fun aLongPressWithTheAppInTheBackgroundShowsNothingAndKeepsTheLink() = runBlocking {
        runner()
        val sh = w.connect(H1.address)
        w.connect(G1.address, IO.WatchButton.LOWER_LEFT)
        until("G1 held") { visitLog().any { "held: it stays connected" in it } }
        delay(300)
        assertEquals(null, OpenedWatch.address.value)
        assertTrue(visitLog().any { "the app is in the background" in it })
        assertTrue(w.recorder.of(Kind.LET_GO).none { it.watch == "G1" })
        assertTrue(w.isConnectedTo(G1.address))
        assertHUndisturbed(sh)
    }

    /** A held visit through [SyncVisits.run], on the fake clock: [trigger] makes it end; its reason is returned. */
    private fun heldVisit(opened: MutableStateFlow<String?>, front: MutableStateFlow<Boolean>, trigger: (TestScope) -> Unit): String {
        val scope = TestScope(w.clock.dispatcher)
        val sh = w.connect(H1.address)
        w.connect(G1.address)
        val linkUp = MutableStateFlow(true)
        val log = java.util.concurrent.CopyOnWriteArrayList<String>()
        val steps = object : SyncVisits.Steps {
            override suspend fun health() = "none"
            override suspend fun settings() = "nothing waiting"
            override suspend fun hold() = HeldVisits.hold(G1.address, linkUp, opened, front, now = w.clock::now)
            override fun letGo(reason: String) = w.sessions.letGo(G1.address, reason)
            override fun connected() = true
        }
        val visit = scope.async { SyncVisits.run(G1.address, "GMW-B5000", steps, { log += it }, now = w.clock::now, kind = SyncVisits.Kind.HELD) }
        scope.testScheduler.runCurrent()
        assertTrue(log.toString(), log.any { "held:" in it })
        trigger(scope)
        scope.testScheduler.runCurrent()
        assertTrue("ended", visit.isCompleted)
        assertEquals(listOf("G1"), w.recorder.of(Kind.LET_GO).map { it.watch })
        assertTrue(sh.isActive)
        assertTrue(log.last(), log.last().contains("ended (held, let go: "))
        return visit.getCompleted()
    }

    @Test fun heldIsLetGoAfterThreeMinutesWithoutATouch() {
        val reason = heldVisit(MutableStateFlow(G1.address), MutableStateFlow(true)) { _ ->
            w.clock.advance(2 * 60_000L)
            HeldVisits.touched(G1.address)
            // A touch on H's pages counts nothing for G.
            HeldVisits.touched(H1.address)
            w.clock.advance(2 * 60_000L + 59_000L)
            assertTrue("a touch 2:59 ago holds it", w.recorder.of(Kind.LET_GO).isEmpty())
            w.clock.advance(1_000L)
        }
        assertEquals("held, let go: 3 min without a touch on its pages", reason)
    }

    @Test fun heldIsLetGoWhenAnotherWatchsPagesOpen() {
        val opened = MutableStateFlow<String?>(H1.address)
        val reason = heldVisit(opened, MutableStateFlow(true)) { _ ->
            // H's pages were open when it started: that alone does not let it go; going to G's and back to H's does.
            w.clock.advance(60_000L)
            assertTrue(w.recorder.of(Kind.LET_GO).isEmpty())
            opened.value = G1.address
            w.clock.advance(1_000L)
            assertTrue(w.recorder.of(Kind.LET_GO).isEmpty())
            opened.value = H1.address
        }
        assertTrue(reason, reason.startsWith("held, let go: ") && reason.endsWith("'s pages were opened") && H1.address in reason)
    }

    @Test fun heldIsLetGoAfterThreeMinutesInTheBackground() {
        val front = MutableStateFlow(true)
        val reason = heldVisit(MutableStateFlow(G1.address), front) { _ ->
            w.clock.advance(60_000L)
            HeldVisits.touched(G1.address)
            front.value = false
            w.clock.advance(2 * 60_000L + 59_000L)
            assertTrue("2:59 in the background holds it", w.recorder.of(Kind.LET_GO).isEmpty())
            w.clock.advance(1_000L)
        }
        assertEquals("held, let go: the app was in the background for 3 min", reason)
    }
}
