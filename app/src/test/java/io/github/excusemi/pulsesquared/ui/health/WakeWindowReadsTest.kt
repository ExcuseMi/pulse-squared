package io.github.excusemi.pulsesquared.ui.health

import io.github.excusemi.pulsesquared.wakeup.WakeState
import io.github.excusemi.pulsesquared.wakeup.WakeUpProof
import io.github.excusemi.pulsesquared.wakeup.readsOften
import io.github.excusemi.pulsesquared.wakeup.readsWait
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The 4 min reads of a wake-up: in its window, and after it until the night's record is read (at most 2 h). */
class WakeWindowReadsTest {
    private var now = 1_000_000_000L
    private var read = false
    private val opened = mutableListOf<Long>()
    private val lines = mutableListOf<String>()
    private val savedClock = WakeWindowReads.clock
    private val savedLog = WakeWindowReads.log
    private val savedRead = WakeWindowReads.nightRead

    @Before fun on() {
        WakeWindowReads.reset()
        WakeWindowReads.clock = { now }
        WakeWindowReads.log = { lines += it }
        WakeWindowReads.nightRead = { opened += it; read }
    }

    @After fun off() {
        WakeWindowReads.reset()
        WakeWindowReads.clock = savedClock
        WakeWindowReads.log = savedLog
        WakeWindowReads.nightRead = savedRead
    }

    private val setting = 15 * 60_000L
    private fun interval() = WakeWindowReads.interval(setting)

    @Test fun theNightItselfKeepsTheSettingsPeriod() {
        // No window yet (the night): the setting's 15 min, and nothing asked about the night.
        repeat(30) { now += 15 * 60_000L; assertEquals(setting, interval()) }
        assertEquals(emptyList<Long>(), opened)
        assertEquals(emptyList<String>(), lines)
    }

    @Test fun afterTheWindowEvery4MinUntilTheNightIsRead() {
        val start = now
        WakeWindowReads.active = true
        assertEquals(WakeWindowReads.MS, interval())
        now += 30 * 60_000L
        WakeWindowReads.active = false
        assertEquals("the window's start is the night's reference", start, opened.last())
        assertEquals("Wake-up: the wake-up is over, the watch is read every 4 min until the night is read (at most 2 h)", lines.last())
        now += 20 * 60_000L
        assertEquals(WakeWindowReads.MS, interval())
        read = true
        now += 4 * 60_000L
        assertEquals(setting, interval())
        assertEquals("Wake-up: the night is read, the watch is read as usual again", lines.last())
        assertEquals("said once", 1, lines.count { it.contains("as usual") })
        assertEquals(setting, interval())
        assertEquals(1, lines.count { it.contains("as usual") })
    }

    @Test fun theNightReadInTheWindowEndsAsBefore() {
        WakeWindowReads.active = true
        read = true
        now += 30 * 60_000L
        WakeWindowReads.active = false
        assertEquals("Wake-up: the watch is read as usual again", lines.last())
        assertEquals(setting, interval())
    }

    @Test fun atMostTwoHoursAfterTheWindow() {
        WakeWindowReads.active = true
        now += 30 * 60_000L
        WakeWindowReads.active = false
        now += 2 * 60 * 60_000L - 60_000L
        assertTrue(WakeWindowReads.active)
        now += 60_000L
        assertFalse(WakeWindowReads.active)
        assertEquals("Wake-up: the night was not read 2 h after the window, the watch is read as usual again", lines.last())
        now += 60 * 60_000L
        assertEquals(setting, interval())
    }

    /** A window that ends and opens again the same morning: the window of the first opening stays the reference. */
    @Test fun aSnoozeKeepsTheMorningsStart() {
        val start = now
        WakeWindowReads.active = true
        now += 10 * 60_000L
        WakeWindowReads.active = false
        now += 9 * 60_000L
        WakeWindowReads.active = true
        now += 10 * 60_000L
        WakeWindowReads.active = false
        assertEquals(setOf(start), opened.toSet())
        assertEquals(1, lines.count { it == "Wake-up: the watch is read every 4 min until you are up" })
        assertTrue(WakeWindowReads.active)
    }

    /** Alarm 08:00: the watch buzzes 08:00 to 08:04, no read starts then; reads go on after it, and after 30 min at the latest. */
    @Test fun noReadWhileTheAlarmRings() {
        WakeWindowReads.active = true
        assertFalse(WakeWindowReads.paused())
        WakeWindowReads.ringing = true
        WakeWindowReads.ringing = true
        now += 4 * 60_000L
        assertTrue(WakeWindowReads.paused())
        WakeWindowReads.ringing = false
        assertFalse(WakeWindowReads.paused())
        assertEquals(2, lines.count { it.contains("LifeLog reads") })
        // A heavy sleeper's alarm ringing on: reads wait 30 min, no longer.
        WakeWindowReads.ringing = true
        now += WakeWindowReads.PAUSE_MAX_MS - 1
        assertTrue(WakeWindowReads.paused())
        now += 1
        assertFalse(WakeWindowReads.paused())
    }

