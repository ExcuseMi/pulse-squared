package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeUpMachineTest {
    private val alarm = Instant.parse("2026-11-27T05:45:00Z")
    private fun min(n: Long) = alarm + Duration.ofMinutes(n)
    private var proof: WakeUpProof = WakeUpProof.Sum(20, 22)
    private val m = WakeUpMachine(snoozes = 2) { proof }

    private fun ringing(w: Wake) = w.state as WakeState.Ringing

    @Test fun firesOnceAndNeverTwice() {
        val first = m.fire(Wake(), alarm, alarm).wake
        assertTrue(first.state is WakeState.Ringing)
        assertEquals(alarm, first.lastFired)
        // The same alarm again (a second broadcast, a restored alarm): nothing changes, also after the dismissal.
        assertSame(first, m.fire(first, alarm, min(1)).wake)
        val dismissed = m.proof(first, WakeUpProof.Sum(20, 22).submit(42), min(1)).wake
        assertTrue(dismissed.state is WakeState.Checking)
        assertSame(dismissed, m.fire(dismissed, alarm, min(2)).wake)
    }

    @Test fun aLateBroadcastDoesNotRing() {
        val step = m.fire(Wake(), alarm, min(45))
        assertEquals(WakeState.Idle, step.wake.state)
        assertEquals(alarm, step.missed)
    }

    @Test fun earlyWindowRingsOnAStrongSignOnly() {
        val early = m.window(Wake(), alarm, min(-15)).wake
        assertEquals(WakeState.Early(alarm), early.state)
        // The screen lighting up for a message is no sign of waking.
        assertSame(early, m.sign(early, min(-10), strong = false).wake)
        // A strong one never rings before the time.
        val seen = m.sign(early, min(-10), strong = true).wake
        assertTrue(seen.state is WakeState.Early)
        // The alarm at its time rings, also from the window's own deadline.
        for (w in listOf(early, seen)) assertTrue(m.tick(w, alarm).wake.state is WakeState.Ringing)
    }

    @Test fun twoKindsOfSignInTheWindowAreLikelyUpAndItStillRings() {
        val wm = WakeUpMachine(snoozes = 2) { proof }
        val early = wm.window(Wake(), alarm, min(-30)).wake
        // A message lighting the screen is no sign.
        assertSame(early, wm.sign(early, min(-20), strong = false).wake)
        // One kind of sign (the phone unlocked) is kept, a second kind within 15 min: likely up.
        val one = wm.sign(early, min(-14), strong = true, kind = SignKind.PHONE_USE).wake
        assertTrue(one.state is WakeState.Early)
        val step = wm.sign(one, min(-12), strong = true, kind = SignKind.PHONE_STEPS)
        assertEquals(min(-12), step.likely)
        assertTrue(step.wake.state is WakeState.Early)
        assertEquals(null, step.wake.lastFired)
        assertNull(step.record)
        assertTrue(wm.tick(step.wake, alarm).wake.state is WakeState.Ringing)
    }

    /** Alarm 08:00, window 07:30: the smart alarm stopped on the watch at 07:47 and nothing else. The alarm rings at 08:00. */
    @Test fun oneKindOfSignInTheWindowStillRings() {
        val wm = WakeUpMachine(snoozes = 2, watchConnected = true) { proof }
        var w = wm.window(Wake(), alarm, min(-30)).wake
        w = wm.sign(w, min(-13), strong = true, kind = SignKind.WATCH_BUTTON).wake
        // The same kind again is still one kind.
        w = wm.sign(w, min(-9), strong = true, kind = SignKind.WATCH_BUTTON).wake
        assertTrue(w.state is WakeState.Early)
        assertEquals(WakeState.Buzzing(alarm, alarm, true), wm.tick(w, alarm).wake.state)
    }

    /** Phone unlocked at 07:31 for the time, back to sleep; watch steps at 07:52 are too far apart: rings at 08:00. */
    @Test fun twoKindsTooFarApartStillRing() {
        val wm = WakeUpMachine(snoozes = 2, watchConnected = true) { proof }
        var w = wm.window(Wake(), alarm, min(-30)).wake
        w = wm.sign(w, min(-29), strong = true, kind = SignKind.PHONE_USE).wake
        w = wm.sign(w, min(-8), strong = true, kind = SignKind.WATCH_STEPS).wake
        assertEquals(setOf(SignKind.WATCH_STEPS), (w.state as WakeState.Early).seen.keys)
        assertTrue(wm.tick(w, alarm).wake.state is WakeState.Buzzing)
        // Phone in use at 07:55 pairs with the 07:52 steps: likely up.
        assertEquals(min(-5), wm.sign(w, min(-5), strong = true, kind = SignKind.PHONE_USE).likely)
    }

    @Test fun atTheTimeTheWatchBuzzesThenThePhoneRingsLoud() {
        val wm = WakeUpMachine(snoozes = 2, watchConnected = true) { proof }
        val early = wm.window(Wake(), alarm, min(-30), phone = true).wake
        val buzz = wm.tick(early, alarm).wake
        assertEquals(WakeState.Buzzing(alarm, alarm, true), buzz.state)
        assertEquals(alarm, buzz.lastFired)
        assertEquals(min(5), WakeUpMachine.deadline(buzz.state))
        // A message lighting the screen is no sign; not awake by 5 min after: the phone rings loud with the proof.
        assertSame(buzz, wm.sign(buzz, min(2), strong = false).wake)
        assertSame(buzz, wm.tick(buzz, min(4)).wake)
        val loud = wm.tick(buzz, min(5)).wake.state as WakeState.Ringing
        assertTrue(loud.loud)
        assertEquals(2, loud.snoozesLeft)
        // Stopped on the watch (a button) or the phone before that: the check after a stopped buzz, the phone silent for now.
        val up = wm.sign(buzz, min(2), strong = true).wake.state as WakeState.Checking
        assertTrue(up.afterBuzz)
        assertEquals(min(2), up.firstSign)
        assertEquals(up, wm.stop(buzz, min(2)).wake.state)
        // A stop means nothing while the phone rings: only the proof stops it.
        val ringing = wm.tick(buzz, min(5)).wake
        assertSame(ringing, wm.stop(ringing, min(6)).wake)
    }

    @Test fun watchOnlyBuzzesUntilStoppedOrTheCap() {
        val wm = WakeUpMachine(snoozes = 2, watchConnected = true) { proof }
        val buzz = wm.fire(Wake(), alarm, alarm, phone = false).wake
        assertEquals(WakeState.Buzzing(alarm, alarm, false), buzz.state)
        assertSame(buzz, wm.tick(buzz, min(5)).wake)
        val end = wm.tick(buzz, alarm + WakeUpMachine.CAP)
        assertEquals(WakeState.Idle, end.wake.state)
        assertEquals(WakeUpRecord(alarm, null), end.record)
        // No watch connected: the phone rings at once, for watch then phone and for watch only.
        val alone = WakeUpMachine(snoozes = 2) { proof }
        assertTrue(alone.fire(Wake(), alarm, alarm, phone = true).wake.state is WakeState.Ringing)
    }

    /** Watch-only alarm 05:45, the watch away overnight (or its battery empty): the phone rings at 05:45, never silence. */
    @Test fun watchOnlyWithoutAWatchRingsThePhone() {
        val alone = WakeUpMachine(snoozes = 2) { proof }
        val early = alone.window(Wake(), alarm, min(-30), phone = false).wake
        val rang = alone.tick(early, alarm).wake.state as WakeState.Ringing
        assertEquals(alarm, rang.since)
        assertEquals(2, rang.snoozesLeft)
        // The awake check's ring again, no watch: the phone too.
        val check = WakeUpMachine(snoozes = 2, awakeCheck = true) { proof }
        var w = check.proof(check.fire(Wake(), alarm, alarm, phone = false).wake, WakeUpProof.Sum(20, 22).submit(42), min(1)).wake
        w = check.tick(w, min(6)).wake
        assertTrue(check.tick(w, min(8)).wake.state is WakeState.Ringing)
    }

    @Test fun followingTheWatchNoSignInTheWindowRingsAtTheTime() {
        val wm = WakeUpMachine(snoozes = 2) { proof }
        val early = wm.window(Wake(), alarm, min(-30)).wake
        val rang = wm.tick(early, alarm).wake.state as WakeState.Ringing
        assertFalse(rang.stillInBed)
        assertEquals(2, rang.snoozesLeft)
        // A sign after the time is no sign in the window.
        assertSame(early, wm.sign(early, alarm, strong = true).wake)
    }

    @Test fun heavySleeperRingsOnPastTheCapUntilTheProof() {
        val hm = WakeUpMachine(snoozes = 2, heavySleeper = true) { proof }
        var w = hm.fire(Wake(), alarm, alarm).wake
        for (n in 1..6) {
            val step = hm.tick(w, alarm + WakeUpMachine.CAP.multipliedBy(n.toLong()))
            assertFalse(step.capped)
            assertNull(step.record)
            val r = ringing(step.wake)
            assertEquals(n, r.stretch)
            assertEquals(alarm + WakeUpMachine.CAP.multipliedBy(n.toLong()), r.since)
            w = step.wake
        }
        // Snoozes still count down, and the proof still ends it.
        w = hm.snooze(w, min(61)).wake
        assertEquals(1, (w.state as WakeState.Snoozed).snoozesLeft)
        w = hm.tick(w, min(70)).wake
        w = hm.proof(w, WakeUpProof.Sum(20, 22).submit(42), min(71)).wake
        assertTrue(w.state is WakeState.Checking)
    }

    @Test fun heavySleeperStillInBedRingsAgainWithoutALimit() {
        val hm = WakeUpMachine(snoozes = 2, heavySleeper = true) { proof }
        var w = hm.proof(hm.fire(Wake(), alarm, alarm).wake, WakeUpProof.Sum(20, 22).submit(42), min(1)).wake
        repeat(WakeUpMachine.MAX_RE_RINGS + 3) { i ->
            val t = min(6L + i * 10)
            w = hm.tick(w, t).wake
            assertTrue(ringing(w).stillInBed)
            assertEquals(i + 1, ringing(w).reRings)
            w = hm.proof(w, WakeUpProof.Sum(20, 22).submit(42), t).wake
        }
        // The gentle ring without an answer goes on too, at full volume from its second stretch.
        w = hm.tick(w, min(100)).wake
        val loud = hm.tick(w, min(110)).wake
        assertEquals(1, ringing(loud).stretch)
        assertTrue(ringing(loud).stillInBed)
    }

    @Test fun eachProofDismissesWhenComplete() {
        fun dismissedBy(p: WakeUpProof, done: (WakeUpProof) -> WakeUpProof): Boolean {
            proof = p
            val w = m.fire(Wake(), alarm, alarm).wake
            return m.proof(w, done(p), min(1)).wake.state is WakeState.Checking
        }
        // Walked steps end the morning: no check after them, you count as up.
        proof = WakeUpProof.Steps(20)
        val walked = m.proof(m.fire(Wake(), alarm, alarm).wake, WakeUpProof.Steps(20, 20), min(1))
        assertEquals(WakeState.Idle, walked.wake.state)
        assertEquals(WakeUpRecord(alarm, min(1)), walked.record)
        assertEquals(alarm, walked.awake)
        assertTrue(dismissedBy(WakeUpProof.WatchButton(3)) { (it as WakeUpProof.WatchButton).press().press().press() })
        assertTrue(dismissedBy(WakeUpProof.Upright()) { WakeUpProof.Upright(alarm).sample(alarm + Duration.ofSeconds(10), true) })
        assertTrue(dismissedBy(WakeUpProof.Sum(3, 4)) { (it as WakeUpProof.Sum).submit(7) })
        assertFalse(dismissedBy(WakeUpProof.Sum(3, 4)) { (it as WakeUpProof.Sum).submit(8) })
        proof = WakeUpProof.Steps(20)
        assertTrue(m.proof(m.fire(Wake(), alarm, alarm).wake, WakeUpProof.Steps(20, 19), min(1)).wake.state is WakeState.Ringing)
    }

    @Test fun progressIsKeptAndStaleReadingsIgnored() {
        proof = WakeUpProof.Steps(20)
        val w = m.fire(Wake(), alarm, alarm).wake
        val seven = m.proof(w, WakeUpProof.Steps(20, 7), min(1)).wake
        assertEquals(WakeUpProof.Steps(20, 7), ringing(seven).proof)
        // A reading of another proof (from a ringing before) changes nothing.
        assertSame(seven, m.proof(seven, WakeUpProof.Steps(30, 30), min(1)).wake)
        assertSame(seven, m.proof(seven, WakeUpProof.WatchButton(1, 1), min(1)).wake)
    }

    @Test fun upright() {
        val start = Instant.parse("2026-01-01T00:00:00Z")
        val held = WakeUpProof.Upright().sample(start, true)
        assertFalse(held.sample(start.plusSeconds(9), true).complete)
        assertEquals(9_000, held.sample(start.plusSeconds(9), true).heldMs)
        assertFalse(held.sample(start.plusSeconds(10), false).complete)
        assertTrue(held.sample(start.plusSeconds(10), true).complete)
    }

    @Test fun snoozeIsLimitedAndHappensOnce() {
        var w = m.fire(Wake(), alarm, alarm).wake
        w = m.snooze(w, min(1)).wake
        val snoozed = w.state as WakeState.Snoozed
        assertEquals(min(10), snoozed.until)
        assertEquals(1, snoozed.snoozesLeft)
        // A second tap while snoozed does nothing.
        assertSame(w, m.snooze(w, min(1)).wake)
        // Not before its end.
        assertSame(w, m.tick(w, min(5)).wake)
        w = m.tick(w, min(10)).wake
        assertEquals(1, ringing(w).snoozesLeft)
        w = m.tick(m.snooze(w, min(11)).wake, min(20)).wake
        assertEquals(0, ringing(w).snoozesLeft)
        // None left: Snooze does nothing.
        assertSame(w, m.snooze(w, min(21)).wake)
    }

    @Test fun ringingStopsAtTheCap() {
        val w = m.fire(Wake(), alarm, alarm).wake
        assertSame(w, m.tick(w, min(9)).wake)
        val step = m.tick(w, min(10))
        assertEquals(WakeState.Idle, step.wake.state)
        assertTrue(step.capped)
        assertEquals(WakeUpRecord(alarm, null), step.record)
        assertEquals(alarm + WakeUpMachine.CAP, WakeUpMachine.deadline(w.state))
    }

    private fun dismissedAt(n: Long): Wake = m.proof(m.fire(Wake(), alarm, alarm).wake, WakeUpProof.Sum(20, 22).submit(42), min(n)).wake

    @Test fun upWhenSignsKeepComing() {
        var w = dismissedAt(1)
        w = m.sign(w, min(4), strong = true).wake
        w = m.sign(w, min(8), strong = false).wake
        w = m.sign(w, min(12), strong = true).wake
        assertSame(w, m.tick(w, min(15)).wake)
        val end = m.tick(w, min(16))
        assertEquals(WakeState.Idle, end.wake.state)
        assertEquals(WakeUpRecord(alarm, min(4)), end.record)
    }

    @Test fun noSignForFiveMinutesRingsAgainGently() {
        var w = dismissedAt(1)
        w = m.sign(w, min(3), strong = true).wake
        assertEquals(min(8), WakeUpMachine.deadline(w.state))
        assertSame(w, m.tick(w, min(7)).wake)
        w = m.tick(w, min(8)).wake
        val again = ringing(w)
        assertTrue(again.stillInBed)
        assertEquals(0, again.snoozesLeft)
        assertEquals(1, again.reRings)
        // "Still in bed?" cannot be snoozed.
        assertSame(w, m.snooze(w, min(9)).wake)
        // Proven again: a new check, the morning is recorded at its end with the new first sign.
        w = m.proof(w, WakeUpProof.Sum(20, 22).submit(42), min(9)).wake
        w = m.sign(w, min(10), strong = true).wake
        w = m.sign(w, min(14), strong = true).wake
        w = m.sign(w, min(19), strong = true).wake
        assertEquals(WakeUpRecord(alarm, min(10)), m.tick(w, min(24)).record)
    }

    @Test fun afterTwoReRingsTheCheckGivesUp() {
        var w = dismissedAt(1)
        repeat(WakeUpMachine.MAX_RE_RINGS) { i ->
            w = m.tick(w, min(6L + i * 10)).wake
            assertTrue(ringing(w).stillInBed)
            w = m.proof(w, WakeUpProof.Sum(20, 22).submit(42), min(6L + i * 10)).wake
        }
        val last = m.tick(w, min(40))
        assertEquals(WakeState.Idle, last.wake.state)
        assertEquals(WakeUpRecord(alarm, null), last.record)
    }

    @Test fun choosingFallsBackToASum() {
        assertEquals(WakeUpProof.Steps(20), WakeUpProof.choose(ProofKind.STEPS, 20, 3, canSteps = true, canUpright = true, watchConnected = true))
        assertTrue(WakeUpProof.choose(ProofKind.STEPS, 20, 3, canSteps = false, canUpright = true, watchConnected = true) is WakeUpProof.Sum)
        assertTrue(WakeUpProof.choose(ProofKind.UPRIGHT, 20, 3, canSteps = true, canUpright = false, watchConnected = true) is WakeUpProof.Sum)
        assertEquals(WakeUpProof.WatchButton(3), WakeUpProof.choose(ProofKind.WATCH_BUTTON, 20, 3, canSteps = true, canUpright = true, watchConnected = true))
        assertTrue(WakeUpProof.choose(ProofKind.WATCH_BUTTON, 20, 3, canSteps = true, canUpright = true, watchConnected = false) is WakeUpProof.Sum)
        val sum = WakeUpProof.Sum.random(Random(1))
        assertTrue(sum.a in 12..49 && sum.b in 12..49)
    }

    @Test fun keptStateReadsBack() {
        val states = listOf(
            Wake(), Wake(WakeState.Early(alarm), null),
            Wake(WakeState.Ringing(alarm, min(1), WakeUpProof.Steps(20, 4), 1, false, 0), alarm),
            Wake(WakeState.Ringing(alarm, min(1), WakeUpProof.Sum(13, 29), 0, true, 2), alarm),
            Wake(WakeState.Ringing(alarm, min(1), WakeUpProof.WatchButton(3, 1), 2), alarm),
            Wake(WakeState.Ringing(alarm, min(1), WakeUpProof.Upright(), 2), alarm),
            Wake(WakeState.Snoozed(alarm, min(10), 1), alarm),
            Wake(WakeState.Checking(alarm, min(2), min(4), min(3), 1), alarm),
            Wake(WakeState.Checking(alarm, min(2), min(2), null, 0), alarm),
            Wake(WakeState.Ringing(alarm, min(41), WakeUpProof.Steps(20, 4), 1, true, 3, stretch = 4), alarm),
            Wake(WakeState.Asking(alarm, min(0)), alarm), Wake(WakeState.Asking(alarm, min(1), phone = false), alarm),
            Wake(WakeState.Checking(alarm, min(1), min(1), min(1), 1, afterBuzz = true), alarm),
            Wake(WakeState.Ringing(alarm, min(6), WakeUpProof.Sum(20, 22), 0, stillInBed = true, reRings = 1, afterBuzz = true), alarm),
            Wake(WakeState.Early(alarm, phone = false), null),
            Wake(WakeState.Early(alarm, true, mapOf(SignKind.PHONE_USE to min(-20), SignKind.WATCH_STEPS to min(-18))), null),
            Wake(WakeState.Buzzing(alarm, min(0), true), alarm),
            Wake(WakeState.Buzzing(alarm, min(1), false), alarm),
            Wake(WakeState.Ringing(alarm, min(5), WakeUpProof.Sum(13, 29), 2, loud = true), alarm),
        )
        for (w in states) assertEquals(w, WakeCodec.decode(WakeCodec.encode(w)))
        // A state kept by the version before: the first stretch.
        val ms = alarm.toEpochMilli()
        // One that took you for up before the alarm's time: dropped, and the alarm rings.
        val before = min(-15).toEpochMilli()
        for (old in listOf("$ms|check,$ms,$before,$before,$before,0,1,0", "$ms|awake,$ms,$before,${min(45).toEpochMilli()},$before")) {
            val w = WakeCodec.decode(old)
            assertEquals(WakeState.Idle, w.state)
            assertTrue(m.fire(w, alarm, alarm).wake.state is WakeState.Ringing)
        }
        assertEquals(Wake(WakeState.Ringing(alarm, alarm, WakeUpProof.Sum(1, 2), 2, false, 0), alarm), WakeCodec.decode("$ms|ring,$ms,$ms,2,0,0,sum:1:2"))
        assertEquals(Wake(WakeState.Checking(alarm, alarm, alarm, null, 1), alarm), WakeCodec.decode("$ms|check,$ms,$ms,$ms,-,1"))
        assertEquals(Wake(), WakeCodec.decode("garbage"))
        assertEquals(Wake(), WakeCodec.decode(null))
    }

    @Test fun historyKeepsThirtyDaysAndOnePerAlarm() {
        val now = min(60)
        val old = WakeUpRecord(alarm - Duration.ofDays(31), null)
        val kept = keepHistory(listOf(old, WakeUpRecord(alarm, min(7)), WakeUpRecord(alarm, min(9))), now)
        assertEquals(listOf(WakeUpRecord(alarm, min(7))), kept)
        assertEquals(kept, WakeCodec.history(WakeCodec.history(kept)))
        assertNull(WakeCodec.history("x,1").firstOrNull())
    }

    @Test fun weekLine() {
        val now = java.time.ZonedDateTime.parse("2026-11-27T12:00:00+01:00[Europe/Brussels]")
        fun day(d: Int) = java.time.ZonedDateTime.parse("2026-11-${d}T06:45:00+01:00[Europe/Brussels]").toInstant()
        val records = listOf(
            WakeUpRecord(day(20), day(20) + Duration.ofMinutes(30)), // last week
            WakeUpRecord(day(24), day(24) + Duration.ofMinutes(4)),
            WakeUpRecord(day(25), day(25) + Duration.ofMinutes(10)),
            WakeUpRecord(day(26), null),
        )
        assertEquals(WakeWeek(3, 2, 7), wakeWeek(records, now))
        assertEquals(WakeWeek(0, 0, null), wakeWeek(emptyList(), now))
    }

    @Test fun stepsThatAreNeverCountedBecomeASum() {
        val at = java.time.Instant.parse("2026-11-28T07:05:00Z")
        val ringing = Wake(WakeState.Ringing(at, at, WakeUpProof.Steps(20), 0))
        assertTrue((m.stuck(ringing).wake.state as WakeState.Ringing).proof is WakeUpProof.Sum)
        val counting = Wake(WakeState.Ringing(at, at, WakeUpProof.Steps(20, 3), 0))
        assertEquals(counting, m.stuck(counting).wake)
    }

    @Test fun turnOffStopsAnyAlarmForTheMorning() {
        val at = java.time.Instant.parse("2026-11-28T07:05:00Z")
        val ringing = Wake(WakeState.Ringing(at, at, WakeUpProof.Steps(20), 0, stillInBed = true), at)
        // Held on the screen, "Still in bed?" stops but its check goes on; remote help stops everything.
        assertTrue(m.turnOff(ringing, at.plusSeconds(60)).wake.state is WakeState.Checking)
        val off = m.turnOff(ringing, at.plusSeconds(60), remote = true)
        assertEquals(WakeState.Idle, off.wake.state)
        assertEquals(WakeUpRecord(at, null), off.record)
        assertEquals(at, off.awake)
        assertEquals(Wake(), m.turnOff(Wake(), at).wake)
    }
}
