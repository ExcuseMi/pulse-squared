package io.github.excusemi.pulsesquared.wakeup

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The wake-up and the sleep state agree: while the wake-up runs it alone says awake ([WakeSleep.holds]), and its proof,
 * an answer or a clear sign in its checks makes the sleep state awake ([WakeSleep.proven], through the port).
 */
class WakeSleepTest {
    private val alarm = Instant.parse("2026-03-02T07:00:00Z")
    private val at = alarm.plusSeconds(420)

    private class Port : WakeUpController.Port {
        val proven = mutableListOf<String>()
        override fun keepRunning() {}
        override fun snoozeAlarm(at: Instant?) {}
        override fun backupAlarm(at: Instant?) {}
        override fun record(r: WakeUpRecord) {}
        override fun capped(alarm: Instant) {}
        override fun missed(alarm: Instant) {}
        override fun replan() {}
        override fun proven(alarm: Instant, why: String) { proven += why }
    }

    private class Mem(var w: Wake) : WakeUpController.Memory {
        override fun load() = w
        override fun save(w: Wake) { this.w = w }
    }

    @Test fun everyRunningStateHoldsTheSleepStateIdleDoesNot() {
        assertNull(WakeSleep.holds(WakeState.Idle))
        listOf(
            WakeState.Early(alarm),
            WakeState.Asking(alarm, at),
            WakeState.Buzzing(alarm, at, true),
            WakeState.Ringing(alarm, at, WakeUpProof.Sum(1, 1), 0),
            WakeState.Snoozed(alarm, at, 0),
            WakeState.Checking(alarm, at, at),
            WakeState.AwakeCheck(alarm, at, at.plusSeconds(3600), at),
        ).forEach { assertNotNull(it.toString(), WakeSleep.holds(it)) }
    }

    /** The night's segment ends the phone's asleep, never the alarm's checks: they say what they still need. */
    @Test fun afterTheAlarmTheCheckGoesOnWhateverTheSegment() {
        assertNull(WakeSleep.goesOn(WakeState.Idle))
        assertNull("in the window the phone's awake is a sign", WakeSleep.goesOn(WakeState.Early(alarm)))
        val check = WakeState.AwakeCheck(alarm, at, at.plusSeconds(3600), at)
        assertEquals("the wake-up alarm's awake check goes on until an answer, steps, PHONE FINDER on the watch or the phone in use", WakeSleep.goesOn(check))
        assertNotNull(WakeSleep.holds(check))
        listOf(WakeState.Asking(alarm, at), WakeState.Buzzing(alarm, at, true), WakeState.Ringing(alarm, at, WakeUpProof.Sum(1, 1), 0), WakeState.Snoozed(alarm, at, 0),
            WakeState.Checking(alarm, at, at)).forEach { assertNotNull(it.toString(), WakeSleep.goesOn(it)) }
    }

    @Test fun turnedOffWithoutProofIsNoAwakeTheAnswerIs() {
        val port = Port()
        var now = at
        val c = WakeUpController(port, Mem(Wake(WakeState.Ringing(alarm, at, WakeUpProof.Sum(1, 1), 0), alarm)),
            { WakeUpMachine(0, awakeCheck = true) { WakeUpProof.Sum(1, 1) } }) { now }
        c.handle(WakeEvent.TurnOff())
        assertEquals("held off without the proof", emptyList<String>(), port.proven)
        // No sign for 5 min: asked; then a weak sign is no answer, "I'm awake" is.
        now = at.plusSeconds(301); c.handle(WakeEvent.Tick)
        c.handle(WakeEvent.Sign(strong = false))
        assertEquals(emptyList<String>(), port.proven)
        now = at.plusSeconds(330); c.handle(WakeEvent.Answer)
        assertEquals(listOf("answered \"I'm awake\""), port.proven)
    }

    @Test fun theCompleteProofIsAwake() {
        val port = Port()
        val c = WakeUpController(port, Mem(Wake(WakeState.Ringing(alarm, at, WakeUpProof.Sum(2, 3), 0, awakeUntil = at.plusSeconds(3600)), alarm)),
            { WakeUpMachine(0, awakeCheck = true) { WakeUpProof.Sum(1, 1) } }) { at.plusSeconds(10) }
        c.handle(WakeEvent.Proof(WakeUpProof.Sum(2, 3, complete = true)))
        assertEquals(listOf("the alarm's proof done (sum)"), port.proven)
    }
}
