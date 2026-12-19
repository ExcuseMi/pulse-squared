package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.pairing.CompanionDeviceCoordinator.Appeared
import io.github.excusemi.pulsesquared.session.LinkRedial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A companion presence event ("device appeared") of a kept watch whose link is down connects it at once, whatever gap
 * its redial waits; the redial's back-off starts over from it.
 */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class ReconnectPresenceTest {
    @Test fun aPresenceEventConnectsAtOnceDuringTheRedialsGap() {
        val t = TwoWatches(H1)
        try {
            assertEquals(Appeared.CONNECT, t.presence.appeared(H1.address))
            t.drop(H1.address)
            assertFalse(t.isConnectedTo(H1.address))
            // The redial of a watch away for hours, battery saver on: its gap is an hour.
            val plan = LinkRedial.Plan(t.clock.now(), firstTry = 12)
            t.clock.advance(5 * 60 * 60_000L)
            plan.tried()
            plan.nextWait(t.clock.now(), present = false, saver = true)
            val wait = plan.nextWait(t.clock.now(), present = false, saver = true)
            assertEquals(60 * 60_000L, wait)
            val nextTry = t.clock.now() + wait
            t.clock.advance(3 * 60_000L)
            val at = t.clock.now()
            assertEquals(Appeared.CONNECT, t.presence.appeared(H1.address))
            plan.presenceAppeared(at)
            assertTrue("connected at the event", t.isConnectedTo(H1.address))
            assertEquals(at, t.clock.now())
            assertTrue(at < nextTry)
            assertEquals("seen now: back to the 10 min cap", 10 * 60_000L, plan.nextWait(at, present = false, saver = false))
        } finally {
            t.close()
        }

        // The coordinator: the event tells the redial's plan and its connect does not ask the redial or its gap
        // (RedialPresenceCutTest runs it on a fake clock).
        val src = java.io.File("src/main/java/io/github/excusemi/pulsesquared/pairing/CompanionDeviceCoordinator.kt").readText()
        val appeared = src.substringAfter("internal fun onDeviceAppeared(").substringBefore("internal fun onConnectionStarted(")
        assertTrue(appeared.contains("onPresenceAppeared(normalizedAddress)"))
        assertTrue(appeared.substringAfter("Appeared.CONNECT ->").trim().startsWith("coordinatorScope.launch { connectWithRetries(normalizedAddress, background) }"))
        assertFalse(appeared.contains("redials[") || appeared.contains("delayBefore") || appeared.contains("nextWait"))
    }
}
