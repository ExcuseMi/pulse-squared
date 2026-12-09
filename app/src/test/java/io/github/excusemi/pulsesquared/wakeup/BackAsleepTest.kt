package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The check after the watch's buzz was stopped: back asleep, "Still in bed?" rings. */
class BackAsleepTest {
    private val alarm = Instant.parse("2026-12-08T08:00:00Z")
    private fun at(h: Int, m: Int, s: Int = 0) = Instant.parse("2026-12-08T%02d:%02d:%02dZ".format(h, m, s))
    private fun min(n: Long) = alarm + Duration.ofMinutes(n)
    private val sum = WakeUpProof.Sum(20, 22)
    private fun machine(heavy: Boolean = false, awakeCheck: Boolean = false) =
        WakeUpMachine(snoozes = 2, watchFirst = true, heavySleeper = heavy, watchConnected = true, awakeCheck = awakeCheck) { sum }
    private val clock: (Instant) -> String = { val t = it.atZone(ZoneOffset.UTC); "%02d:%02d".format(t.hour, t.minute) }

    /** Window 07:30, the watch buzzes at 08:00, stopped on the phone at 08:01:25. */
    private fun stopped(m: WakeUpMachine): Wake {
        val early = m.window(Wake(), alarm, at(7, 30)).wake
        val buzz = m.tick(early, alarm).wake
        assertTrue(buzz.state is WakeState.Buzzing)
        return m.stop(buzz, at(8, 1, 25)).wake
    }

    private fun check(w: Wake) = w.state as WakeState.Checking

    /** This morning: heavy sleeper, stopped at 08:01:25, no steps, the phone says asleep at 08:14:31. Before: nothing rang. */
    @Test fun heavySleeperStoppedAndAsleepAgainRingsAgain() {
        val m = machine(heavy = true)
        var w = stopped(m)
        val c = check(w)
        assertTrue(c.afterBuzz)
        assertFalse(c.byWatch)
        // A screen lighting up is no sign of being up after a stopped buzz.
        assertSame(w, m.sign(w, at(8, 2, 33), strong = false).wake)
        // No strong sign for 5 min: "Still in bed?" at 08:06:25.
        assertEquals(at(8, 6, 25), WakeUpMachine.deadline(w.state))
        val ring = m.tick(w, at(8, 6, 25)).wake.state as WakeState.Ringing
        assertTrue(ring.stillInBed)
        assertTrue(ring.afterBuzz)
        assertEquals(1, ring.reRings)
        // The sum done, back in the check; asleep again on the phone at 08:14:31: it rings at once, again and again.
        w = m.proof(Wake(ring, alarm), sum.submit(42), at(8, 8)).wake
        assertTrue(check(w).afterBuzz)
        val again = m.asleep(w, at(8, 14, 31)).wake.state as WakeState.Ringing
        assertEquals(2, again.reRings)
        w = m.proof(Wake(again, alarm), sum.submit(42), at(8, 16)).wake
        assertEquals(3, (m.asleep(w, at(8, 18)).wake.state as WakeState.Ringing).reRings)
    }

    /** Asleep again before the 5 quiet minutes are over: it rings at once. */
    @Test fun asleepRingsAtOnce() {
        val m = machine(heavy = true)
        val w = stopped(m)
        val ring = m.asleep(w, at(8, 3)).wake.state as WakeState.Ringing
        assertTrue(ring.stillInBed)
        assertEquals(at(8, 3), ring.since)
    }

    /** No heavy sleeper: "Still in bed?" once; after that the check ends without ringing. */
    @Test fun notHeavyRingsOnce() {
        val m = machine()
        var w = stopped(m)
        val ring = m.asleep(w, at(8, 3)).wake.state as WakeState.Ringing
        assertEquals(1, ring.reRings)
        w = m.proof(Wake(ring, alarm), sum.submit(42), at(8, 4)).wake
        // Asleep again: no second ring.
        assertSame(w, m.asleep(w, at(8, 6)).wake)
        // Quiet for 5 min: the check ends, no ring.
        val end = m.tick(w, at(8, 9))
        assertEquals(WakeState.Idle, end.wake.state)
        assertTrue(end.record != null)
        assertTrue(CheckLog.line(w.state, w.state, WakeEvent.Asleep, at(8, 6), clock)!!.contains("rang once already"))
    }

