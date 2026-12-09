package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Kind
import io.github.excusemi.pulsesquared.pairing.CompanionDeviceCoordinator.Appeared
import io.github.excusemi.pulsesquared.sync.HeldVisits
import io.github.excusemi.pulsesquared.sync.SyncVisitRunner
import io.github.excusemi.pulsesquared.sync.SyncVisits
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.avmedia.gshockapi.io.IO
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Review item 3: a short-link watch that is the only watch acts as one: its visit by button, its hold, its flicker
 * guard and its let-go.
 */
@RunWith(RobolectricTestRunner::class)
class R03ShortLinkOneWatchAtATimeTest {
    private lateinit var w: TwoWatches
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() {
        w = TwoWatches(G1)
        SyncVisitRunner(context, w.repository, w.sessions, actionContainer = { w.actions }, now = w.clock::now).start()
    }

    @After fun tearDown() = w.close()

    private fun visitLog(): List<String> = w.recorder.of(Kind.LOG).filter { "Sync visit: " in it.what && "(${G1.address})" in it.what }.map { it.what }

    private suspend fun until(what: String, check: () -> Boolean) {
        runCatching { withTimeout(30_000) { while (!check()) delay(20) } }
            .onFailure { throw AssertionError("$what: " + w.recorder.all.joinToString("\n")) }
    }

    @Test fun itsButtonVisitsItsFlickerIsIgnoredAndItIsLetGo() = runBlocking {
        assertEquals(Appeared.VISIT, w.presence.watchAsks(G1.address, IO.WatchButton.LOWER_RIGHT))
        until("the visit ended") { visitLog().any { "ended (done)" in it } && w.recorder.of(Kind.LET_GO).any { it.watch == "G1" } }
        assertTrue(visitLog().first().contains("started by a short press of its lower-right button"))
        assertEquals(listOf("visit actions"), w.recorder.of(Kind.ACTION).filter { it.watch == "G1" }.map { it.what })
        until("its link released") { !w.isConnectedTo(G1.address) }
        w.clock.jump(10_000)
        assertEquals(Appeared.VISITED_RECENTLY, w.presence.watchAsks(G1.address))
    }

    @Test fun aLongPressHoldsIt() = runBlocking {
        assertEquals(Appeared.VISIT, w.presence.watchAsks(G1.address, IO.WatchButton.LOWER_LEFT))
        until("held") { visitLog().any { "held: it stays connected" in it } }
        until("its hold started") { HeldVisits.holds(G1.address) }
        delay(200)
        assertTrue(w.recorder.of(Kind.LET_GO).none { it.watch == "G1" })
        w.drop(G1.address)
        until("ended") { visitLog().any { "ended (${SyncVisits.DROPPED})" in it } }
    }
}
