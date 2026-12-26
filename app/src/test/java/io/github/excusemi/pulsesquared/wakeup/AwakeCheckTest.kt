package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The awake check: an hour after the alarm is stopped, "Are you awake?" when no sign of being up comes, the alarm again without an answer. */
class AwakeCheckTest {
    private val alarm = Instant.parse("2026-12-02T07:00:00Z")
    private fun min(n: Long) = alarm + Duration.ofMinutes(n)
    private fun sec(n: Long) = alarm + Duration.ofSeconds(n)
    private val sum = WakeUpProof.Sum(20, 22)
    private val m = WakeUpMachine(snoozes = 2, watchFirst = true, awakeCheck = true) { sum }
    private val watch = WakeUpMachine(snoozes = 2, watchFirst = true, watchConnected = true, awakeCheck = true) { sum }
    private val off = WakeUpMachine(snoozes = 2, watchFirst = true) { sum }

    private fun check(w: Wake) = w.state as WakeState.AwakeCheck

    /** Rang at the time and stopped with the sum at [at]. */
    private fun stoppedWithSum(machine: WakeUpMachine = m, at: Instant = min(2)): Wake {
        val rang = machine.fire(Wake(), alarm, alarm).wake
        return machine.proof(rang, sum.submit(42), at).wake
    }

    @Test fun aClearSignOfBeingUpEndsTheCheck() {
        val w = stoppedWithSum()
        val c = check(w)
        assertEquals(min(2), c.stopped)
        assertEquals(min(62), c.until)
        assertEquals(min(7), WakeUpMachine.deadline(c))
        // Right after the stop a sign may come from the stopping itself: it only restarts the quiet stretch.
        val settling = m.sign(w, sec(2 * 60 + 30), strong = true).wake
        assertEquals(sec(7 * 60 + 30), WakeUpMachine.deadline(settling.state))
        // Later one strong sign (new watch steps) means up: the check ends, it never asks.
        val up = m.sign(settling, min(4), strong = true, kind = SignKind.WATCH_STEPS)
        assertEquals(WakeState.Idle, up.wake.state)
        assertEquals(WakeUpRecord(alarm, min(2)), up.record)
        assertEquals(listOf(WakeTransition.AWAKE_CHECK_CONFIRMED to "SIGN"),
            WakeTransitions.of(settling.state, WakeEvent.Sign(true), up.wake.state))
        // The screen lighting up for a message is no sign.
        assertSame(w, m.sign(w, min(4), strong = false).wake)
    }

    @Test fun usingThePhoneInBedIsNoSign() {
        // Turned off by holding the button, then on the phone in bed: the phone is no sign in the check (12-19), the
        // question comes 5 min after the stop.
        val rang = m.fire(Wake(), alarm, alarm).wake
        val held = m.turnOff(rang, min(1)).wake
        val look = m.sign(held, min(3), strong = true, kind = SignKind.PHONE_USE)
        assertSame(held, look.wake)
        assertEquals(min(6), WakeUpMachine.deadline(look.wake.state))
        assertSame(held, m.sign(held, min(5), strong = true, kind = SignKind.PHONE_USE).wake)
    }

    @Test fun oneUnlockDoesNotAnswerTheQuestion() {
        val asked = m.tick(stoppedWithSum(), min(7)).wake
        val look = m.sign(asked, min(8), strong = true, kind = SignKind.PHONE_USE).wake
        // The question stands: no answer in its 2 min rings again.
        assertEquals(min(7), check(look).asked)
        assertTrue(m.tick(look, min(9)).wake.state is WakeState.Ringing)
    }

    @Test fun quietThenAnsweredOnThePhone() {
        val w = stoppedWithSum()
        assertSame(w, m.tick(w, min(6)).wake)
        val asked = m.tick(w, min(7)).wake
        assertEquals(min(7), check(asked).asked)
        assertEquals(min(9), WakeUpMachine.deadline(asked.state))
        // "I'm awake" ends the check for this wake-up: no more questions.
        val step = m.answer(asked, min(8))
        val answered = step.wake
        assertEquals(WakeState.Idle, answered.state)
        assertEquals(WakeUpRecord(alarm, min(2)), step.record)
        assertNull(WakeUpMachine.deadline(answered.state))
        for (t in 9L..70L) assertSame(answered, m.tick(answered, min(t)).wake)
        assertEquals(listOf(WakeTransition.AWAKE_CHECK_CONFIRMED to "ANSWER"), WakeTransitions.of(asked.state, WakeEvent.Answer, answered.state))
        // A second tap does nothing; an answer while not asked does nothing.
        assertSame(answered, m.answer(answered, min(8)).wake)
        val notAsked = stoppedWithSum()
        assertSame(notAsked, m.answer(notAsked, min(3)).wake)
    }

