package io.github.excusemi.pulsesquared.wakeup

import io.github.excusemi.pulsesquared.notifications.WeekendWindow
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchAlarmMapperTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(s: String) = ZonedDateTime.of(java.time.LocalDateTime.parse(s), zone)
    private val free = FreeDays(WeekendWindow())
    private val work = WakeAlarm("w", time = LocalTime.of(7, 0), days = WakeAlarm.WORK_DAYS, free = FreeRule(Mode.OFF), window = 30)

    private fun want(now: String, alarms: List<WakeAlarm> = listOf(work), handled: Instant? = null): WatchWant {
        val n = at(now)
        return WatchAlarmMapper.want(n.toInstant(), WakePlanner.occurrences(n.minus(WatchAlarmMapper.BACKUP), alarms, emptyList(), free, days = 3), zone, alarms.isNotEmpty(), handled)
    }

    @Test fun theNextWakeUpWithinADayGoesToTheWatch() {
        val w = want("2026-11-26T20:00")
        assertEquals(SmartValue(true, 7 * 60, 30), w.smart)
        assertEquals(SlotValue(true, 7 * 60 + 3), w.backup)
        // The next change: the wake-up has passed.
        assertEquals(at("2026-11-27T07:01").toInstant(), w.nextChange)
    }

    @Test fun aWakeUpMoreThanADayAwayIsNotWrittenYet() {
        // Friday after the alarm: Monday is too far, a watch alarm would ring on Saturday.
        val fri = want("2026-11-27T07:05")
        assertFalse(fri.smart!!.on)
        assertFalse(fri.backup!!.on)
        // Sunday from 07:01 Monday's comes within a day; 07:04 its backup.
        assertTrue(want("2026-11-29T07:02").smart!!.on)
        assertFalse(want("2026-11-29T07:02").backup!!.on)
        assertTrue(want("2026-11-29T07:05").backup!!.on)
        assertEquals(at("2026-11-29T07:01").toInstant(), want("2026-11-29T06:00").nextChange)
    }

    @Test fun theBackupStaysUntilYouAreUp() {
        // At 07:01 the smart alarm holds tomorrow's 07:00 already, the backup at 07:03 still rings this morning.
        val ringing = want("2026-11-26T07:01")
        assertEquals(SmartValue(true, 7 * 60, 30), ringing.smart)
        assertEquals(SlotValue(true, 7 * 60 + 3), ringing.backup)
        // Up at 07:01: the backup goes off (tomorrow's 07:03 is more than a day away).
        val up = want("2026-11-26T07:01", handled = at("2026-11-26T07:00").toInstant())
        assertFalse(up.backup!!.on)
    }

    @Test fun nothingIsManagedWithoutAlarms() {
        val w = want("2026-11-26T20:00", emptyList())
        assertNull(w.smart)
        assertNull(w.backup)
        assertNull(w.nextChange)
    }

    private val same = SmartValue::same

    @Test fun syncWritesWhatDiffersAndKnowsItsOwnWrites() {
        val want = SmartValue(true, 420, 30)
        val off = SmartValue(false, 420, 30)
        val first = WatchSync.step(want, off, Held(), same)
        assertEquals(want, first.write)
        assertEquals(Held(want), WatchSync.written(first.state))
        // Nothing to do when it holds the plan; an off value matches whatever its time.
        assertNull(WatchSync.step(SmartValue(false, 0), off, Held(off), same).write)
        // A write that failed and arrived later is not an edit on the watch.
        val later = WatchSync.step(want, want, first.state, same)
        assertFalse(later.edited)
        assertNull(later.write)
    }

    @Test fun anEditOnTheWatchHoldsUntilThePlanChanges() {
        val plan = SmartValue(true, 420, 30)
        val mine = SmartValue(true, 390, 30)
        val edit = WatchSync.step(plan, mine, Held(plan), same)
        assertTrue(edit.edited)
        assertNull(edit.write)
        // Reported once: the next sync with the same plan keeps it and says nothing.
        val again = WatchSync.step(plan, mine, edit.state, same)
        assertFalse(again.edited)
        assertNull(again.write)
        // The plan changes (the next wake-up): written again.
        val next = SmartValue(true, 480, 30)
        assertEquals(next, WatchSync.step(next, mine, again.state, same).write)
    }

    @Test fun aSnoozeStoppedOnTheWatchDoesNotTurnTheAlarmOffForGood() {
        val plan = SmartValue(true, 420, 30)
        val off = SmartValue(false, 420, 30)
        fun rang(seen: String?, now: String) = WatchAlarmMapper.rangOff(off, plan, seen?.let { at(it).toInstant() }, at(now).toInstant(), zone)
        // Read on at night, off after the morning's ring: the ring did it.
        assertTrue(rang("2026-11-26T22:00", "2026-11-27T08:00"))
        // Stopped early in the window (06:30 to 07:00) and read before 07:00.
        assertTrue(rang("2026-11-27T06:20", "2026-11-27T06:45"))
        // Off before the window came round, or long after the ring was seen: the person's own change.
        assertFalse(rang("2026-11-26T22:00", "2026-11-26T23:00"))
        assertFalse(rang("2026-11-27T07:10", "2026-11-27T21:00"))
        // Never read before: as it was.
        assertFalse(rang(null, "2026-11-27T08:00"))
        // Still on, or not on before: nothing rang it off.
        assertFalse(WatchAlarmMapper.rangOff(plan, plan, at("2026-11-26T22:00").toInstant(), at("2026-11-27T08:00").toInstant(), zone))
        assertFalse(WatchAlarmMapper.rangOff(off, off, at("2026-11-26T22:00").toInstant(), at("2026-11-27T08:00").toInstant(), zone))

        // Before the fix the off was taken as an edit and kept while tomorrow had the same time, so it never rang again.
        assertTrue(WatchSync.step(plan, off, Held(plan), same).edited)
        // Known as what the watch holds now, tomorrow's wake-up is written again.
        val next = WatchSync.step(plan, off, Held(off), same)
        assertFalse(next.edited)
        assertEquals(plan, next.write)
    }

    @Test fun theBuzzRisesAndTheHeartRateCounts() {
        assertEquals(WatchWakeUpBuzz.Round(1, 20_000), WatchWakeUpBuzz.round(0))
        assertEquals(WatchWakeUpBuzz.Round(2, 14_000), WatchWakeUpBuzz.round(2))
        assertEquals(WatchWakeUpBuzz.Round(4, 5_000), WatchWakeUpBuzz.round(20))
        assertTrue(WakeSigns.heartRose(52, 66))
        assertFalse(WakeSigns.heartRose(52, 60))
        assertFalse(WakeSigns.heartRose(0, 80))
        assertEquals(Duration.ofMinutes(4).toMillis(), io.github.excusemi.pulsesquared.ui.health.WakeWindowReads.interval(15 * 60_000L, inWindow = true))
        assertEquals(Duration.ofMinutes(4).toMillis(), io.github.excusemi.pulsesquared.ui.health.WakeWindowReads.interval(0, inWindow = true))
        assertEquals(15 * 60_000L, io.github.excusemi.pulsesquared.ui.health.WakeWindowReads.interval(15 * 60_000L, inWindow = false))
    }

    @Test fun aPlanTheWatchAlreadyHoldsNeedsNoRead() {
        val smart = SmartValue(true, 7 * 60, 30)
        val slot = SlotValue(true, 7 * 60 + 3)
        val want = WatchWant(smart, slot, null)
        assertTrue(WatchAlarmMapper.unchanged(want, Held(smart), Held(slot)))
        // A write that failed, a moved plan, or nothing known: read.
        assertFalse(WatchAlarmMapper.unchanged(want, Held(smart, attempted = smart), Held(slot)))
        assertFalse(WatchAlarmMapper.unchanged(want, Held(smart.copy(minutes = 6 * 60)), Held(slot)))
        assertFalse(WatchAlarmMapper.unchanged(want, Held(), Held(slot)))
        // An edit on the watch respected against this plan: nothing to write.
        assertTrue(WatchAlarmMapper.unchanged(want, Held(smart.copy(minutes = 6 * 60), respect = smart), Held(slot)))
        // Left alone: only when off or unknown.
        assertTrue(WatchAlarmMapper.unchanged(WatchWant(null, null, null), Held(SmartValue(false, 0)), Held()))
        assertFalse(WatchAlarmMapper.unchanged(WatchWant(null, null, null), Held(smart), Held()))
    }

    @Test fun theQuietNightHoldsTheReadAlsoAtANewLink() {
        val smart = SmartValue(true, 8 * 60, 30)
        val slot = SlotValue(true, 8 * 60 + 3)
        val want = WatchWant(smart, slot, null)
        // The watch reconnects in the quiet night and already holds 08:00 and 08:03: no read.
        assertTrue(WatchAlarmMapper.quietHold(reads = true, quiet = true, want, Held(smart), Held(slot), failed = false))
        // By day, after a failed write, with a changed plan, or nothing to read: no hold.
        assertFalse(WatchAlarmMapper.quietHold(reads = true, quiet = false, want, Held(smart), Held(slot), failed = false))
        assertFalse(WatchAlarmMapper.quietHold(reads = true, quiet = true, want, Held(smart), Held(slot), failed = true))
        assertFalse(WatchAlarmMapper.quietHold(reads = true, quiet = true, want, Held(smart.copy(minutes = 7 * 60)), Held(slot), failed = false))
        assertFalse(WatchAlarmMapper.quietHold(reads = false, quiet = true, want, Held(smart), Held(slot), failed = false))
    }
}
