package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Kind
import io.github.excusemi.pulsesquared.sync.HeldVisits
import io.github.excusemi.pulsesquared.sync.SyncVisitRunner
import io.github.excusemi.pulsesquared.sync.SyncVisits
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.avmedia.gshockapi.io.IO
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Review item 1: a held short-link watch whose link drops ends its session (it is no kept watch), so its next
 * appearance is a new session with a visit of its own; before, the session waited for ever and the next connection
 * reused it without a visit.
 */
@RunWith(RobolectricTestRunner::class)
class R01HeldWatchDropTest {
    private lateinit var w: TwoWatches
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() {
        w = TwoWatches(H1, G1)
        SyncVisitRunner(context, w.repository, w.sessions, actionContainer = { w.actions }, now = w.clock::now).start()
    }

    @After fun tearDown() = w.close()

    private fun visitLog(): List<String> = w.recorder.of(Kind.LOG).filter { "Sync visit: " in it.what && "(${G1.address})" in it.what }.map { it.what }

    private suspend fun until(what: String, check: () -> Boolean) {
        runCatching { withTimeout(30_000) { while (!check()) delay(20) } }
            .onFailure { throw AssertionError("$what: " + w.recorder.all.joinToString("\n")) }
    }

    @Test fun aHeldWatchThatDropsEndsItsSessionAndItsNextAppearanceIsAVisit() = runBlocking {
        val sh = w.connect(H1.address)
        val first = w.connect(G1.address, IO.WatchButton.LOWER_LEFT)
        until("G1 held") { visitLog().any { "held: it stays connected" in it } }
        // The "held" line is logged just before the hold registers it: wait for the hold itself, not the line.
        until("G1 registered as held") { HeldVisits.holds(G1.address) }
        // It goes out of range while held.
        w.drop(G1.address, "out of range")
        until("the visit ended") { visitLog().any { "ended (${SyncVisits.DROPPED})" in it } }
        assertFalse("its session ended with its link", first.isActive)
        assertFalse("the hold ended with its visit", HeldVisits.holds(G1.address))
        // After the flicker guard it asks again: a new session, a new visit, and it is let go at its end.
        w.clock.jump(SyncVisits.FLICKER_MS)
        val second = w.connect(G1.address, IO.WatchButton.NO_BUTTON)
        assertNotSame(first, second)
        until("its second visit ended") { visitLog().count { "started by" in it } == 2 && visitLog().any { "ended (done)" in it } }
        until("let go") { w.recorder.of(Kind.LET_GO).any { it.watch == "G1" } }
        assertTrue("H untouched", sh.isActive && w.recorder.of(Kind.LET_GO).none { it.watch == "H1" })
    }
}