    /** The awake check asks at 08:10: from 45 s before it until it is answered no read starts; a sign moves it. */
    @Test fun noReadJustBeforeAndDuringAreYouAwake() {
        val t = { java.time.Instant.ofEpochMilli(now) }
        fun shown(s: WakeState) {
            WakeWindowReads.ringing = s.readsWait
            WakeWindowReads.askedAt = io.github.excusemi.pulsesquared.wakeup.WakeUpMachine.askedAt(s)?.toEpochMilli() ?: 0L
            WakeWindowReads.asksAt = io.github.excusemi.pulsesquared.wakeup.WakeUpMachine.asksAt(s)?.toEpochMilli() ?: 0L
        }
        val check = WakeState.AwakeCheck(t(), t(), t().plusSeconds(3600), t())
        shown(check)
        now += 5 * 60_000L - WakeWindowReads.ASK_LEAD_MS - 1
        assertFalse(WakeWindowReads.paused())
        now += 1
        assertTrue(WakeWindowReads.paused())
        // A sign just before it: the question moves on, reads go on at once.
        val signed = check.copy(lastSign = t())
        shown(signed)
        assertFalse(WakeWindowReads.paused())
        now += 5 * 60_000L
        assertTrue(WakeWindowReads.paused())
        shown(signed.copy(asked = t()))
        now += 119_000L
        assertTrue("the question is open", WakeWindowReads.paused())
        shown(signed.copy(lastSign = t()))
        assertFalse("answered", WakeWindowReads.paused())
        // Asked no more this hour: nothing waits. A question that never comes holds reads up for 10 s only.
        now += 5 * 60_000L + WakeWindowReads.ASK_LATE_MS
        assertFalse(WakeWindowReads.paused())
        val late = WakeState.AwakeCheck(t(), t(), t().plusSeconds(6 * 60), t())
        shown(late)
        now += 5 * 60_000L
        assertFalse(WakeWindowReads.paused())
    }

    /** The open question: one gap for a read, only with its text on the watch (or 10 s later), closed again before the buzz. */
    @Test fun oneReadFitsInTheOpenQuestion() {
        val asked = now
        fun free() = (0L..200L).filter { now = asked + it * 1000; !WakeWindowReads.paused() }.let { it.first() to it.takeWhile { s -> s < 120 }.last() }
        WakeWindowReads.askedAt = asked
        assertEquals("no text on the watch", 70L to 74L, free())
        WakeWindowReads.questionShown(asked - 1)
        assertEquals("the text of another question", 70L to 74L, free())
        WakeWindowReads.questionShown(asked)
        assertEquals(60L to 74L, free())
        // Never for good: over 10 s after the buzz was due.
        now = asked + 129_999
        assertTrue(WakeWindowReads.paused())
        now += 1
        assertFalse(WakeWindowReads.paused())
    }

    /** "Snoozed until 08:09": no "the wake-up is over" while the snooze runs; the 4 min reads go on through it. */
    @Test fun aSnoozeIsNoEndOfTheWakeUp() {
        val alarm = java.time.Instant.ofEpochMilli(now)
        val t = { java.time.Instant.ofEpochMilli(now) }
        val ringing = WakeState.Ringing(alarm, t(), WakeUpProof.Steps(20), snoozesLeft = 2)
        WakeWindowReads.active = ringing.readsOften
        now += 2 * 60_000L
        val snoozed = WakeState.Snoozed(alarm, t().plusSeconds(9 * 60), snoozesLeft = 1)
        assertTrue(snoozed.readsOften)
        WakeWindowReads.active = snoozed.readsOften
        repeat(2) { now += 4 * 60_000L; assertEquals(WakeWindowReads.MS, interval()) }
        WakeWindowReads.active = ringing.copy(since = t(), snoozesLeft = 1).readsOften
        now += 2 * 60_000L
        WakeWindowReads.active = WakeState.AwakeCheck(alarm, t(), t().plusSeconds(3600), t()).readsOften
        assertEquals(WakeWindowReads.MS, interval())
        assertEquals(listOf("Wake-up: the watch is read every 4 min until you are up"), lines)
        // Only the end of the morning ends the reads.
        read = true
        WakeWindowReads.active = WakeState.Idle.readsOften
        assertEquals("Wake-up: the watch is read as usual again", lines.last())
        assertEquals(setting, interval())
    }
}
