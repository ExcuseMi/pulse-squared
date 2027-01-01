package io.github.excusemi.pulsesquared.wakeup

import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The watch's short connection interval for the wake-up: asked 10 s before a moment that is due, held through the buzz
 * and its last deletes, let go on every way out and by itself at its limit, asked again on a new link, and never in
 * the alarm's way when it is refused or fails.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WakeUpLinkSpeedTest {
    private val a = "AA:00:00:00:00:01"

    /** [ms] on, what is due at that very moment too. */
    private fun TestScope.go(ms: Long) { advanceTimeBy(ms); runCurrent() }

    private class Links(val scope: TestScope) {
        var watches = listOf("AA:00:00:00:00:01")
        var link = 0
        var refuse = false
        var fail = false
        /** The phone slept this long: the wall clock is that far ahead of the time the waits count. */
        var slept = 0L
        /** Each keep taken: "address link maxMs" with whether it is open. */
        val taken = mutableListOf<Pair<String, Boolean>>()
        val speed = WakeUpLinkSpeed(scope.backgroundScope, now = { scope.testScheduler.currentTime }, watches = { watches }, link = { link }, wall = { scope.testScheduler.currentTime + slept }) { address, maxMs ->
            if (fail) error("no link")
            if (refuse) null else {
                val i = taken.size
                taken += "$address $link $maxMs" to true
                AutoCloseable { taken[i] = taken[i].first to false }
            }
        }
        val open get() = taken.filter { it.second }.map { it.first }
    }

    @Test fun askedTenSecondsBeforeTheAlarmAndNotBefore() = runTest {
        val l = Links(this)
        l.speed.due(60_000); runCurrent()
        advanceTimeBy(49_999)
        assertTrue(l.taken.isEmpty())
        advanceTimeBy(2)
        assertEquals(listOf("$a 0 40000"), l.open)
        // The buzz begins: held on, with the long limit.
        advanceTimeBy(10_000)
        l.speed.hold(); runCurrent()
        assertEquals(listOf("$a 0 ${WakeUpLinkSpeed.MAX_MS}"), l.open)
    }

    @Test fun aMomentCloserThanTheLeadIsAskedAtOnce() = runTest {
        val l = Links(this)
        l.speed.due(3_000); runCurrent()
        runCurrent()
        assertEquals(listOf("$a 0 33000"), l.open)
    }

    @Test fun heldThroughTheLastDeletesThenLetGo() = runTest {
        val l = Links(this)
        l.speed.hold(); runCurrent()
        advanceTimeBy(120_000)
        assertEquals(1, l.open.size)
        // The alarm is stopped (on the phone, by the watch, awake, the service destroyed): the deletes have their 12 s.
        l.speed.releaseAfter(WakeUpRings.END_LOCK_MS); runCurrent()
        advanceTimeBy(11_000)
        assertEquals(1, l.open.size)
        advanceTimeBy(2_000)
        assertTrue(l.open.isEmpty())
        assertFalse(l.speed.held)
        // Nothing runs on afterwards.
        val n = l.taken.size
        advanceTimeBy(600_000)
        assertEquals(n, l.taken.size)
    }

    @Test fun aSnoozeLetsGoAndAsksAgainBeforeItsEndAndThePhoneTakingOverKeepsIt() = runTest {
        val l = Links(this)
        l.speed.hold(); runCurrent()
        // Snoozed for 5 minutes.
        l.speed.releaseAfter(WakeUpRings.END_LOCK_MS); runCurrent()
        l.speed.due(300_000); runCurrent()
        advanceTimeBy(20_000)
        assertTrue("idle rhythm during the snooze", l.open.isEmpty())
        advanceTimeBy(270_001)
        assertEquals("asked 10 s before it rings again", 1, l.open.size)
        advanceTimeBy(10_000)
        l.speed.hold(); runCurrent()
        // The phone takes over: the watch still rings, a second hold keeps it and takes no second one.
        advanceTimeBy(60_000)
        l.speed.hold(); runCurrent()
        advanceTimeBy(5_000)
        assertEquals(1, l.open.size)
    }

    @Test fun aHoldForADueMomentEndsByItselfWhenNoBuzzBegins() = runTest {
        val l = Links(this)
        l.speed.due(20_000); runCurrent()
        advanceTimeBy(10_001)
        assertEquals(1, l.open.size)
        // The person was up, or the service was gone: nobody says hold or release.
        advanceTimeBy(WakeUpLinkSpeed.LEAD_MS + WakeUpLinkSpeed.DUE_LIMIT_MS + WakeUpLinkSpeed.WATCH_MS)
        assertTrue(l.open.isEmpty())
        assertFalse(l.speed.held)
    }

    @Test fun neverLongerThanItsLimitAndTheLibraryHearsTheSameLimit() = runTest {
        val l = Links(this)
        l.speed.hold(3 * 60 * 60_000L); runCurrent()
        assertEquals(listOf("$a 0 ${WakeUpLinkSpeed.MAX_MS}"), l.open)
        advanceTimeBy(WakeUpLinkSpeed.MAX_MS + WakeUpLinkSpeed.WATCH_MS)
        assertTrue(l.open.isEmpty())
        assertEquals(30 * 60_000L, WakeUpLinkSpeed.MAX_MS)
    }

    @Test fun aLinkThatWentAndCameBackIsAskedAgain() = runTest {
        val l = Links(this)
        l.speed.hold(); runCurrent()
        go(5_000)
        // The watch is away: its keep is closed.
        l.watches = emptyList()
        go(1_000)
        assertTrue(l.open.isEmpty())
        // Back on a new link: asked again within a second, with what is left of the limit.
        l.link = 1
        l.watches = listOf(a)
        go(1_000)
        assertEquals(listOf("$a 1 ${WakeUpLinkSpeed.MAX_MS - 7_000}"), l.open)
        // A new link the app saw no gap of: the same.
        l.link = 2
        go(1_000)
        assertEquals(listOf("$a 2 ${WakeUpLinkSpeed.MAX_MS - 8_000}"), l.open)
    }

    @Test fun refusedOrFailingItNeverThrowsAndIsTriedAgain() = runTest {
        val l = Links(this)
        l.refuse = true
        l.speed.hold(); runCurrent()
        l.speed.due(1_000); runCurrent()
        go(3_000)
        assertTrue(l.taken.isEmpty())
        l.refuse = false
        l.fail = true
        go(3_000)
        l.speed.releaseAfter(0); runCurrent()
        l.speed.hold(); runCurrent()
        l.fail = false
        go(1_000)
        assertEquals(1, l.open.size)
    }

    /** Second look, 2: the wait before a snooze's end stood still while the phone slept. Its moment passed: nothing is asked, no stale hold. */
    @Test fun aDueMomentThatPassedWhileThePhoneSleptNeverHolds() = runTest {
        val l = Links(this)
        l.speed.due(300_000); runCurrent()
        l.slept = 400_000
        go(330_000)
        assertTrue("nothing asked after its moment", l.taken.isEmpty())
        assertFalse(l.speed.held)
        // The ring itself holds it when it starts, at the latest.
        l.speed.hold(); runCurrent()
        assertEquals(1, l.open.size)
    }

    @Test fun aWaitThatEndsLateButBeforeItsMomentStillHoldsForWhatIsLeft() = runTest {
        val l = Links(this)
        l.speed.due(60_000); runCurrent()
        l.slept = 5_000
        go(50_000)
        assertEquals(listOf("$a 0 35000"), l.open)
    }

    /** Second look, 1: the ask is a blocking call into Bluetooth. One that never returns costs the alarm nothing: every call is back at once. */
    @Test(timeout = 10_000) fun aBluetoothCallThatHangsNeverHoldsUpTheCaller() {
        val hang = java.util.concurrent.CountDownLatch(1)
        val entered = java.util.concurrent.CountDownLatch(1)
        val thread = java.util.concurrent.Executors.newSingleThreadExecutor()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + thread.asCoroutineDispatcher())
        try {
            val speed = WakeUpLinkSpeed(scope, now = { System.nanoTime() / 1_000_000 }, watches = { listOf(a) }, link = { 0 }) { _, _ -> entered.countDown(); hang.await(); null }
            val t = System.nanoTime()
            speed.hold()
            assertTrue("the ask did start, on its own thread", entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            speed.hold()
            speed.due(0)
            speed.releaseAfter()
            speed.held
            assertTrue("back at once: ${(System.nanoTime() - t) / 1_000_000} ms", (System.nanoTime() - t) / 1_000_000 < 6_000)
            assertTrue("never on the caller's thread", Thread.currentThread().name != "wake-up-link-speed")
        } finally {
            hang.countDown()
            thread.shutdownNow()
        }
    }

    @Test fun theServiceAsksHoldsAndLetsGoOnEveryWayOut() {
        val src = File("src/main/java/io/github/excusemi/pulsesquared/wakeup/WakeUpService.kt").readText()
        val render = src.substringAfter("private fun render(s: WakeState) {").substringBefore("private fun schedule(")
        // Done or snoozed: let go after the deletes; a snooze's end is asked before it.
        assertTrue("speed { releaseAfter(); if (s is WakeState.Snoozed) due(java.time.Duration.between(Instant.now(), s.until).toMillis()) }" in render)
        // A buzz on the watch (the alarm, the phone's ring, the question): held, before the buzz starts; else let go and the next moment asked.
        assertTrue("if (ringing != null || buzzing != null || asking != null) hold() else {" in render)
        // Second look, 1: the ring and the phone's sound are started first; the link is asked after them, on its own thread.
        assertTrue(render.indexOf("asking != null) hold()") > render.indexOf("ringKey = key"))
        assertTrue(render.indexOf("startRinging(ringing)") in 0 until render.indexOf("asking != null) hold()"))
        assertTrue("WakeUpMachine.deadline(s)?.let { due(java.time.Duration.between(Instant.now(), it).toMillis()) }" in render)
        assertTrue("speed { releaseAfter() }" in src.substringAfter("override fun onDestroy() {").substringBefore("super.onDestroy()"))
        // Never in the alarm's way, in every build (it changes no frame).
        assertTrue("private fun speed(block: WakeUpLinkSpeed.() -> Unit) { runCatching { WakeUpLinkSpeed.shared(this).block() } }" in src)
        val speed = File("src/main/java/io/github/excusemi/pulsesquared/wakeup/WakeUpLinkSpeed.kt").readText()
        assertTrue("keepShortInterval(WHAT, maxMs)" in speed && "Flavor" !in speed)
        assertTrue("its own single thread, and no lock the alarm could wait for", "newSingleThreadExecutor" in speed && "@Synchronized" !in speed)
        assertTrue("let go while the phone is still awake for it", WakeUpLinkSpeed.RELEASE_MS < WakeUpRings.END_LOCK_MS)
        assertEquals(10_000L, WakeUpLinkSpeed.LEAD_MS)
    }
}