    @Test fun dontAskAgainThisMorningEndsTheCheckWithoutProof() {
        val rang = m.fire(Wake(), alarm, alarm).wake
        val held = m.turnOff(rang, min(1)).wake
        val asked = m.tick(held, min(6)).wake
        val step = m.noMoreAsks(asked)
        assertEquals(WakeState.Idle, step.wake.state)
        // No proof of being up: the morning keeps no up time (none was seen), and Automations get no "confirmed".
        assertEquals(WakeUpRecord(alarm, null), step.record)
        assertEquals(emptyList<Any>(), WakeTransitions.of(asked.state, WakeEvent.NoMoreAsks, step.wake.state))
        for (t in 7L..70L) assertSame(step.wake, m.tick(step.wake, min(t)).wake)
        assertEquals("Wake-up: awake check ended: don't ask again this morning (60 s after \"Are you awake?\" at 07:06); " +
            "no proof of being up, the morning keeps no up time",
            CheckLog.line(asked.state, step.wake.state, WakeEvent.NoMoreAsks, min(7)) { it.toString().substring(11, 16) })
    }

    /**
     * The buzz stopped on the watch at 07:34:37 (the first sign), quiet for 5 min: asked at 07:39:37 with the hour
     * until 08:34:37; "Don't ask again" 35 s later. The log says it was the tap that ended it, and where the up time comes from.
     */
    @Test fun dontAskAgainRightAfterTheQuestionSaysWhyItEnded() {
        val w = WakeUpMachine(snoozes = 2, watchFirst = true, watchConnected = true, awakeCheck = true) { sum }
        val stop = sec(34 * 60 + 37)
        val stopped = w.stop(w.fire(Wake(), alarm, alarm).wake, stop).wake
        val asked = w.tick(stopped, stop + WakeUpMachine.QUIET).wake
        assertEquals(stop + WakeUpMachine.QUIET, check(asked).asked)
        // The question had its whole 2 min before the hour's end.
        assertTrue(check(asked).asked!! + WakeUpMachine.ANSWER <= check(asked).until)
        val tap = stop + WakeUpMachine.QUIET + Duration.ofSeconds(35)
        val step = w.noMoreAsks(asked)
        assertEquals(WakeUpRecord(alarm, stop), step.record)
        assertEquals("Wake-up: awake check ended: don't ask again this morning (35 s after \"Are you awake?\" at 07:39); " +
            "no proof of being up, the morning keeps the first sign at 07:34",
            CheckLog.line(asked.state, step.wake.state, WakeEvent.NoMoreAsks, tap) { it.toString().substring(11, 16) })
    }

    @Test fun theHourEndingWithoutRoomForAnAnswerSaysSo() {
        val c = check(stoppedWithSum())
        val late = Wake(c.copy(lastSign = min(56)), alarm)
        val end = m.tick(late, min(62))
        assertEquals("Wake-up: awake check ended at 08:02, up since 07:02; no question at 08:01: under 2 min left to answer before the hour's end",
            CheckLog.line(late.state, end.wake.state, WakeEvent.Tick, min(62)) { it.toString().substring(11, 16) })
    }

    @Test fun answeredByASignOfBeingUp() {
        val asked = m.tick(stoppedWithSum(), min(7)).wake
        // The screen lighting up (for the question itself or a message) is no answer.
        assertSame(asked, m.sign(asked, min(7) + Duration.ofSeconds(5), strong = false).wake)
        val answered = m.sign(asked, min(8), strong = true).wake
        assertEquals(WakeState.Idle, answered.state)
    }

