package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A kept wake-up with no service (a new process, also after a reboot): only the silent states that watch for signs of
 * being up, and the question at the alarm's time, start the service again; every other state keeps its own alarms as before.
 */
class WakeUpResumeTest {
    private val alarm = Instant.parse("2026-11-28T07:00:00Z")
    private fun min(n: Long) = alarm + Duration.ofMinutes(n)
    private val proof = WakeUpProof.Sum(20, 22)
    private val machine = WakeUpMachine(snoozes = 2, heavySleeper = true) { proof }

    private fun resume(s: WakeState, at: Instant, running: Boolean = false) = WakeUpMachine.resume(Wake(s, alarm), running, at)

    private val early = WakeState.Early(alarm)
    private val question = WakeState.Asking(alarm, alarm)
    // Stopped at 2, no sign since: asks at 7 (lastSign + QUIET), the hour ends at 62.
    private val notAsked = WakeState.AwakeCheck(alarm, min(2), min(62), min(2))
    private val asked = notAsked.copy(asked = min(9))
    private val stillInBed = WakeState.Checking(alarm, min(2), min(3), firstSign = min(1))
    private val ringing = WakeState.Ringing(alarm, alarm, proof, 2)
    private val buzzing = WakeState.Buzzing(alarm, alarm, true)
    private val snoozed = WakeState.Snoozed(alarm, min(9), 1)

    @Test fun onlyTheSilentStatesRestart() {
        assertEquals(Resume.Restart, resume(early, min(-20)))
        assertEquals(Resume.Restart, resume(question, min(3)))
        assertEquals(Resume.Restart, resume(question, min(60)))
        assertEquals(Resume.Restart, resume(notAsked, min(4)))
        assertEquals(Resume.Restart, resume(notAsked, min(20)))
    }

    @Test fun everyStateThatRingsOrWaitsKeepsItsOwnAlarms() {
        for (at in listOf(min(1), min(5), min(20), min(100))) {
            assertEquals(Resume.None, resume(ringing, at))
            assertEquals(Resume.None, resume(ringing.copy(stillInBed = true), at))
            assertEquals(Resume.None, resume(buzzing, at))
            assertEquals(Resume.None, resume(stillInBed, at))
            assertEquals(Resume.None, resume(asked, at))
            assertEquals(Resume.None, resume(snoozed, at))
            assertEquals(Resume.None, resume(WakeState.Idle, at))
        }
    }

    @Test fun anEarlyWindowAtOrPastItsAlarmIsLeftToTheFire() {
        // A tick would fire (ring); the alarm's own broadcast does that as before.
        assertEquals(Resume.None, resume(early, alarm))
        assertEquals(Resume.None, resume(early, min(10)))
    }

    @Test fun anAwakeCheckNotAskedMoreThanStaleOverdueIsLeftAsBefore() {
        // Its deadline is 7 (no sign for QUIET): exactly STALE past it still restarts, more does not.
        assertEquals(min(7), WakeUpMachine.deadline(notAsked))
        assertEquals(Resume.Restart, resume(notAsked, min(7) + WakeUpMachine.STALE))
        assertEquals(Resume.None, resume(notAsked, min(38)))
        // Too close to the hour's end to ask: its deadline is the hour's end.
        val late = notAsked.copy(lastSign = min(58))
        assertEquals(min(62), WakeUpMachine.deadline(late))
        assertEquals(Resume.Restart, resume(late, min(80)))
        assertEquals(Resume.None, resume(late, min(93)))
    }

    @Test fun nothingWhileTheServiceRuns() {
        for (s in listOf(early, question, notAsked, asked, ringing, buzzing)) assertEquals(Resume.None, resume(s, min(-20), running = true))
        assertEquals(Resume.None, resume(notAsked, min(4), running = true))
    }

    @Test fun aRestartedCheckNeverRingsAtItsFirstTick() {
        // The started service renders the kept state (no ringing, buzz or question for these) and ticks at its deadline.
        // That tick, at the deadline or as late as a restart is allowed, at most asks the question or ends the check.
        // (The early window's deadline is the alarm itself: its tick is the alarm at its time, restarted only before it.)
        val cases = listOf(notAsked to min(4), notAsked to min(37))
        for ((s, at) in cases) {
            assertEquals(Resume.Restart, resume(s, at))
            val tickAt = maxOf(at, WakeUpMachine.deadline(s)!!)
            val next = machine.tick(Wake(s, alarm), tickAt).wake.state
            assertTrue("$s at $tickAt: $next", next !is WakeState.Ringing && next !is WakeState.Buzzing)
        }
        // The unanswered question is the one that rings; half an hour late it does not.
        assertTrue(machine.tick(Wake(question, alarm), min(3)).wake.state is WakeState.Ringing)
        assertEquals("too late to ring", WakeState.Idle, machine.tick(Wake(question, alarm), min(60)).wake.state)
        assertEquals(min(37), (machine.tick(Wake(notAsked, alarm), min(37)).wake.state as WakeState.AwakeCheck).asked)
    }

    @Test fun aRestartedServiceLooksAtThePhoneInUseOnlyInACheckNotYetAsked() {
        assertTrue(inUseAtStart(null, true, notAsked))
        assertFalse(inUseAtStart(null, true, asked))
        // A start with its own event (a snooze, a stop, a fire) does not look; a Tick always does.
        assertFalse(inUseAtStart(WakeEvent.Answer, true, notAsked))
        assertFalse(inUseAtStart(null, false, notAsked))
        assertFalse(inUseAtStart(null, true, early))
        assertTrue(inUseAtStart(WakeEvent.Tick, false, asked))
    }

    @Test fun theResumeGapCountsElapsedRealtimeFromBoot() {
        // Right after a boot (elapsed realtime near 0) the first resume is due.
        assertTrue(WakeUpRuntime.resumeDue(0L))
        assertTrue(WakeUpRuntime.resumeDue(3_000L))
        assertFalse(WakeUpRuntime.resumeDue(9_999L, last = 0L))
        assertTrue(WakeUpRuntime.resumeDue(10_000L, last = 0L))
    }
}
