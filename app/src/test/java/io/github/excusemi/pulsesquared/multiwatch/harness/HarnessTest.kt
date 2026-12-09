package io.github.excusemi.pulsesquared.multiwatch.harness

import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H2
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Kind
import io.github.excusemi.pulsesquared.pairing.CompanionDeviceCoordinator.Appeared
import io.github.excusemi.pulsesquared.session.LinkState
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.watch.PerWatch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two-watch harness itself: its links, its recorder, its drops, its clock, its presence and the focus sweep. */
class HarnessTest {
    private var w = TwoWatches(H1, H2, G1)

    @After fun tearDown() = w.close()

    @Test fun eachWatchHasItsOwnLinkAndEveryFrameNamesIt() = runBlocking {
        w.connect(H1.address)
        w.connect(H2.address)
        assertEquals(setOf(H1.address, H2.address), w.sessions.sessions.value.keys)
        w.repository.onWatch(H2.address) { withTimeout(5_000) { w.repository.getBatteryLevel() } }
        val writes = w.recorder.of(Kind.WRITE)
        assertTrue(writes.isNotEmpty())
        assertEquals(setOf("H2"), writes.map { it.watch }.toSet())
        assertTrue(w.gatt(H1.address).writes.isEmpty())
    }

    @Test fun theLiveMarkFollowsEachAlwaysConnectedLink() {
        w.connect(H1.address)
        w.connect(G1.address)
        assertEquals(setOf(H1.address), PerWatch.live())
        w.drop(H1.address)
        assertEquals(LinkState.RECONNECTING, w.sessions.sessions.value.getValue(H1.address).state.value.link)
        assertEquals(emptySet<String>(), PerWatch.live())
    }

    @Test fun aWriteThatDropsMidWayEndsOnlyItsLink() = runBlocking {
        w.connect(H1.address)
        w.connect(H2.address)
        w.gatt(H2.address).dropAtWrite = 1
        runCatching { w.repository.onWatch(H2.address) { withTimeout(2_000) { w.repository.getBatteryLevel() } } }
        assertFalse(w.isConnectedTo(H2.address))
        assertTrue(w.isConnectedTo(H1.address))
        assertTrue(w.recorder.all.any { it.watch == "H2" && it.kind == Kind.LINK && "mid-write" in it.what })
    }

    @Test fun aLetGoLinkIsForgottenADroppedOneWaitsForItsWatch() {
        w.connect(H1.address)
        w.drop(H1.address)
        assertTrue("a dropped link stays open for its watch", w.watchApi(H1.address) != null)
        w.connect(H1.address)
        w.sessions.letGo(H1.address, "test")
        assertNull(w.watchApi(H1.address))
    }

    @Test fun oneWatchAtATimeIsOnALinkOfItsOwnToo() {
        w.close()
        w = TwoWatches(H1, H2)
        w.connect(H1.address)
        assertTrue(w.watchApi(H1.address) != null)
        assertEquals(H1.address, io.github.excusemi.pulsesquared.data.repository.Watches.only())
    }

    @Test fun theClockMovesTheLetGoWindow() {
        val start = w.clock.now()
        w.clock.advance(10_000)
        assertEquals(start + 10_000, w.clock.now())
        io.github.excusemi.pulsesquared.session.LinkKeeper.intendedDisconnect(H1.address)
        assertTrue(io.github.excusemi.pulsesquared.session.LinkKeeper.intendedRecently(H1.address))
        w.clock.jump(60_000)
        assertFalse(io.github.excusemi.pulsesquared.session.LinkKeeper.intendedRecently(H1.address))
    }

    @Test fun presenceConnectsAKeptWatchAndASyncWatchWhenItAsks() {
        assertEquals(Appeared.CONNECT, w.presence.appeared(H1.address))
        assertEquals(Appeared.VISIT, w.presence.watchAsks(G1.address))
        assertTrue(w.isConnectedTo(H1.address))
        assertTrue(w.isConnectedTo(G1.address))
    }

    @Test fun aBlankAddressDropIsRecordedWithItsWatch() {
        w.connect(H1.address)
        w.drop(H1.address, blankAddress = true)
        assertFalse(w.isConnectedTo(H1.address))
        assertTrue(w.recorder.all.any { it.watch == "H1" && it.kind == Kind.LINK })
    }

    @Test fun theSweepRunsEveryCaseAndChecksEveryEffect() = runBlocking {
        w.connect(H1.address)
        w.connect(H2.address)
        val out = w.focusSweep(H1.address, H2.address) { midway ->
            w.repository.onWatch(H1.address) {
                midway()
                withTimeout(5_000) { w.repository.getBatteryLevel() }
            }
        }
        assertEquals(FocusCase.entries.toSet(), out.keys)
        assertTrue(w.sessions.sessions.value.values.all { it.state.value.phase is SessionPhase.Ready })
    }
}