    @Test fun answeredOnTheWatch() {
        // Woken by the watch's buzz, stopped on the watch: the watch's button press is a strong sign, so it answers.
        val buzzing = watch.fire(Wake(), alarm, alarm, phone = false).wake
        val stopped = watch.sign(buzzing, min(1), strong = true).wake
        val c = check(stopped)
        assertEquals(min(61), c.until)
        assertEquals(false, c.phone)
        val asked = watch.tick(stopped, min(6)).wake
        assertNotNull(check(asked).asked)
        val answered = watch.sign(asked, min(7), strong = true).wake
        assertEquals(WakeState.Idle, answered.state)
    }

    @Test fun noAnswerRingsAgainThenTheCheckGoesOnAndAsksAgainLater() {
        val asked = m.tick(stoppedWithSum(), min(7)).wake
        assertSame(asked, m.tick(asked, sec(7 * 60 + 119)).wake)
        // No answer in 2 minutes: the phone rings again as at its time, without snoozes.
        val again = m.tick(asked, min(9)).wake
        val r = again.state as WakeState.Ringing
        assertEquals(min(9), r.since)
        assertEquals(0, r.snoozesLeft)
        assertEquals(min(62), r.awakeUntil)
        assertSame(again, m.snooze(again, min(10)).wake)
        // Stopped with the proof: the check goes on until the same hour's end.
        val back = m.proof(again, sum.submit(42), min(11)).wake
        val c = check(back)
        assertEquals(min(62), c.until)
        assertEquals(min(11), c.stopped)
        // Quiet again: asked again, and again no answer rings again.
        val asked2 = m.tick(back, min(16)).wake
        assertEquals(min(16), check(asked2).asked)
        assertTrue(m.tick(asked2, min(18)).wake.state is WakeState.Ringing)
    }

    @Test fun noAnswerWithTheWatchBuzzesFirstAsAtItsTime() {
        val w = watch.sign(watch.fire(Wake(), alarm, alarm, phone = true).wake, min(1), strong = true).wake
        val asked = watch.tick(w, min(6)).wake
        val again = watch.tick(asked, min(8)).wake.state as WakeState.Buzzing
        assertEquals(true, again.phone)
        assertEquals(min(61), again.awakeUntil)
        // Still not awake: the phone rings loud, without snoozes, still in the hour.
        val loud = watch.tick(Wake(again, alarm), min(13)).wake.state as WakeState.Ringing
        assertTrue(loud.loud)
        assertEquals(0, loud.snoozesLeft)
        assertEquals(min(61), loud.awakeUntil)
        // Stopped on the watch while it buzzes: back in the check.
        val stopped = watch.stop(Wake(again, alarm), min(9)).wake
        assertEquals(min(61), check(stopped).until)
    }

    @Test fun theHourEndsOnlyWhenNotAsking() {
        val c = check(stoppedWithSum())
        val w = Wake(c.copy(lastSign = min(58)), alarm)
        // Quiet from 58 would ask at 63, after the hour: the hour ends first.
        assertEquals(min(62), WakeUpMachine.deadline(w.state))
        assertEquals(WakeState.Idle, m.tick(w, min(62)).wake.state)
        // Quiet until 61, one minute before the hour ends: no room for an answer, so no question; it ends at 62.
        val late = Wake(c.copy(lastSign = min(56)), alarm)
        assertEquals(min(62), WakeUpMachine.deadline(late.state))
        assertSame(late, m.tick(late, min(61)).wake)
        assertEquals(WakeState.Idle, m.tick(late, min(62)).wake.state)
        // Asked at 60, the last moment with a whole answer left: no answer rings at 62, as the hour ends.
        val asked = m.tick(Wake(c.copy(lastSign = min(55)), alarm), min(60)).wake
        assertEquals(min(60), check(asked).asked)
        assertTrue(m.tick(asked, min(62)).wake.state is WakeState.Ringing)
    }

    @Test fun neverAsksAtTheWindowsEnd() {
        // Stopped at 08:16:42, the check runs until 09:16:42; a quiet stretch would end at 09:16:36, 6 s before.
        val stopped = alarm + Duration.ofSeconds(16 * 60 + 42)
        val c = WakeState.AwakeCheck(alarm, stopped, stopped + WakeUpMachine.AWAKE_HOUR, stopped + Duration.ofSeconds(54 * 60 + 54), firstSign = stopped)
        val w = Wake(c, alarm)
        assertEquals(c.until, WakeUpMachine.deadline(c))
        assertSame(w, m.tick(w, c.lastSign + WakeUpMachine.QUIET).wake)
        val end = m.tick(w, c.until)
        assertEquals(WakeState.Idle, end.wake.state)
        assertEquals(WakeUpRecord(alarm, stopped), end.record)
        // And the watch steps that restarted the countdown there now end the check at once.
        val steps = m.sign(Wake(c.copy(lastSign = stopped), alarm), c.lastSign, strong = true, kind = SignKind.WATCH_STEPS)
        assertEquals(WakeState.Idle, steps.wake.state)
    }

