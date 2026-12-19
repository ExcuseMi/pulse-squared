package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Morning 12-19 replayed with a fake clock: the 11:00 alarm (watch first, the phone loud after 5 min, the awake check
 * on) was held off at 11:41. Android cannot tell a touch from a screen kept on, so from the alarm until its check ends
 * the phone's screen and unlocks are no sign at all (decision 12-19): a lit, unlocked phone still gets "Are you awake?"
 * at 5 min and the buzz again when unanswered. The way out is explicit: "I'm awake" on the question, the buzz page or
 * the lock-screen action, Stop, the hold, the proof, and steps.
 */
class NoPhoneSignMorningTest {
    private val alarm = Instant.parse("2026-12-19T10:00:00Z")
    private fun at(h: Int, m: Int, s: Int = 0): Instant = Instant.parse("2026-12-19T%02d:%02d:%02dZ".format(h - 1, m, s))
    private val sum = WakeUpProof.Sum(20, 22)
    private val m = WakeUpMachine(snoozes = 0, watchFirst = true, heavySleeper = true, watchConnected = true, awakeCheck = true) { sum }

    /** Ticks (as the service's timer) from [from] to [to] each 30 s, with the phone lit and unlocked: an unlock and a look each time. */
    private fun replay(w0: Wake, from: Instant, to: Instant): Pair<Wake, List<Instant>> {
        var w = w0
        val rang = mutableListOf<Instant>()
        var t = from
        while (t <= to) {
            w = m.sign(w, t, strong = true, kind = SignKind.PHONE_USE).wake
            w = m.sign(w, t, strong = false, kind = SignKind.PHONE_USE).wake
            val before = w.state
            w = m.tick(w, t).wake
            if (w.state is WakeState.Buzzing && before !is WakeState.Buzzing || w.state is WakeState.Ringing && before !is WakeState.Ringing) rang += t
            t += Duration.ofSeconds(30)
        }
        return w to rang
    }

    /** The alarm rang at 11:00 (the watch), loud from 11:05, held off on the alarm screen at 11:41:09. */
    private fun heldAt1141(): Wake {
        val buzz = m.fire(Wake(), alarm, alarm).wake
        val loud = m.tick(buzz, at(11, 5)).wake
        assertTrue((loud.state as WakeState.Ringing).loud)
        val held = m.turnOff(loud, at(11, 41, 9)).wake
        assertTrue(held.state is WakeState.AwakeCheck)
        return held
    }

    @Test fun aLitUnlockedPhoneStillGetsTheQuestionAndTheBuzzAgain() {
        val held = heldAt1141()
        val (asked, _) = replay(held, at(11, 41, 39), at(11, 46, 9))
        // Asked 5 min after the stop: the lit screen moved nothing.
        assertEquals(at(11, 46, 9), (asked.state as WakeState.AwakeCheck).asked)
        assertEquals(held.state.let { (it as WakeState.AwakeCheck).lastSign }, (asked.state as WakeState.AwakeCheck).lastSign)
        // Unanswered for 2 min: the watch buzzes again, and the phone in use does not stop it or the loud ring after.
        val (w, rang) = replay(held, at(11, 41, 39), at(11, 54))
        assertEquals(listOf(at(11, 48, 9), at(11, 53, 9)), rang)
        assertTrue(w.state is WakeState.Ringing)
    }

    @Test fun noPhoneSignFromTheAlarmToTheEndOfTheCheck() {
        val first = m.fire(Wake(), alarm, alarm).wake
        assertEquals(first, m.sign(first, at(11, 1), strong = true, kind = SignKind.PHONE_USE).wake)
        val loud = m.tick(first, at(11, 5)).wake
        assertEquals(loud, m.sign(loud, at(11, 6), strong = true, kind = SignKind.PHONE_USE).wake)
        // The check after a proof without the awake check: a screen or an unlock is no sign there either.
        val checking = Wake(WakeState.Checking(alarm, at(11, 10), at(11, 10)), alarm)
        assertEquals(checking, m.sign(checking, at(11, 12), strong = true, kind = SignKind.PHONE_USE).wake)
        assertEquals(checking, m.sign(checking, at(11, 12), strong = false, kind = SignKind.PHONE_USE).wake)
        // Steps still count: they stop the buzz.
        assertTrue(m.sign(first, at(11, 1), strong = true, kind = SignKind.PHONE_STEPS).wake.state is WakeState.AwakeCheck)
    }

    @Test fun beforeTheAlarmThePhoneStillCounts() {
        val early = m.window(Wake(), alarm, at(10, 30)).wake
        val one = m.sign(early, at(10, 40), strong = true, kind = SignKind.PHONE_USE).wake
        assertTrue((one.state as WakeState.Early).seen.containsKey(SignKind.PHONE_USE))
    }

    @Test fun theOwnersMorningEndsWithIAmAwake() {
        val held = heldAt1141()
        val (asked, rang) = replay(held, at(11, 41, 39), at(11, 46, 9))
        assertEquals(emptyList<Instant>(), rang)
        assertNotNull((asked.state as WakeState.AwakeCheck).asked)
        val step = m.answer(asked, at(11, 47))
        assertEquals(WakeState.Idle, step.wake.state)
        assertEquals(listOf(WakeTransition.AWAKE_CHECK_CONFIRMED to "ANSWER"), WakeTransitions.of(asked.state, WakeEvent.Answer, step.wake.state))
        assertEquals("Wake-up: awake check ended: answered \"I'm awake\" on the phone",
            CheckLog.line(asked.state, step.wake.state, WakeEvent.Answer, at(11, 47)) { it.toString().substring(11, 16) })
    }

    @Test fun iAmAwakeOnTheBuzzAfterAnUnansweredQuestion() {
        val held = heldAt1141()
        val again = m.tick(m.tick(held, at(11, 46, 9)).wake, at(11, 48, 9)).wake
        assertNotNull((again.state as WakeState.Buzzing).awakeUntil)
        val step = m.answer(again, at(11, 49))
        assertEquals(WakeState.Idle, step.wake.state)
        assertEquals(WakeUpRecord(alarm, at(11, 49)), step.record)
        assertEquals(listOf(WakeTransition.ALARM_STOPPED to "ANSWER", WakeTransition.AWAKE_CHECK_CONFIRMED to "ANSWER"),
            WakeTransitions.of(again.state, WakeEvent.Answer, step.wake.state))
        assertTrue(MorningWhat.STOPPED_PHONE in Mornings.steps(again, WakeEvent.Answer, step, at(11, 49)).map { it.what })
        assertEquals("answered \"I'm awake\"", WakeSleep.proven(again.state, WakeEvent.Answer, step.wake.state))
        assertEquals("Wake-up: awake check ended while the alarm rang again: answered \"I'm awake\" on the phone",
            CheckLog.line(again.state, step.wake.state, WakeEvent.Answer, at(11, 49)) { it.toString().substring(11, 16) })
        // The first buzz of the morning has no question to answer: Stop is its way.
        val first = m.fire(Wake(), alarm, alarm).wake
        assertEquals(first, m.answer(first, at(11, 1)).wake)
    }
}