    /** A normal morning: stopped, then steps; nothing rings and the check ends with the stop as up. */
    @Test fun normalMorningStepsNoReRing() {
        val m = machine(heavy = true)
        var w = stopped(m)
        for (now in listOf(3L, 6, 9, 12).map(::min)) {
            w = m.sign(w, now, strong = true, kind = SignKind.PHONE_STEPS).wake
            w = m.tick(w, now).wake
            assertTrue(w.state is WakeState.Checking)
        }
        val end = m.tick(w, at(8, 16, 25))
        assertEquals(WakeState.Idle, end.wake.state)
        assertEquals(WakeUpRecord(alarm, at(8, 1, 25)), end.record)
        val line = CheckLog.line(w.state, end.wake.state, WakeEvent.Tick, at(8, 16, 25), clock)!!
        assertEquals("Wake-up: the check ended at 08:16, up since 08:01 (last sign of being up 08:12)", line)
    }

    /** The awake check on: the stop starts it; no sign asks, no answer starts the watch again. */
    @Test fun awakeCheckOnStillRingsAgain() {
        val m = machine(awakeCheck = true)
        val w = stopped(m)
        val c = w.state as WakeState.AwakeCheck
        assertEquals(at(8, 1, 25), c.stopped)
        val asked = m.tick(w, at(8, 6, 25)).wake
        assertTrue((asked.state as WakeState.AwakeCheck).asked != null)
        assertTrue(m.tick(asked, at(8, 8, 25)).wake.state is WakeState.Buzzing)
        // The phone saying asleep is the awake check's own business (it asks); nothing rings at once.
        assertSame(w, m.asleep(w, at(8, 3)).wake)
    }

    /** Up with the watch in its early window: the check only notes it, also when the phone says asleep. */
    @Test fun upInTheEarlyWindowNeverRings() {
        val m = machine(heavy = true)
        var w = m.window(Wake(), alarm, at(7, 30)).wake
        w = m.sign(w, at(7, 40), strong = true, kind = SignKind.PHONE_USE).wake
        w = m.sign(w, at(7, 41), strong = true, kind = SignKind.WATCH_STEPS).wake
        assertTrue(check(w).byWatch)
        assertSame(w, m.asleep(w, at(7, 50)).wake)
        assertTrue(CheckLog.line(w.state, w.state, WakeEvent.Asleep, at(7, 50), clock)!!.contains("this check does not ring"))
    }

    @Test fun decisionsAreLogged() {
        val m = machine(heavy = true)
        val buzz = m.tick(m.window(Wake(), alarm, at(7, 30)).wake, alarm).wake
        val w = m.stop(buzz, at(8, 1, 25)).wake
        assertTrue(CheckLog.line(buzz.state, w.state, WakeEvent.Stop, at(8, 1, 25), clock)!!
            .startsWith("Wake-up: the buzz stopped at 08:01 (Stop on the phone), checking until 08:16"))
        val asleep = m.asleep(w, at(8, 14, 31)).wake
        assertEquals("Wake-up: \"Still in bed?\" rings (ring 1): the phone says asleep again",
            CheckLog.line(w.state, asleep.state, WakeEvent.Asleep, at(8, 14, 31), clock))
        val quiet = m.tick(w, at(8, 6, 25)).wake
        assertEquals("Wake-up: \"Still in bed?\" rings (ring 1): no strong sign of being up for 5 min since 08:01",
            CheckLog.line(w.state, quiet.state, WakeEvent.Tick, at(8, 6, 25), clock))
        assertNull(CheckLog.line(WakeState.Idle, WakeState.Idle, WakeEvent.Asleep, min(1), clock))
    }

    @Test fun keptAcrossARestart() {
        val w = stopped(machine())
        assertEquals(w, WakeCodec.decode(WakeCodec.encode(w)))
    }
}