    @Test fun aStoppedRingingAfterTheHourEndsAtOnce() {
        val asked = m.tick(Wake(check(stoppedWithSum()).copy(lastSign = min(55)), alarm), min(60)).wake
        val again = m.tick(asked, min(62)).wake
        val back = m.proof(again, sum.submit(42), min(64)).wake
        val end = m.tick(back, min(64))
        assertEquals(WakeState.Idle, end.wake.state)
        assertEquals(WakeUpRecord(alarm, min(64)), end.record)
    }

    @Test fun optionOffKeepsTheFifteenMinuteCheck() {
        val w = stoppedWithSum(off)
        val c = w.state as WakeState.Checking
        assertEquals(min(2), c.dismissed)
        assertEquals(min(7), WakeUpMachine.deadline(c))
        val still = off.tick(w, min(7)).wake.state as WakeState.Ringing
        assertTrue(still.stillInBed)
        assertNull(still.awakeUntil)
        // Steps as the proof end the morning at once without the option.
        val rang = off.fire(Wake(), alarm, alarm).wake
        val steps = off.proof(rang.copy(state = (rang.state as WakeState.Ringing).copy(proof = WakeUpProof.Steps(20))), WakeUpProof.Steps(20, 20), min(3))
        assertEquals(WakeState.Idle, steps.wake.state)
    }

    @Test fun stepsAsTheProofStartTheCheckToo() {
        val rang = m.fire(Wake(), alarm, alarm).wake
        val r = rang.copy(state = (rang.state as WakeState.Ringing).copy(proof = WakeUpProof.Steps(20)))
        val step = m.proof(r, WakeUpProof.Steps(20, 20), min(3))
        assertEquals(min(3), check(step.wake).firstSign)
        assertNull(step.awake)
    }

    @Test fun wokenByTheWatchInItsWindowStartsTheCheckThatRings() {
        val early = m.window(Wake(), alarm, min(-30), phone = true).wake
        val w = m.sign(m.sign(early, min(-11), strong = true, kind = SignKind.PHONE_USE).wake, min(-10), strong = true, kind = SignKind.PHONE_STEPS).wake
        val c = check(w)
        assertEquals(min(50), c.until)
        assertEquals(alarm, w.lastFired)
        // Unlike the byWatch check, it asks and rings.
        val asked = m.tick(w, min(-5)).wake
        assertNotNull(check(asked).asked)
        assertTrue(m.tick(asked, min(-3)).wake.state is WakeState.Ringing)
        // Without the option, the watch's window keeps its quiet check.
        val offOne = off.sign(off.window(Wake(), alarm, min(-30)).wake, min(-11), strong = true, kind = SignKind.PHONE_USE).wake
        assertTrue((off.sign(offOne, min(-10), strong = true, kind = SignKind.WATCH_BUTTON).wake.state as WakeState.Checking).byWatch)
    }

    @Test fun holdingTheButtonGoesBackToTheCheckRemoteHelpEndsIt() {
        val asked = m.tick(stoppedWithSum(), min(7)).wake
        val again = m.tick(asked, min(9)).wake
        val held = m.turnOff(again, min(10)).wake
        assertEquals(min(62), check(held).until)
        assertNull(check(held).asked)
        val remote = m.turnOff(again, min(10), remote = true)
        assertEquals(WakeState.Idle, remote.wake.state)
        // In the check itself the way out ends it, with when you were up.
        val ended = m.turnOff(stoppedWithSum(), min(20))
        assertEquals(WakeState.Idle, ended.wake.state)
        assertEquals(WakeUpRecord(alarm, min(2)), ended.record)
    }

