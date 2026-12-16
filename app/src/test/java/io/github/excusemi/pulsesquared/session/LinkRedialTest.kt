package io.github.excusemi.pulsesquared.session

import io.github.excusemi.pulsesquared.session.LinkRedial.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import kotlinx.coroutines.launch
import org.junit.Test

/**
 * A kept watch whose link dropped and that does not come back by itself is connected by the app: 1, 2, 5, 5 and 10 min
 * after the drop, then every 15 min and after two hours every 30, until it is back, no longer kept or let go.
 */
class LinkRedialTest {
    @Test
    fun aDropOfAKeptWatchStartsItALetGoAnUnkeptWatchOrARunningRedialDoesNot() {
        assertTrue(LinkRedial.startsOnDrop(kept = true, intended = false))
        assertFalse("Disconnect, another watch chosen", LinkRedial.startsOnDrop(kept = true, intended = true))
        assertFalse(LinkRedial.startsOnDrop(kept = false, intended = false))
        // The failed try's own drop: before, it started the redial again at 1 min, a try every 80 s for two hours.
        assertFalse(LinkRedial.startsOnDrop(kept = true, intended = false, running = true))
    }

    @Test
    fun theGapsGrowFromAMinuteToFifteenThenThirtyAfterTwoHours() {
        val min = 60_000L
        assertEquals(listOf(1L, 2L, 5L, 5L, 10L).map { it * min }, (0..4).map { LinkRedial.delayBefore(it, it * min) })
        assertEquals(15 * min, LinkRedial.delayBefore(5, 40 * min))
        assertEquals(15 * min, LinkRedial.delayBefore(9, 119 * min))
        assertEquals(30 * min, LinkRedial.delayBefore(10, 121 * min))
    }

    @Test
    fun aWatchReportedAwayIsTriedAtMostEveryHalfHourAfterTheFirstTwoTries() {
        val min = 60_000L
        assertEquals(min, LinkRedial.delayBefore(0, 0, present = false))
        assertEquals(2 * min, LinkRedial.delayBefore(1, min, present = false))
        assertEquals(30 * min, LinkRedial.delayBefore(2, 3 * min, present = false))
        assertEquals("present or unknown: the normal gap", 5 * min, LinkRedial.delayBefore(2, 3 * min, present = true))
    }

    /** A watch that stays away backs off: 30 min, 1 h, 2 h, then at most 4 h; a new redial (after a connection) starts over. */
    @Test
    fun aWatchThatStaysAwayBacksOffToFourHours() {
        val min = 60_000L
        val hour = 60 * min
        assertEquals(listOf(30 * min, hour, 2 * hour, 4 * hour, 4 * hour, 4 * hour), (0..5).map { LinkRedial.delayBefore(2 + it, 3 * min, present = false, awayStreak = it) })
        // Not known and down for long: the same back-off; present (a stale presence) keeps its half hour.
        assertEquals(2 * hour, LinkRedial.delayBefore(12, 3 * hour, present = null, awayStreak = 2))
        assertEquals(30 * min, LinkRedial.delayBefore(12, 3 * hour, present = true, awayStreak = 2))
        assertTrue(LinkRedial.awayLong(2, 0, present = false))
        assertFalse(LinkRedial.awayLong(12, 3 * hour, present = true))
        assertFalse("not known, not down long", LinkRedial.awayLong(12, hour, present = null))

        // The redial's own count, as the coordinator keeps it: a day away has few tries.
        var t = 0L
        var n = 0
        var streak = 0
        val tries = mutableListOf<Long>()
        while (t < 24 * hour) {
            val wait = LinkRedial.delayBefore(n, t, present = false, awayStreak = streak)
            streak = if (LinkRedial.awayLong(n, t, present = false)) streak + 1 else 0
            n++
            t += wait + LinkRedial.WINDOW_MS
            tries += t
        }
        assertTrue("${tries.size} tries", tries.size in 9..12)
        assertTrue(tries.zipWithNext().all { (a, b) -> b - a <= LinkRedial.AWAY_MAX_MS + LinkRedial.WINDOW_MS })
    }

