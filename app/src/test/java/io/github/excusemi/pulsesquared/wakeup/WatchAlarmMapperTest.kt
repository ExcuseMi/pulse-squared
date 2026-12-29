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

    /** An alarm every day that stayed quiet at 07:00: tomorrow's names the same time, so its smart alarm waits a minute. */
    @Test fun quietAtItsTimeTakesBothBack() {
        val t = at("2026-11-26T07:00").toInstant()
        val daily = work.copy(days = java.time.DayOfWeek.entries.toSet())
        fun w(now: String) = at(now).let { n -> WatchAlarmMapper.want(n.toInstant(), WakePlanner.occurrences(n.minus(WatchAlarmMapper.BACKUP), listOf(daily), emptyList(), free, days = 3), zone, true, t, smartOff = setOf(t)) }
        assertFalse(w("2026-11-26T07:00").smart!!.on)
        assertFalse(w("2026-11-26T07:00").backup!!.on)
        assertEquals(at("2026-11-26T07:01").toInstant(), w("2026-11-26T07:00").nextChange)
        assertTrue(w("2026-11-26T07:01").smart!!.on)
        assertTrue(w("2026-11-26T07:04").backup!!.on)
    }

    @Test fun theSmartAlarmAloneIsTakenBack() {
        val n = at("2026-11-26T06:40")
        val occ = WakePlanner.occurrences(n.minus(WatchAlarmMapper.BACKUP), listOf(work), emptyList(), free, days = 3)
        val w = WatchAlarmMapper.want(n.toInstant(), occ, zone, true, smartOff = setOf(at("2026-11-26T07:00").toInstant()))
        assertFalse(w.smart!!.on)
        assertEquals(SlotValue(true, 7 * 60 + 3), w.backup)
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

    /** Every day 06:45, free days 09:30; free only by the weekend window (Fri 18:00 to Mon 07:00), no holiday. */
    private val daily = WakeAlarm("d", time = LocalTime.of(6, 45), days = WakeAlarm.EVERY_DAY, free = FreeRule(Mode.OTHER, 9 * 60 + 30), window = 30)

    @Test fun aWeekendMorningHoldsTheFreeDayTimeWithoutAHoliday() {
        val workSmart = SmartValue(true, 6 * 60 + 45, 30)
        val workSlot = SlotValue(true, 6 * 60 + 48)
        // Thursday evening: Friday is a work day.
        val thu = want("2027-03-04T21:00", listOf(daily))
        assertEquals(workSmart, thu.smart)
        assertEquals(workSlot, thu.backup)
        // Friday from 09:30 (Saturday within a day), Saturday evening and in the quiet night: the weekend's 09:30, backup 09:33.
        for (now in listOf("2027-03-05T10:00", "2027-03-05T23:30", "2027-03-06T22:30", "2027-03-07T02:00")) {
            val w = want(now, listOf(daily))
            assertEquals(now, SmartValue(true, 9 * 60 + 30, 30), w.smart)
            assertEquals(now, SlotValue(true, 9 * 60 + 33), w.backup)
        }
        // The change falls in the quiet night while the watch still holds the work-day time: the read is not held.
        val night = want("2027-03-06T02:00", listOf(daily))
        assertFalse(WatchAlarmMapper.quietHold(reads = true, quiet = true, night, Held(workSmart), Held(workSlot), failed = false))
        // Already written: held.
        assertTrue(WatchAlarmMapper.quietHold(reads = true, quiet = true, night, Held(night.smart!!), Held(night.backup!!), failed = false))
        // Sunday night before Monday: back to 06:45.
        assertEquals(workSlot, want("2027-03-07T22:00", listOf(daily)).backup)
    }

    @Test fun theHourlyCheckReadsAlsoInTheQuietNightAtMostOnceAnHour() {
        val smart = SmartValue(true, 9 * 60 + 30, 30)
        val slot = SlotValue(true, 9 * 60 + 33)
        val want = WatchWant(smart, slot, null)
        val checked = at("2027-03-06T01:10").toInstant()
        // Never checked, or an hour since: due, and the quiet night does not hold the read.
        assertTrue(WatchAlarmMapper.checkDue(null, checked))
        val due = WatchAlarmMapper.checkDue(checked, at("2027-03-06T02:10").toInstant())
        assertTrue(due)
        assertFalse(WatchAlarmMapper.quietHold(reads = true, quiet = true, want, Held(smart), Held(slot), failed = false, due = due))
        // Every trigger within the hour (a reconnect each 15 min, the half-hourly check): no second read.
        for (m in listOf(1L, 15L, 30L, 59L)) {
            val now = checked.plus(Duration.ofMinutes(m))
            val d = WatchAlarmMapper.checkDue(checked, now)
            assertFalse("$m min", d)
            assertTrue("$m min", WatchAlarmMapper.quietHold(reads = true, quiet = true, want, Held(smart), Held(slot), failed = false, due = d))
        }
        // A clock set back: due.
        assertTrue(WatchAlarmMapper.checkDue(checked, checked.minus(Duration.ofMinutes(5))))
    }

    @Test fun aStaleKnownStateAtNightIsCorrectedNotTakenAsAnEdit() {
        val plan = SlotValue(true, 9 * 60 + 33)
        val watch = SlotValue(true, 6 * 60 + 48)
        // The app knew the plan, the watch rings at another time.
        val stale = Held(known = plan)
        // In the quiet night: written, not respected as the person's edit.
        val night = WatchSync.step(plan, watch, stale, SlotValue::same, edits = false)
        assertEquals(plan, night.write)
        assertFalse(night.edited)
        // By day the same difference is the person's edit, kept until the plan changes.
        val day = WatchSync.step(plan, watch, stale, SlotValue::same)
        assertNull(day.write)
        assertTrue(day.edited)
        // Matching: no write.
        assertNull(WatchSync.step(plan, plan, stale, SlotValue::same, edits = false).write)
        val smartPlan = SmartValue(true, 9 * 60 + 30, 30)
        assertEquals(smartPlan, WatchSync.step(smartPlan, SmartValue(true, 6 * 60 + 45, 30), Held(known = smartPlan), SmartValue::same, edits = false).write)
    }

    @Test fun eachCheckSaysWhatItFound() {
        assertEquals("checked, as planned", WatchAlarmMapper.checkLine(emptyList(), written = true))
        val d = WatchAlarmMapper.difference("alarm 4", WatchAlarmMapper.shown(true, 6 * 60 + 48), WatchAlarmMapper.shown(true, 9 * 60 + 33))
        assertEquals("differed: alarm 4: watch 06:48, plan 09:33; written and read back", WatchAlarmMapper.checkLine(listOf(d), written = true))
        assertEquals("differed: alarm 4: watch 06:48, plan 09:33; not written yet", WatchAlarmMapper.checkLine(listOf(d), written = false))
        assertEquals("off", WatchAlarmMapper.shown(false, 7 * 60))
    }

    @Test fun aBackupLeftUnderAnEarlierIdIsNotHeldForTheQuietNight() {
        val smart = SmartValue(true, 9 * 60 + 30, 30)
        val slot = SlotValue(true, 9 * 60 + 33)
        val want = WatchWant(smart, slot, null)
        assertTrue(WatchAlarmMapper.quietHold(reads = true, quiet = true, want, Held(smart), Held(slot), failed = false, left = false))
        assertFalse(WatchAlarmMapper.quietHold(reads = true, quiet = true, want, Held(smart), Held(slot), failed = false, left = true))
    }

    @Test fun theBackupTakesAnAlarmThatAlreadyRingsAtItsTime() {
        val off = SlotValue(false, 12 * 60)
        val old = SlotValue(true, 6 * 60 + 48)
        // A new id of a watch that already holds the backup in alarm 4: that one, not a second copy in alarm 3.
        assertEquals(3, WatchAlarmMapper.claim(listOf(off, off, off, old), old))
        // Nothing rings at the time: the last alarm that is off.
        assertEquals(2, WatchAlarmMapper.claim(listOf(off, off, off, old), SlotValue(true, 9 * 60 + 33)))
        assertEquals(3, WatchAlarmMapper.claim(listOf(old, off, off, off), SlotValue(true, 9 * 60 + 33)))
        // Off at that time is no match; nothing wanted: none.
        assertEquals(3, WatchAlarmMapper.claim(listOf(off, off, off, off), SlotValue(true, 12 * 60)))
        assertNull(WatchAlarmMapper.claim(listOf(off, off, off, off), SlotValue(false, 0)))
        assertNull(WatchAlarmMapper.claim(listOf(old, old), SlotValue(true, 9 * 60 + 33)))
    }

    @Test fun aBackupLeftBehindIsFoundOnlyWhileItStillRingsAtItsTime() {
        val off = SlotValue(false, 12 * 60)
        val left = SlotValue(true, 6 * 60 + 48)
        val now = SlotValue(true, 9 * 60 + 33)
        val slots = listOf(off, off, left, now)
        // Alarm 3 still rings at the old work-day backup, the backup is alarm 4 now: alarm 3 is left behind.
        assertEquals(setOf(2), WatchAlarmMapper.leftBehind(slots, 3, listOf(2 to left)))
        // The person changed it, or turned it off: theirs.
        assertEquals(emptySet<Int>(), WatchAlarmMapper.leftBehind(listOf(off, off, SlotValue(true, 7 * 60 + 15), now), 3, listOf(2 to left)))
        assertEquals(emptySet<Int>(), WatchAlarmMapper.leftBehind(listOf(off, off, off, now), 3, listOf(2 to left)))
        // The same alarm as the backup now, or one the watch does not have: nothing.
        assertEquals(emptySet<Int>(), WatchAlarmMapper.leftBehind(slots, 2, listOf(2 to left)))
        assertEquals(emptySet<Int>(), WatchAlarmMapper.leftBehind(slots, 3, listOf(7 to left)))
    }

    private val workAndFree = WakeAlarm("m", time = LocalTime.of(7, 0), days = WakeAlarm.WORK_DAYS, free = FreeRule(Mode.OTHER, 9 * 60 + 30))

    @Test fun backupTimesAreEachWakeUpTimePlusTheBackup() {
        assertEquals(setOf(7 * 60 + 3, 9 * 60 + 33), WatchAlarmMapper.backupMinutes(listOf(workAndFree), emptyList()))
        // Past midnight, and a holiday time of its own.
        val late = WakeAlarm("l", time = LocalTime.of(23, 58), holiday = FreeRule(Mode.OTHER, 11 * 60))
        assertEquals(setOf(1, 11 * 60 + 3), WatchAlarmMapper.backupMinutes(listOf(late), emptyList()))
        // A one-off's time counts too.
        val occ = WakePlanner.occurrences(at("2026-11-26T20:00"), listOf(work), listOf(OneOff(java.time.LocalDate.of(2026, 11, 27), null, LocalTime.of(6, 10))), free, days = 2)
        assertTrue(6 * 60 + 13 in WatchAlarmMapper.backupMinutes(emptyList(), occ))
    }

    @Test fun aBackupWithNoRecordIsAStray() {
        val off = SlotValue(false, 12 * 60)
        val times = WatchAlarmMapper.backupMinutes(listOf(workAndFree), emptyList())
        // An empty store: alarm 3 rings at the work-day backup time, alarm 4 is the backup now.
        val slots = listOf(off, off, SlotValue(true, 7 * 60 + 3), SlotValue(true, 9 * 60 + 33), off)
        val names = listOf<String?>("", "", "", "", "")
        assertEquals(setOf(2), WatchAlarmMapper.strays(slots, names, 3, times))
        // No backup slot yet: both ring at a backup time and carry no name.
        assertEquals(setOf(2, 3), WatchAlarmMapper.strays(slots, names, null, times))
    }

    @Test fun thePersonsOwnAlarmsAreNoStrays() {
        val off = SlotValue(false, 12 * 60)
        val times = WatchAlarmMapper.backupMinutes(listOf(workAndFree), emptyList())
        val names = listOf<String?>("", "", "", "", "")
        // Another time, or off.
        assertEquals(emptySet<Int>(), WatchAlarmMapper.strays(listOf(off, off, SlotValue(true, 7 * 60 + 5), SlotValue(true, 9 * 60 + 33), off), names, 3, times))
        assertEquals(emptySet<Int>(), WatchAlarmMapper.strays(listOf(off, off, SlotValue(false, 7 * 60 + 3), SlotValue(true, 9 * 60 + 33), off), names, 3, times))
        val slots = listOf(off, off, SlotValue(true, 7 * 60 + 3), SlotValue(true, 9 * 60 + 33), off)
        // Named.
        assertEquals(emptySet<Int>(), WatchAlarmMapper.strays(slots, listOf("", "", "Daily", "", ""), 3, times))
        // Set to that time in the app; a time set there before does not count.
        assertEquals(emptySet<Int>(), WatchAlarmMapper.strays(slots, names, 3, times, own = mapOf(2 to 7 * 60 + 3)))
        assertEquals(setOf(2), WatchAlarmMapper.strays(slots, names, 3, times, own = mapOf(2 to 6 * 60)))
        // A watch content owner picked for it.
        assertEquals(emptySet<Int>(), WatchAlarmMapper.strays(slots, names, 3, times, chosen = setOf(2)))
        // No wake-up alarms: nothing is a backup.
        assertEquals(emptySet<Int>(), WatchAlarmMapper.strays(slots, names, 3, emptySet()))
    }

    @Test
    fun aPlanMadeAgainIsCoveredByACheckMomentsAgoForTheSameAlarms() {
        val checked = Instant.parse("2026-03-04T16:20:00Z")
        val plan = WatchWant(SmartValue(true, 6 * 60 + 45, 30), SlotValue(true, 7 * 60 + 18), null)
        val soon = checked.plusSeconds(40)
        assertTrue(WatchAlarmMapper.planCheckCovered(checked, plan, soon, plan.copy(nextChange = soon), failed = false, left = false))
        // Another smart alarm or backup: read and written.
        assertFalse(WatchAlarmMapper.planCheckCovered(checked, plan, soon, plan.copy(smart = SmartValue(true, 7 * 60, 30)), failed = false, left = false))
        assertFalse(WatchAlarmMapper.planCheckCovered(checked, plan, soon, plan.copy(backup = SlotValue(false, 0)), failed = false, left = false))
        // The quiet span is over, or no check went through yet.
        assertFalse(WatchAlarmMapper.planCheckCovered(checked, plan, checked.plus(WatchAlarmMapper.PLAN_CHECK_QUIET), plan, failed = false, left = false))
        assertFalse(WatchAlarmMapper.planCheckCovered(null, null, soon, plan, failed = false, left = false))
        // A failed write, backups to clear or a clock set back: read again.
        assertFalse(WatchAlarmMapper.planCheckCovered(checked, plan, soon, plan, failed = true, left = false))
        assertFalse(WatchAlarmMapper.planCheckCovered(checked, plan, soon, plan, failed = false, left = true))
        assertFalse(WatchAlarmMapper.planCheckCovered(checked, plan, checked.minusSeconds(5), plan, failed = false, left = false))
    }

    @Test
    fun aFailedReadDoesNotCoverTheNextPlanMadeAgain() {
        val checked = Instant.parse("2026-03-04T16:20:00Z")
        val plan = WatchWant(SmartValue(true, 6 * 60 + 45, 30), SlotValue(true, 7 * 60 + 18), null)
        // A check went through; a read 20 s later fails: the check before no longer covers the next plan made again.
        val ok = WatchAlarmMapper.lastCheckAfter(true, checked, plan)
        assertEquals(checked to plan, ok)
        val broken = WatchAlarmMapper.lastCheckAfter(false, checked.plusSeconds(20), plan)
        assertNull(broken)
        assertFalse(WatchAlarmMapper.planCheckCovered(broken?.first, broken?.second, checked.plusSeconds(40), plan, failed = false, left = false))
    }

    @Test
    fun aCheckThatBrokeOffSaysReadOrWrittenAndWhy() {
        assertEquals("not read (the half-hourly check): the watch did not answer, checked again at the next link or the hourly check",
            WatchAlarmMapper.brokenCheckLine(true, "the half-hourly check", "The watch did not answer."))
        assertEquals("not written (the watch connected): the watch did not answer, checked again at the next link or the hourly check",
            WatchAlarmMapper.brokenCheckLine(false, "the watch connected", ""))
        assertEquals("not read (x): BLE link lost, checked again at the next link or the hourly check",
            WatchAlarmMapper.brokenCheckLine(true, "x", "BLE link lost"))
    }

    @Test
    fun aSmartAlarmThatDidNotAnswerIsANotReadWithThatCause() {
        // The smart alarm got no answer, then the next read found no watch to call: the first cause is said, as a read.
        val cause = WatchAlarmMapper.brokenCause(noAnswer = true, linkLost = true, error = "No watch connected")
        assertEquals("not read (the watch connected): the watch did not answer in time, checked again at the next link or the hourly check",
            WatchAlarmMapper.brokenCheckLine(WatchAlarmMapper.brokeOffReading(readFailed = false, writing = false), "the watch connected", cause))
    }

    @Test
    fun aLinkLostMidReadSaysSo() {
        assertEquals("not read (the half-hourly check): the link to the watch was lost, checked again at the next link or the hourly check",
            WatchAlarmMapper.brokenCheckLine(WatchAlarmMapper.brokeOffReading(false, false), "the half-hourly check",
                WatchAlarmMapper.brokenCause(noAnswer = false, linkLost = true, error = "")))
        assertEquals("the error itself when neither", "Timed out", WatchAlarmMapper.brokenCause(false, false, "Timed out"))
    }

    @Test
    fun aCheckThatBrokeOffWhileWritingIsNotWritten() {
        assertFalse(WatchAlarmMapper.brokeOffReading(readFailed = false, writing = true))
        assertTrue("a read after a write that failed", WatchAlarmMapper.brokeOffReading(readFailed = true, writing = true))
    }
}
