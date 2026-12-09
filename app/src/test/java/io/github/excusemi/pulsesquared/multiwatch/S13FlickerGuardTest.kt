package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Kind
import io.github.excusemi.pulsesquared.pairing.CompanionDeviceCoordinator.Appeared
import io.github.excusemi.pulsesquared.session.Session
import io.github.excusemi.pulsesquared.sync.HeldVisits
import io.github.excusemi.pulsesquared.sync.SyncVisitRunner
import io.github.excusemi.pulsesquared.sync.SyncVisits
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.avmedia.gshockapi.io.IO
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A button press always works: after a visit only its presence flicker (30 s) is ignored; any appearance after that is
 * a visit, decided by its button. Beside an always-connected GBX-H5600 that is never disturbed.
 */
@RunWith(RobolectricTestRunner::class)
class S13FlickerGuardTest {
    private lateinit var w: TwoWatches
    private lateinit var sh: Session
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() {
        w = TwoWatches(H1, G1)
        SyncVisitRunner(context, w.repository, w.sessions, actionContainer = { w.actions }, now = w.clock::now).start()
        sh = w.connect(H1.address)
    }

    @After fun tearDown() = w.close()

    private fun visitLog(): List<String> = w.recorder.of(Kind.LOG).filter { "Sync visit: " in it.what && "(${G1.address})" in it.what }.map { it.what }

    private suspend fun until(what: String, check: () -> Boolean) {
        runCatching { withTimeout(30_000) { while (!check()) delay(20) } }
            .onFailure { throw AssertionError("$what: " + w.recorder.all.joinToString("\n")) }
    }

    /** The watch's automatic time adjustment: a plain visit, to its end. */
    private suspend fun automaticVisit() {
        assertEquals(Appeared.VISIT, w.presence.watchAsks(G1.address, IO.WatchButton.NO_BUTTON))
        until("the visit ended") { visitLog().any { "ended (done)" in it } && w.recorder.of(Kind.LET_GO).any { it.watch == "G1" } }
        // Its link fully released (the fake library forgets it just after the let-go is recorded).
        until("its link released") { w.watchApi(G1.address) == null && !w.isConnectedTo(G1.address) }
        delay(200)
    }

    private suspend fun assertHeld() {
        until("G1 held") { visitLog().any { "held: it stays connected" in it } }
        delay(200)
        assertTrue(HeldVisits.holds(G1.address))
        assertEquals("let go once, at the end of the first visit", 1, w.recorder.of(Kind.LET_GO).count { it.watch == "G1" })
        assertTrue(w.isConnectedTo(G1.address))
        assertTrue("H untouched", sh.isActive && w.recorder.of(Kind.LET_GO).none { it.watch == "H1" })
    }

    @Test fun anAppearanceWithin30sIsIgnoredAndLoggedOncePerWindow() = runBlocking {
        automaticVisit()
        w.clock.jump(12_000)
        assertEquals(Appeared.VISITED_RECENTLY, w.presence.watchAsks(G1.address, IO.WatchButton.LOWER_LEFT))
        assertEquals("appeared again 12 s after its visit: ignored (flicker guard 30 s)", SyncVisits.ignoredLine(G1.address, w.clock.now()))
        w.clock.jump(5_000)
        assertEquals(Appeared.VISITED_RECENTLY, w.presence.watchAsks(G1.address))
        assertNull("one line per window", SyncVisits.ignoredLine(G1.address, w.clock.now()))
        assertEquals("not connected again", 1, visitLog().count { "started by" in it })
        assertTrue(w.recorder.of(Kind.DIAL).none { it.watch == "G1" })
    }

    @Test fun after30sALongPressIsHeld() = runBlocking {
        automaticVisit()
        w.clock.jump(SyncVisits.FLICKER_MS)
        assertEquals(Appeared.VISIT, w.presence.watchAsks(G1.address, IO.WatchButton.LOWER_LEFT))
        assertHeld()
        assertTrue(visitLog().any { "started by a long press of its connect button" in it })
    }

    @Test fun aLongPressTwoMinutesAfterAnAutomaticVisitIsHonoured() = runBlocking {
        automaticVisit()
        w.clock.jump(2 * 60_000L)
        assertEquals(Appeared.VISIT, w.presence.watchAsks(G1.address, IO.WatchButton.LOWER_LEFT))
        assertHeld()
    }
}