    @Test fun holdingStillInBedKeepsTheCheckWithoutTheOption() {
        // A missed morning: "Still in bed?" held off ended the morning, and the person slept on.
        val still = off.tick(stoppedWithSum(off), min(7)).wake
        val held = off.turnOff(still, min(8)).wake.state as WakeState.Checking
        assertEquals(1, held.reRings)
        assertEquals(min(8), held.dismissed)
        // Quiet again: "Still in bed?" once more (the limit holds), then the check ends.
        val again = off.tick(Wake(held, alarm), min(13)).wake.state as WakeState.Ringing
        assertTrue(again.stillInBed)
        assertEquals(2, again.reRings)
        val last = off.turnOff(Wake(again, alarm), min(14)).wake
        assertEquals(WakeState.Idle, off.tick(last, min(19)).wake.state)
        // Remote help still ends it at once.
        assertEquals(WakeState.Idle, off.turnOff(still, min(8), remote = true).wake.state)
        // The alarm's own ringing held off ends the morning as before.
        assertEquals(WakeState.Idle, off.turnOff(off.fire(Wake(), alarm, alarm).wake, min(1)).wake.state)
    }

    @Test fun aNewProcessContinuesTheCheck() {
        val asked = m.tick(stoppedWithSum(), min(7)).wake
        for (w in listOf(stoppedWithSum(), asked, m.tick(asked, min(9)).wake, watch.tick(watch.tick(watch.sign(watch.fire(Wake(), alarm, alarm).wake, min(1), true).wake, min(6)).wake, min(8)).wake)) {
            val kept = WakeCodec.decode(WakeCodec.encode(w))
            assertEquals(w, kept)
        }
        // A kept question goes on: no answer rings at its time.
        val kept = WakeCodec.decode(WakeCodec.encode(asked))
        assertTrue(m.tick(kept, min(9)).wake.state is WakeState.Ringing)
        // States kept by the version before read as before.
        val ms = alarm.toEpochMilli()
        assertEquals(WakeState.Buzzing(alarm, alarm, true), WakeCodec.decode("$ms|buzz,$ms,$ms,1").state)
        // Left over hours later: idle, with when you were up.
        val left = WakeUpMachine.expire(stoppedWithSum(), min(240))
        assertEquals(WakeUpRecord(alarm, min(2)), left?.record)
    }

    @Test fun aLaterWindowTakesOverTheCheck() {
        val w = stoppedWithSum()
        val next = alarm + Duration.ofHours(1)
        assertEquals(WakeState.Early(next), m.window(w, next, next - Duration.ofMinutes(30)).wake.state)
    }

    @Test fun logLines() {
        val clock: (Instant) -> String = { it.toString().substring(11, 16) }
        val rang = m.fire(Wake(), alarm, alarm).wake
        val c = stoppedWithSum()
        assertEquals("Wake-up: stopped at 07:02 (the proof done), the stop does not end the awake check: until 08:02 " +
            "no sign of being up for 5 min asks \"Are you awake?\" (at 07:07), no answer in 2 min rings again",
            CheckLog.line(rang.state, c.state, WakeEvent.Proof(sum), min(2), clock))
        // Held on the alarm screen: the stop, not a sign; the check asks after the quiet stretch.
        assertEquals("Wake-up: stopped at 07:01 (held on the alarm screen, without the proof), the stop does not end the awake check: until 08:01 " +
            "no sign of being up for 5 min asks \"Are you awake?\" (at 07:06), no answer in 2 min rings again",
            CheckLog.line(rang.state, m.turnOff(rang, min(1)).wake.state, WakeEvent.TurnOff(), min(1), clock))
        // Stopped on the watch's button while it buzzes.
        val buzz = watch.fire(Wake(), alarm, alarm).wake
        assertTrue(CheckLog.line(buzz.state, watch.stop(buzz, min(1)).wake.state, WakeEvent.Sign(true, watchButton = true), min(1), clock)!!
            .startsWith("Wake-up: stopped at 07:01 (Phone Finder), the stop does not end the awake check"))
        val asked = m.tick(c, min(7)).wake
        assertTrue(CheckLog.line(c.state, asked.state, WakeEvent.Tick, min(7), clock)!!.contains("asks \"Are you awake?\""))
        assertEquals("Wake-up: awake check ended: answered \"I'm awake\" on the phone",
            CheckLog.line(asked.state, m.answer(asked, min(8)).wake.state, WakeEvent.Answer, min(8), clock))
        assertEquals("Wake-up: awake check ended: a sign of being up (phone in use)",
            CheckLog.line(c.state, m.sign(c, min(4), true).wake.state, WakeEvent.Sign(true, what = "phone in use"), min(4), clock))
        assertEquals("Wake-up: awake check ended: answered by a sign of being up (phone unlocked)",
            CheckLog.line(asked.state, m.sign(asked, min(8), true).wake.state, WakeEvent.Sign(true, what = "phone unlocked"), min(8), clock))
        val again = m.tick(asked, min(9)).wake
        assertEquals("Wake-up: awake check, no answer in 2 min: the alarm starts again (the phone rings), the check goes on until 08:02",
            CheckLog.line(asked.state, again.state, WakeEvent.Tick, min(9), clock))
        assertEquals("Wake-up: stopped again, the awake check goes on until 08:02",
            CheckLog.line(again.state, m.proof(again, sum.submit(42), min(10)).wake.state, WakeEvent.Proof(sum), min(10), clock))
        // Stopped after the hour's end: nothing goes on, the check is over.
        assertEquals("Wake-up: stopped again, the awake check is over (it went on until 08:02)",
            CheckLog.line(again.state, m.proof(again, sum.submit(42), min(63)).wake.state, WakeEvent.Proof(sum), min(63), clock))
        assertEquals("Wake-up: awake check ended at 08:02, up since 07:02",
            CheckLog.line(c.state, WakeState.Idle, WakeEvent.Tick, min(62), clock))
        // A walk's signs, one each 20 s, are not logged one by one.
        val s1 = m.sign(c, sec(130), true).wake
        assertNull(CheckLog.line(s1.state, m.sign(s1, sec(150), true).wake.state, WakeEvent.Sign(true), sec(150), clock))
    }

