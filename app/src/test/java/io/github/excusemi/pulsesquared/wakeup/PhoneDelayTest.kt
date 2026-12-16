package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Phone rings after": how long the watch buzzes before the phone rings loud, "Never, only the watch" too. */
class PhoneDelayTest {
    private val alarm = Instant.parse("2026-11-27T05:45:00Z")
    private fun min(n: Long) = alarm + Duration.ofMinutes(n)
    private val sum = WakeUpProof.Sum(20, 22)

    private fun machine(after: Duration?, awakeCheck: Boolean = false, heavy: Boolean = false, watch: Boolean = true) =
        WakeUpMachine(snoozes = 2, watchFirst = true, heavySleeper = heavy, watchConnected = watch, awakeCheck = awakeCheck, phoneAfter = after) { sum }

    @Test fun theDefaultsKeepFiveMinutesAndOneMinuteOfFading() {
        val s = WakeUpSettings()
        assertEquals(5, s.phoneMinutes)
        assertEquals(WakeUpMachine.PHONE_AFTER, s.phoneAfter)
        assertEquals(60, s.fadeSeconds)
        assertNull(s.soundFile)
        assertTrue(s.phoneMinutes in WakeUpSettings.PHONE_DELAYS && s.fadeSeconds in WakeUpSettings.FADES)
        assertNull(WakeUpSettings(phoneMinutes = WakeUpSettings.NEVER).phoneAfter)
    }

    @Test fun eachDelayRingsThePhoneThatLongAfterTheBuzzStarts() {
        for (n in listOf(1L, 3L, 5L, 10L, 15L)) {
            val m = machine(Duration.ofMinutes(n))
            val buzz = m.fire(Wake(), alarm, alarm).wake
            assertEquals("$n min", min(n), WakeUpMachine.deadline(buzz.state))
            assertSame("$n min", buzz, m.tick(buzz, min(n).minusSeconds(1)).wake)
            val loud = m.tick(buzz, min(n)).wake.state as WakeState.Ringing
            assertTrue("$n min", loud.loud)
            assertEquals(2, loud.snoozesLeft)
        }
    }

    @Test fun theDelayIsKeptWithTheBuzzAcrossARestart() {
        val buzz = machine(Duration.ofMinutes(10)).fire(Wake(), alarm, alarm).wake
        val back = WakeCodec.decode(WakeCodec.encode(buzz))
        assertEquals(buzz, back)
        assertEquals(min(10), WakeUpMachine.deadline(back.state))
        // A buzz kept without the delay reads as the default.
        val old = WakeCodec.decode("${alarm.toEpochMilli()}|buzz,${alarm.toEpochMilli()},${alarm.toEpochMilli()},1,-")
        assertEquals(min(5), WakeUpMachine.deadline(old.state))
    }

    @Test fun neverTheWatchBuzzesOnAndThePhoneStaysQuiet() {
        val m = machine(null)
        val early = m.window(Wake(), alarm, min(-30), phone = true).wake
        val buzz = m.tick(early, alarm).wake
        val s = buzz.state as WakeState.Buzzing
        assertFalse(s.phone)
        assertEquals(alarm + WakeUpMachine.CAP, WakeUpMachine.deadline(s))
        for (n in listOf(1L, 5L, 9L)) assertTrue(m.tick(buzz, min(n)).wake.state is WakeState.Buzzing)
        val end = m.tick(buzz, min(10))
        assertEquals(WakeState.Idle, end.wake.state)
        assertEquals(WakeUpRecord(alarm, null), end.record)
    }

    @Test fun neverKeepsTheCheckAfterAStoppedBuzz() {
        val m = machine(null)
        val buzz = m.fire(Wake(), alarm, alarm).wake
        val check = m.stop(buzz, min(2)).wake.state as WakeState.Checking
        assertTrue(check.afterBuzz)
        // Back asleep: "Still in bed?" still rings.
        val again = m.asleep(Wake(check, alarm), min(4)).wake.state as WakeState.Ringing
        assertTrue(again.stillInBed)
    }

    @Test fun neverKeepsTheAwakeCheckAndItStartsAgainOnTheWatchOnly() {
        val m = machine(null, awakeCheck = true)
        val buzz = m.fire(Wake(), alarm, alarm).wake
        val check = m.stop(buzz, min(1)).wake
        assertTrue(check.state is WakeState.AwakeCheck)
        val asked = m.tick(check, min(6)).wake
        assertTrue((asked.state as WakeState.AwakeCheck).asked != null)
        val again = m.tick(asked, min(8)).wake.state as WakeState.Buzzing
        assertFalse(again.phone)
        assertTrue(again.awakeUntil != null)
    }

    @Test fun neverWithoutAWatchThePhoneStillRings() {
        val m = machine(null, watch = false)
        val w = m.fire(Wake(), alarm, alarm).wake.state as WakeState.Ringing
        assertFalse(w.loud)
        assertEquals(2, w.snoozesLeft)
    }

    @Test fun neverKeepsTheHeavySleepersRingingWithoutAWatch() {
        val m = machine(null, heavy = true, watch = false)
        val w = m.fire(Wake(), alarm, alarm).wake
        val next = m.tick(w, min(10)).wake.state as WakeState.Ringing
        assertEquals(1, next.stretch)
    }

    @Test fun aPickedFileIsNotPlayedBeforeTheFirstUnlock() {
        assertEquals("content://tone/7", WakeUpSettings(sound = "content://tone/7").lockedSound)
        assertNull(WakeUpSettings(sound = "content://files/doc/3", soundFile = "Birds.mp3").lockedSound)
        assertNull(WakeUpSettings().lockedSound)
    }
}
