package io.github.excusemi.pulsesquared.session

import io.github.excusemi.pulsesquared.session.LinkRedial.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import kotlinx.coroutines.launch
import org.junit.Test

/**
 * A kept watch whose link dropped and that does not come back by itself is connected by the app: 1, 2, 5, 5 and 10 min
 * after the drop, then every 10 min while it was seen in the last 3 h (else every 15 min and after two hours every 30,
 * away longer), until it is back, no longer kept or let go.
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
    fun theGapsGrowFromAMinuteToTenWhileRecentThenFifteenAndThirty() {
        val min = 60_000L
        val hour = 60 * min
        assertEquals(listOf(1L, 2L, 5L, 5L, 10L).map { it * min }, (0..4).map { LinkRedial.delayBefore(it, it * min) })
        assertEquals("seen in the last 3 h: at most 10 min", 10 * min, LinkRedial.delayBefore(5, 40 * min))
        assertEquals(10 * min, LinkRedial.delayBefore(10, 121 * min))
        assertEquals("battery saver: the old gap", 15 * min, LinkRedial.delayBefore(5, 40 * min, saver = true))
        assertEquals(30 * min, LinkRedial.delayBefore(10, 121 * min, saver = true))
        assertEquals("not seen for 3 h", 30 * min, LinkRedial.delayBefore(20, 3 * hour))
    }

    @Test
    fun aWatchReportedAwayIsTriedEveryTenMinutesWhileRecentHalfHourLater() {
        val min = 60_000L
        val hour = 60 * min
        assertEquals(min, LinkRedial.delayBefore(0, 0, present = false))
        assertEquals(2 * min, LinkRedial.delayBefore(1, min, present = false))
        assertEquals("away, recent: the normal gap", 5 * min, LinkRedial.delayBefore(2, 3 * min, present = false))
        assertEquals(10 * min, LinkRedial.delayBefore(5, 38 * min, present = false, awayStreak = 1))
        assertFalse(LinkRedial.awayLong(5, 38 * min, present = false))
        assertEquals("battery saver: half an hour", 30 * min, LinkRedial.delayBefore(2, 3 * min, present = false, saver = true))
        assertEquals("away 3 h: half an hour", 30 * min, LinkRedial.delayBefore(20, 3 * hour, present = false))
        assertEquals("present or unknown: the normal gap", 5 * min, LinkRedial.delayBefore(2, 3 * min, present = true))
    }

    /** A watch that stays away backs off: 30 min, 1 h, 2 h, then at most 4 h; a new redial (after a connection) starts over. */
    @Test
    fun aWatchThatStaysAwayBacksOffToFourHours() {
        val min = 60_000L
        val hour = 60 * min
        assertEquals(listOf(30 * min, hour, 2 * hour, 4 * hour, 4 * hour, 4 * hour), (0..5).map { LinkRedial.delayBefore(2 + it, 4 * hour, present = false, awayStreak = it) })
        assertEquals("battery saver, recent", hour, LinkRedial.delayBefore(3, 3 * min, present = false, awayStreak = 1, saver = true))
        // Not known and down for long: the same back-off; present (a stale presence) keeps its half hour.
        assertEquals(2 * hour, LinkRedial.delayBefore(12, 3 * hour, present = null, awayStreak = 2))
        assertEquals(30 * min, LinkRedial.delayBefore(12, 3 * hour, present = true, awayStreak = 2))
        assertTrue(LinkRedial.awayLong(2, 4 * hour, present = false))
        assertFalse("recent", LinkRedial.awayLong(2, 0, present = false))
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
        // About 18 in the first 3 h (every 10 min), then 30 min, 1 h, 2 h, 4 h.
        assertTrue("${tries.size} tries", tries.size in 20..32)
        assertTrue(tries.filter { it < 3 * hour }.zipWithNext().all { (a, b) -> b - a <= LinkRedial.RECENT_CAP_MS + LinkRedial.WINDOW_MS })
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
        assertTrue(tries.size in 12..32)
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
        assertTrue(coordinator.contains("LinkRedial.waitUntil(poke, cut, { plan.dueAt }, clock, first)"))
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

    /**
     * 12-19, the watch on its charger, reported away: dropped 12:05, tries at 12:07, 12:12 and 12:43 failed (status
     * 0x93, an ordinary failure). The next try was set an hour later and it came back by itself at 13:37. Now the next
     * try is within 10 min, and so on while the watch was seen in the last 3 h; only after that the gaps grow.
     */
    @Test
    fun failuresAt1243LeadToTheNextTryWithinTenMinutes() {
        val clock = io.github.excusemi.pulsesquared.multiwatch.harness.FakeClock(startMs = 0)
        fun at(h: Int, m: Int, s: Int = 0) = ((h * 60 + m) * 60 + s) * 1000L
        clock.advance(at(12, 5, 6) - clock.now())
        val plan = LinkRedial.Plan(clock.now())
        val min = 60_000L
        // As the coordinator ran them: a try, its 30 s window, then the plan of the next wait.
        for ((tryAt, busyFloor) in listOf(at(12, 7, 6) to 5 * min, at(12, 12, 47) to 10 * min, at(12, 43, 28) to 0L)) {
            clock.advance(tryAt - clock.now())
            plan.tried()
            clock.advance(LinkRedial.WINDOW_MS + 10_000)
            val wait = plan.nextWait(clock.now(), present = false, saver = false, busyGapMs = busyFloor)
            assertTrue("after the try at $tryAt: $wait ms", wait <= 10 * min)
        }
        // The rest of the outage: never more than 10 min apart until 3 h after the drop.
        val tries = mutableListOf<Long>()
        while (clock.now() < at(15, 0)) {
            clock.advance(plan.nextWait(clock.now(), present = false, saver = false))
            plan.tried()
            tries += clock.now()
            clock.advance(LinkRedial.WINDOW_MS)
        }
        assertTrue(tries.zipWithNext().all { (a, b) -> b - a <= 10 * min + LinkRedial.WINDOW_MS })
        // Unseen for 3 h: the away back-off (30 min, then longer).
        clock.advance(at(15, 10) - clock.now())
        assertEquals(30 * min, plan.nextWait(clock.now(), present = false, saver = false))
        assertEquals(60 * min, plan.nextWait(clock.now(), present = false, saver = false))
    }

    /** A presence event counts as seeing the watch: a back-off of hours starts over at the 10 min cap. */
    @Test
    fun aPresenceEventStartsTheBackOffOver() {
        val hour = 60 * 60_000L
        val plan = LinkRedial.Plan(droppedAt = 0, firstTry = 10)
        assertEquals(30 * 60_000L, plan.nextWait(5 * hour, present = false, saver = false))
        assertEquals(hour, plan.nextWait(5 * hour, present = false, saver = false))
        plan.presenceAppeared(6 * hour)
        assertEquals(10 * 60_000L, plan.nextWait(6 * hour + 60_000L, present = false, saver = false))
    }

    /** A try that only joined a running attempt: neither it nor the wait before it counts, the same wait comes again. */
    @Test
    fun aJoinedTryRepeatsItsWait() {
        val hour = 60 * 60_000L
        val plan = LinkRedial.Plan(droppedAt = 0, firstTry = 10)
        assertEquals(30 * 60_000L, plan.nextWait(5 * hour, present = false, saver = false))
        plan.tried()
        assertEquals(hour, plan.nextWait(6 * hour, present = false, saver = false))
        assertEquals(11, plan.tried())
        plan.joined()
        assertEquals(11, plan.n)
        assertEquals("the same wait", hour, plan.nextWait(7 * hour, present = false, saver = false))
        plan.tried()
        assertEquals("a try of its own: the next step", 2 * hour, plan.nextWait(8 * hour, present = false, saver = false))
        // Early gaps the same way.
        val early = LinkRedial.Plan(droppedAt = 0)
        early.nextWait(0, present = true, saver = false)
        early.tried()
        early.joined()
        assertEquals(60_000L, early.nextWait(60_000L, present = true, saver = false))
    }

    /**
     * Fable review: the app's own presence re-arm (every fourth try) brings an event; counted as a sighting it reset
     * the back-off, so a watch that is really gone was tried every 10 min forever. Its echo counts for nothing.
     */
    @Test
    fun theEchoOfTheAppsOwnReArmIsNoSighting() {
        val min = 60_000L
        val hour = 60 * min
        val plan = LinkRedial.Plan(droppedAt = 0, firstTry = 10)
        val t = 5 * hour
        assertEquals(30 * min, plan.nextWait(t, present = null, saver = false))
        plan.dueAt = t + hour
        plan.rearmed(t)
        assertFalse("its echo 40 s later", plan.presenceAppeared(t + 40_000))
        assertEquals(t + hour, plan.dueAt)
        assertEquals("the back-off goes on", hour, plan.nextWait(t + min, present = null, saver = false))
        // A real event later (after the echo window): seen, the wait is cut, the cap applies.
        assertTrue(plan.presenceAppeared(t + 3 * min))
        assertEquals(t + 13 * min, plan.dueAt)
        assertEquals(10 * min, plan.nextWait(t + 4 * min, present = null, saver = false))
    }

    /** The redial's wait reads its end again when a cut wakes it, and a poke still ends it at once. */
    @Test
    fun theWaitEndsAtItsNewEndAfterACut() = kotlinx.coroutines.test.runTest {
        val poke = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        val cut = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        var due = 4 * 60 * 60_000L
        poke.trySend(Unit)
        val start = testScheduler.currentTime
        launch { kotlinx.coroutines.delay(60_000L); due = start + 11 * 60_000L; cut.trySend(Unit) }
        assertFalse(LinkRedial.waitUntil(poke, cut, { due }, { testScheduler.currentTime }))
        assertEquals("ended at the new end", 11 * 60_000L, testScheduler.currentTime - start)
        due = testScheduler.currentTime + 60 * 60_000L
        launch { kotlinx.coroutines.delay(30_000L); poke.trySend(Unit) }
        assertTrue(LinkRedial.waitUntil(poke, cut, { due }, { testScheduler.currentTime }))
    }

    @Test fun fromTheThirdTryOnATryIsOneAttemptUnlessTheWatchIsAskedForOrSeen() {
        val now = 1_795_551_600_000L
        val plan = LinkRedial.Plan(now)
        fun ms(n: Int, alone: Boolean = false) = plan.Window(n, alone).run { ms().also { attempt() } }
        val full = LinkRedial.WINDOW_MS; val one = LinkRedial.ONE_ATTEMPT_MS
        assertEquals(listOf(full, full, one, one), (0..3).map { ms(it) })
        assertEquals("nothing else brings it back", full, ms(7, alone = true))
        plan.ask()
        assertEquals("the ask, once", listOf(full, one), List(2) { ms(7) })
        // The event after the app's own re-arm is no sighting: the next try is not longer for it (a try that runs is
        // joined by its connect: RedialWindowTest).
        plan.rearmed(now)
        plan.presenceAppeared(now + 1_000)
        assertEquals(one, ms(7))
        plan.presenceAppeared(now + LinkRedial.REARM_ECHO_MS + 1_000)
        assertEquals(full, ms(7))
        // Tries that could not dial are none of the first two.
        val held = LinkRedial.Plan(now)
        held.notDialled(); held.notDialled()
        assertEquals(listOf(full, full, one), (2..4).map { held.Window(it, false).ms() })
    }
}