    /** As the service does at the end of the quiet stretch: the phone in use now is a sign first, then the tick. */
    private fun quietEnds(w: Wake, at: Instant, interactive: Boolean, locked: Boolean): Step {
        val signed = if (WakeSigns.phoneInUse(interactive, locked)) m.sign(w, at, strong = true, kind = SignKind.PHONE_USE) else Step(w)
        val ticked = m.tick(signed.wake, at)
        return if (signed.record != null) signed else ticked
    }

    @Test fun phoneInUseAtTheEndOfTheQuietStillAsks() {
        val w = stoppedWithSum()
        assertEquals(min(7), WakeUpMachine.deadline(w.state))
        // Screen on and unlocked at the moment it would ask: no sign (12-19), the question comes.
        val step = quietEnds(w, min(7), interactive = true, locked = false)
        assertEquals(min(7), check(step.wake).asked)
        assertNull(step.record)
        // Right after the stop it moves nothing either.
        assertSame(w, quietEnds(w, sec(2 * 60 + 30), interactive = true, locked = false).wake)
    }

    @Test fun screenOnOverTheLockScreenStillAsks() {
        val w = stoppedWithSum()
        val step = quietEnds(w, min(7), interactive = true, locked = true)
        assertEquals(min(7), check(step.wake).asked)
        assertNull(step.record)
    }

    @Test fun screenOffStillAsks() {
        val w = stoppedWithSum()
        val step = quietEnds(w, min(7), interactive = false, locked = false)
        assertEquals(min(7), check(step.wake).asked)
        assertEquals(min(7), check(quietEnds(w, min(7), interactive = false, locked = true).wake).asked)
    }

    @Test fun sleepApiEndIsNoSignInTheChecks() {
        val w = stoppedWithSum()
        // The phone's asleep ended (the Sleep API's night segment) counts only in the early window.
        assertTrue(!WakeSigns.sleepStoppedIsSign(w.state))
        assertTrue(!WakeSigns.sleepStoppedIsSign(WakeState.Checking(alarm, min(2), min(2))))
        assertTrue(WakeSigns.sleepStoppedIsSign(WakeState.Early(alarm)))
        assertEquals(min(7), check(m.tick(w, min(7)).wake).asked)
    }

    @Test fun aKeptWakeUpNeedsItsServiceAfterARestart() {
        assertTrue(stoppedWithSum().state.needsService)
        assertTrue(!WakeState.Idle.needsService)
        assertTrue(!WakeState.Snoozed(alarm, min(9), 1).needsService)
    }
}
