package io.github.excusemi.pulsesquared.wakeup

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The wake-up's events for Automations (WAKEUP_ALARM_STOPPED, AWAKE_CHECK_CONFIRMED, AWAKE_CHECK_MISSED): from the
 * controller's own steps, once per step, through its port.
 */
class WakeTransitionsTest {
    private val alarm = Instant.parse("2026-12-03T06:45:00Z")
    private val at = alarm.plusSeconds(60)

    private class Port : WakeUpController.Port {
        val got = mutableListOf<Pair<WakeTransition, String>>()
        override fun keepRunning() {}
        override fun snoozeAlarm(at: Instant?) {}
        override fun backupAlarm(at: Instant?) {}
        override fun record(r: WakeUpRecord) {}
        override fun capped(alarm: Instant) {}
        override fun missed(alarm: Instant) {}
        override fun replan() {}
        override fun transition(t: WakeTransition, alarm: Instant, how: String) { got += t to how }
    }

    private class Mem(var w: Wake) : WakeUpController.Memory {
        override fun load() = w
        override fun save(w: Wake) { this.w = w }
    }

    @Test fun stoppingTheBuzzOnTheWatchIsAnEvent() {
        val port = Port()
        val c = WakeUpController(port, Mem(Wake(WakeState.Buzzing(alarm, at, phone = true), alarm)), { WakeUpMachine(1, watchConnected = true) { WakeUpProof.Sum(1, 1) } }) { at.plusSeconds(30) }
        c.handle(WakeEvent.Stop)
        assertEquals(listOf(WakeTransition.ALARM_STOPPED to "STOP"), port.got)
        // A second stop changes nothing: no second event.
        c.handle(WakeEvent.Stop)
        assertEquals(1, port.got.size)
    }

    @Test fun theAwakeCheckAnsweredOrMissed() {
        val asked = WakeState.AwakeCheck(alarm, at, at.plusSeconds(3600), at, asked = at.plusSeconds(600))
        assertEquals(listOf(WakeTransition.AWAKE_CHECK_CONFIRMED to "ANSWER"),
            WakeTransitions.of(asked, WakeEvent.Answer, asked.copy(asked = null)))
        assertEquals(listOf(WakeTransition.AWAKE_CHECK_MISSED to "NO_ANSWER"),
            WakeTransitions.of(asked, WakeEvent.Tick, WakeState.Buzzing(alarm, at.plusSeconds(900), true, awakeUntil = asked.until)))
        // Not asked yet: an answer is no event; a weak sign neither.
        assertEquals(emptyList<Any>(), WakeTransitions.of(asked.copy(asked = null), WakeEvent.Answer, asked.copy(asked = null)))
    }

    @Test fun aSnoozeOrTheCapIsNoStop() {
        val ringing = WakeState.Ringing(alarm, at, WakeUpProof.Sum(1, 1), 1)
        assertEquals(emptyList<Any>(), WakeTransitions.of(ringing, WakeEvent.Snooze, WakeState.Snoozed(alarm, at.plusSeconds(540), 0)))
        assertEquals(emptyList<Any>(), WakeTransitions.of(ringing, WakeEvent.Tick, WakeState.Idle, capped = true))
        assertEquals(listOf(WakeTransition.ALARM_STOPPED to "PROOF"), WakeTransitions.of(ringing, WakeEvent.Proof(WakeUpProof.Sum(1, 1)), WakeState.Checking(alarm, at, at)))
    }
}