    /** The night of 28 Nov: down from 02:59 with presence still saying present. Tries all night, none more than 30 min apart. */
    @Test
    fun aSixHourDropGetsTriesAllNightAndFewerLater() {
        var t = 0L
        var n = 0
        val tries = mutableListOf<Long>()
        while (t < 6 * 60 * 60_000L) {
            t += LinkRedial.delayBefore(n++, t, present = true) + LinkRedial.WINDOW_MS
            tries += t
        }
        assertTrue(tries.size in 12..25)
        assertTrue(tries.zipWithNext().all { (a, b) -> b - a <= LinkRedial.LONGEST_MS + LinkRedial.WINDOW_MS })
        assertTrue("the first within 10 min", tries.count { it < 10 * 60_000L } >= 3)
    }

    @Test
    fun presenceIsAskedAgainAtTheThirdTryAndEveryFourthAfterUnlessTheWatchIsAway() {
        assertEquals(listOf(2, 6, 10), (0..11).filter { LinkRedial.rearmsPresence(it, present = true) })
        assertTrue("no event at all", LinkRedial.rearmsPresence(2, present = null))
        assertFalse("away: its return brings the event", LinkRedial.rearmsPresence(2, present = false))
    }

    @Test
    fun itStopsWhenBackNoLongerKeptOrLetGoAndWaitsWithBluetoothOffOrTheListHoldingBack() {
        fun step(kept: Boolean = true, connected: Boolean = false, letGo: Boolean = false, bt: Boolean? = true, admitted: Boolean = true) =
            LinkRedial.step(kept, connected, letGo, bt, admitted)
        assertEquals(Step.TRY, step())
        assertEquals("Bluetooth state unknown: try", Step.TRY, step(bt = null))
        assertEquals(Step.STOP, step(connected = true))
        assertEquals("forgotten or turned off", Step.STOP, step(kept = false))
        assertEquals("Disconnect pressed since the drop", Step.STOP, step(letGo = true))
        assertEquals(Step.WAIT, step(bt = false))
        assertEquals("a pairing, another watch chosen", Step.WAIT, step(admitted = false))
    }

    @Test
    fun theLogTextOfTheTimeDown() {
        assertEquals("1 min", LinkRedial.downText(60_000))
        assertEquals("25 min", LinkRedial.downText(25 * 60_000L))
        assertEquals("2 h 5 min", LinkRedial.downText(125 * 60_000L))
    }

    /** The coordinator runs it on the library's drop, and a connection that comes up ends it. */
    @Test
    fun theCoordinatorRedialsOnADropAndStopsWhenTheWatchIsBack() {
        val coordinator = java.io.File("src/main/java/io/github/excusemi/pulsesquared/pairing/CompanionDeviceCoordinator.kt").readText()
        val drop = coordinator.substringAfter("EventAction(\"Disconnect\")").substringBefore("EventAction(")
        assertTrue(drop.contains("onLinkDropped("))
        val back = coordinator.substringAfter("EventAction(\"ConnectionSetupComplete\")").substringBefore("EventAction(")
        assertTrue(back.contains("redials.remove("))
        assertTrue(coordinator.contains("LinkRedial.step("))
        // Each wait has its phone alarm (a sleeping phone does not run the app's own wait), and a running redial goes on.
        assertTrue(coordinator.contains("RedialAlarm.set("))
        assertTrue(coordinator.substringAfter("private fun onLinkDropped").substringBefore("fun onRedialAlarm").contains("running"))
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains(".pairing.RedialAlarmReceiver"))
        // The wait drops a poke left over from the try before it (anAlarmPokeLeftFromTheTryDoesNotSkipTheNextGap).
        assertTrue(coordinator.contains("LinkRedial.waitGap(poke, wait)"))
    }

    /**
     * A redial: "not connected in 30 s, next try in 2 min", 6 ms later try 2. The alarm of the gap
     * that ended went off during the try; its poke was still in the channel and ended the next wait at once.
     */
    @Test
    fun anAlarmPokeLeftFromTheTryDoesNotSkipTheNextGap() = kotlinx.coroutines.test.runTest {
        val poke = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        // During the try: the alarm of the gap just ended.
        poke.trySend(Unit)
        val start = testScheduler.currentTime
        assertFalse(LinkRedial.waitGap(poke, 2 * 60_000L))
        assertEquals("the whole gap", 2 * 60_000L, testScheduler.currentTime - start)
        // A poke during the wait (this gap's alarm, the person's ask) still ends it.
        val at = testScheduler.currentTime
        launch { kotlinx.coroutines.delay(30_000L); poke.trySend(Unit) }
        assertTrue(LinkRedial.waitGap(poke, 5 * 60_000L))
        assertEquals(30_000L, testScheduler.currentTime - at)
    }
}
