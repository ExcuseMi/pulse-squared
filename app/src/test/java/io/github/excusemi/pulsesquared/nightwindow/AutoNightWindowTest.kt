package io.github.excusemi.pulsesquared.nightwindow

import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Night
import io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Source
import io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Moved
import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.utils.HhMm
import io.github.excusemi.pulsesquared.wakeup.OneOff
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import io.github.excusemi.pulsesquared.ui.sleep.AutoWindowUi
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The automatic sleep hours: where the steady block goes, when it moves, the app's own night inside it, and when and what is written. */
class AutoNightWindowTest {
    private fun night(day: Int, ah: Int, am: Int, uh: Int, um: Int): Night {
        val a = if (ah >= 12) LocalDateTime.of(2026, 12, day - 1, ah, am) else LocalDateTime.of(2026, 12, day, ah, am)
        return Night(a, LocalDateTime.of(2026, 12, day, uh, um))
    }

    private fun AutoNightWindow.Plan.text() = listOf(start, end, own, bed, wake).joinToString(" ") { HhMm.of(it) }
    private val five = listOf(night(2, 23, 10, 7, 5), night(3, 23, 40, 6, 50), night(4, 0, 20, 7, 20), night(5, 22, 55, 7, 0), night(6, 23, 20, 7, 40))

    @Test fun twelveHoursBackFromTheEndWhenThatCostsNothing() {
        // Medians 23:20 and 07:05: the end 08:00 (07:00 plus the least margin), the start 12 h before it; the app's own
        // night from 22:15 (23:15 minus 1 h); the usual bedtime and wake-up are the medians to 5 min, not the block.
        val p = AutoNightWindow.plan(five, Source.WATCH, full = true)!!
        assertEquals("20:00 08:00 22:15 23:20 07:05", p.text())
        assertEquals(mapOf("night_start" to "20:00", "night_end" to "08:00", "bedtime" to "23:20", "wake_time" to "07:05"), p.values)
        assertTrue(p.early)
        assertEquals(5, p.nights)
        assertTrue(p.explain(), p.explain().contains("hours 20:00 to 08:00 (12 h, the full 12 h back from the end"))
        assertTrue(p.explain(), p.explain().contains("start set 3 h 15 min before the usual bedtime to cover early nights, the app's own night starts at 22:15"))
    }

    @Test fun shorterWhenTwelveHoursWouldCostBatteryOrMuteTheEvening() {
        val today = LocalDate.of(2026, 12, 16)
        val week = (10..16).map { night(it, 23, 0, 7, 0) }
        // Nothing earlier in the four weeks: the usual bedtime minus its hour, as the rule of before; the own night is the block.
        val plain = AutoNightWindow.plan(week, Source.WATCH, today)!!
        assertEquals("22:00 08:00 22:00 23:00 07:00", plain.text())
        assertFalse(plain.early)
        // One night three weeks ago began at 21:40: the block starts an hour before it, the own night stays at 22:00.
        val early = AutoNightWindow.plan(week + night(3, 21, 40, 6, 0), Source.WATCH, today)!!
        assertEquals("20:30 08:00 22:00 23:00 07:00", early.text())
        assertEquals(7, early.nights)
        // Older than 28 days: not counted.
        assertEquals("22:00", HhMm.of(AutoNightWindow.plan(week + Night(LocalDateTime.of(2026, 11, 10, 20, 0), LocalDateTime.of(2026, 11, 11, 6, 0)), Source.WATCH, today)!!.start))
        // An earliest night that would make more than 12 h: 12 h back from the end, the end kept.
        assertEquals("20:00 08:00", AutoNightWindow.plan(week + night(3, 18, 30, 6, 0), Source.WATCH, today)!!.let { HhMm.of(it.start) + " " + HhMm.of(it.end) })
    }

    @Test fun whatDecidesTheFullLength() {
        fun full(hr: String?, quiet: String?) = AutoNightWindow.full(mapOf("hr_measurement" to hr, "notification_off_at_night" to quiet))
        assertEquals(true, full("always", "always"))
        assertEquals(true, full("always", "except_training"))
        assertEquals("no notifications at all: none to mute", true, full("always", "off"))
        assertEquals("measuring through the block costs battery", false, full("activities", "always"))
        assertEquals("the evening's notifications would be muted", false, full("always", "except_night"))
        assertEquals(false, full("always", "except_training_or_night"))
        // One of the two not read: not known, whatever the other says.
        assertNull(full(null, null))
        assertNull(full("always", null))
        assertNull(full(null, "except_night"))
    }

    /** Someone who gets up late: an alarm at noon or later is the morning's too, up to 4 h after the usual wake-up. */
    @Test fun anAlarmAtNoonOrLaterKeepsTheEndAfterIt() {
        val late = (2..6).map { night(it, 3, 0, 11, 0) }
        // No alarm: the end an hour after the usual 11:00.
        assertEquals("00:00 12:00", AutoNightWindow.plan(late, Source.WATCH, full = true)!!.text().take(11))
        for ((alarm, hours) in listOf(12 * 60 to "01:00 13:00", 12 * 60 + 30 to "01:30 13:30")) {
            val p = AutoNightWindow.plan(late, Source.WATCH, alarm = alarm, full = true)!!
            assertEquals("$alarm", hours, p.text().take(11))
            assertEquals(alarm, p.alarm)
        }
        // Not the morning's: more than 4 h after the usual wake-up, or in the evening before bed.
        for (alarm in listOf(15 * 60 + 15, 18 * 60, 23 * 60)) assertNull("$alarm", AutoNightWindow.plan(late, Source.WATCH, alarm = alarm, full = true)!!.alarm)
        // The block that ends at noon sees it as outside, and moves.
        val now = AutoNightWindow.plan(late, Source.WATCH, alarm = 11 * 60, full = true)!!
        assertEquals("00:00 12:00", now.text().take(11))
        assertFalse(AutoNightWindow.alarmOutside(now, 11 * 60))
        assertFalse("at the end is inside", AutoNightWindow.alarmOutside(now, 12 * 60))
        assertTrue(AutoNightWindow.alarmOutside(now, 12 * 60 + 30))
        assertEquals(Moved.ALARM, AutoNightWindow.move(now, now, 12 * 60 + 30))
        assertFalse(AutoNightWindow.alarmOutside(now, 18 * 60))
        assertFalse(AutoNightWindow.alarmOutside(now, 1 * 60))
        // An early riser's block (to 08:00) is not moved by a lunch alarm.
        assertFalse(AutoNightWindow.alarmOutside(AutoNightWindow.plan(five, Source.WATCH, full = true)!!, 12 * 60 + 30))
    }

    @Test fun keptToTheWatchsSixToTwelveHours() {
        val short = AutoNightWindow.plan(List(3) { night(it + 1, 2, 0, 5, 0) }, Source.WATCH)!!
        assertEquals("00:00 06:00 01:00", listOf(short.start, short.end, short.own).joinToString(" ") { HhMm.of(it) })
        val long = AutoNightWindow.plan(List(3) { night(it + 2, 21, 0, 11, 0) }, Source.WATCH)!!
        assertEquals("00:00 12:00 00:00", listOf(long.start, long.end, long.own).joinToString(" ") { HhMm.of(it) })
    }

    @Test fun atLeastThreeRealNights() {
        assertNull(AutoNightWindow.plan(List(2) { night(it + 2, 23, 0, 7, 0) }, Source.WATCH))
        // A record of 20 minutes or of 15 hours is no night: left out, also as the earliest one.
        val bad = listOf(Night(LocalDateTime.of(2026, 12, 8, 15, 0), LocalDateTime.of(2026, 12, 8, 15, 20)), Night(LocalDateTime.of(2026, 12, 8, 17, 0), LocalDateTime.of(2026, 12, 9, 8, 0)))
        assertNull(AutoNightWindow.plan(List(2) { night(it + 2, 23, 0, 7, 0) } + bad, Source.WATCH))
        assertEquals("22:00", HhMm.of(AutoNightWindow.plan(List(3) { night(it + 2, 23, 0, 7, 0) } + bad, Source.WATCH)!!.start))
        // The medians are of the newest seven.
        val old = List(5) { night(it + 2, 21, 0, 5, 0) }
        val new = List(7) { night(it + 10, 23, 0, 7, 0) }
        assertEquals("23:00", HhMm.of(AutoNightWindow.plan(old + new, Source.WATCH)!!.bed))
    }

    @Test fun anAlarmLaterThanTheUsualWakeMovesTheEnd() {
        val nights = List(3) { night(it + 2, 23, 0, 7, 0) }
        val late = AutoNightWindow.plan(nights, Source.WATCH, alarm = 8 * 60 + 30, full = true)!!
        assertEquals("21:30 09:30", HhMm.of(late.start) + " " + HhMm.of(late.end))
        assertEquals(8 * 60 + 30, late.alarm)
        val early = AutoNightWindow.plan(nights, Source.WATCH, alarm = 6 * 60)!!
        assertEquals("08:00", HhMm.of(early.end))
        assertNull(early.alarm)
    }

    @Test fun theBlockMovesOnlyWhenItMust() {
        val now = AutoNightWindow.plan(five, Source.WATCH, full = true)!!
        assertEquals(Moved.FIRST, AutoNightWindow.move(null, now, null))
        // An hour or less elsewhere: it stays; more: the rhythm shifted.
        assertNull(AutoNightWindow.move(now, now.copy(start = now.start + 60, end = now.end + 60), null))
        assertNull(AutoNightWindow.move(now, now.copy(start = now.start - 45, end = now.end - 45), null))
        assertEquals(Moved.RHYTHM, AutoNightWindow.move(now, now.copy(start = now.start + 75, end = now.end + 75), null))
        // An alarm after the end (08:00); one before it is inside.
        assertEquals(Moved.ALARM, AutoNightWindow.move(now, now, 8 * 60 + 15))
        assertNull(AutoNightWindow.move(now, now, 7 * 60 + 45))
        assertFalse("an evening alarm is not the morning's", AutoNightWindow.alarmOutside(now, 19 * 60))
        // Moved for an alarm, the alarm gone: back.
        val forAlarm = now.copy(start = 21 * 60 + 30, end = 9 * 60 + 30, alarm = 8 * 60 + 30, moved = Moved.ALARM)
        assertEquals(Moved.ALARM_OVER, AutoNightWindow.move(forAlarm, now, null))
        assertEquals(Moved.LENGTH, AutoNightWindow.move(now, now.copy(full = false), null))
    }

    @Test fun aBlockThatStaysTakesTodaysUsualTimesAndOwnNight() {
        val now = AutoNightWindow.plan(five, Source.WATCH, full = true)!!.copy(moved = Moved.RHYTHM, day = LocalDate.of(2026, 12, 6))
        val next = now.copy(start = now.start + 30, end = now.end + 30, own = 22 * 60 + 45, bed = 23 * 60 + 50, wake = 7 * 60 + 35, nights = 7, day = LocalDate.of(2026, 12, 9), moved = Moved.FIRST)
        val kept = AutoNightWindow.kept(now, next)
        assertEquals("20:00 08:00 22:45 23:50 07:35", kept.text())
        assertEquals(Moved.RHYTHM to LocalDate.of(2026, 12, 6), kept.moved to kept.day)
        // An own night outside the block that is on the watch: the block's start.
        assertEquals(now.start, AutoNightWindow.kept(now, next.copy(own = 19 * 60)).own)
        assertEquals(now.start, AutoNightWindow.kept(now, next.copy(own = 20 * 60 + 10)).own)
    }

    @Test fun thePhonesNightsAreAsleepToTheAwakeAfterIt() {
        val z = ZoneId.systemDefault()
        fun ms(d: Int, h: Int, m: Int) = LocalDateTime.of(2026, 12, d, h, m).atZone(z).toInstant().toEpochMilli()
        val changes = listOf(
            ms(1, 23, 0) to true, ms(2, 7, 0) to false,
            ms(2, 14, 0) to true, ms(2, 14, 40) to false, // a nap: too short
            ms(2, 23, 30) to true, ms(3, 6, 45) to false,
        )
        val n = AutoNightWindow.phoneNights(changes, LocalDateTime.of(2026, 12, 3, 15, 0), z)
        assertEquals(listOf(LocalDateTime.of(2026, 12, 1, 23, 0), LocalDateTime.of(2026, 12, 2, 23, 30)), n.map { it.asleep })
    }

    @Test fun onlyWhatMovedFifteenMinutesOrMore() {
        val p = AutoNightWindow.Plan(23 * 60, 7 * 60, 22 * 60 + 30, 7 * 60 + 30, 22 * 60 + 30, 7, Source.WATCH)
        val c = AutoNightWindow.changes(mapOf("night_start" to "22:20", "night_end" to "07:00", "bedtime" to "22:50", "wake_time" to null), p)
        assertEquals(mapOf("night_end" to "07:30", "wake_time" to "07:00"), c)
        // Across midnight: 23:50 to 00:05 is 15 minutes.
        assertTrue(AutoNightWindow.changes(mapOf("night_start" to "23:50"), p.copy(start = 5)).containsKey("night_start"))
    }

    @Test fun dueInTheAfternoonOnceADay() {
        assertFalse(AutoNightWindow.due(LocalDateTime.of(2026, 12, 4, 13, 59), null))
        assertTrue(AutoNightWindow.due(LocalDateTime.of(2026, 12, 4, 14, 0), "2026-12-03"))
        assertFalse(AutoNightWindow.due(LocalDateTime.of(2026, 12, 4, 18, 0), "2026-12-04"))
    }

    @Test fun theBlockIsKeptWithItsDayAndAPlanOfBeforeCountsAsNone() {
        val p = AutoNightWindow.Plan(60, 630, 1380, 690, 0, 4, Source.PHONE, 405, true, Moved.ALARM, LocalDate.of(2026, 12, 31), 65, 625)
        assertEquals(p, AutoNightWindow.Plan.decode(p.encode()))
        // The daily plan of the version before (15 parts) is not a block: the first run places one.
        for (none in listOf(null, "", "60|630|30|660|4|PHONE|FREE|NO_ALARM|true|405|true|SHORT|90|75|2026-12-31", p.encode().substringBeforeLast('|'), p.copy(day = null).encode()))
            assertEquals("$none", null, AutoNightWindow.Plan.decode(none))
    }

    // ---- The run ----

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val lines = ArrayList<String>()
    private val store = AutoNightWindow.Store(WatchStore(Mem()))
    private val written = ArrayList<Pair<String, String>>()
    private var onWatch: Map<String, Any?> = mapOf("night_start" to "21:00", "night_end" to "09:30", "bedtime" to "23:00", "wake_time" to "07:00",
        "hr_measurement" to "activities", "notification_off_at_night" to "always")
    private val rows = (1..7).map { d ->
        val day = LocalDate.of(2026, 12, d)
        NightRow(day.toString(), fellAsleep = "${day.minusDays(1)}T23:00:00", wokeUp = "${day}T07:00:00", totalMin = 470)
    }
    private var alarms: List<WakeAlarm> = emptyList()
    private val fake = object : AutoNightWindowRunner.Io {
        override fun watchNights() = rows
        override fun phoneChanges() = emptyList<Pair<Long, Boolean>>()
        override fun wake() = WakeUpRuntime.Inputs(alarms, emptyList(), FreeDays(), emptyList())
        override suspend fun read() = onWatch
        override suspend fun write(values: Map<String, String>): Map<String, WriteOutcome> { written += values.toList(); return values.mapValues { WriteOutcome.Done } }
    }

    @After fun tearDown() { AutoNightWindowRunner.log = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) } }

    private val afternoon = LocalDateTime.of(2026, 12, 7, 15, 0)

    @Test fun offByDefaultThenSetInTheAfternoonOnceNeverInTheQuietNight() = runBlocking {
        AutoNightWindowRunner.resetForTest()
        AutoNightWindowRunner.log = { lines += it }
        assertFalse("off by default", AutoNightWindowRunner.run(store, "w", afternoon, fake, null))
        store.setOn("w", true)
        assertFalse("not in the morning", AutoNightWindowRunner.run(store, "w", afternoon.withHour(10), fake, null))
        assertFalse("never in the quiet night", AutoNightWindowRunner.run(store, "w", afternoon, fake, "the night window"))
        assertTrue(lines.single().startsWith("Automatic night window: not checked now, the quiet night holds"))
        assertTrue(AutoNightWindowRunner.run(store, "w", afternoon, fake, null))
        // The heart rate sensor is not always on: not the full 12 h. The usual bedtime and wake-up are on the watch already.
        assertEquals(listOf("night_start" to "22:00", "night_end" to "08:00"), written)
        assertEquals("Automatic night window: set night_start 22:00, night_end 08:00; from the last 7 nights (the watch's recorded nights): " +
            "asleep about 23:00, up about 07:00; hours 22:00 to 08:00 (10 h, not the full 12 h: the heart rate sensor is not always on or notifications are quiet at night); " +
            "placed for the first time on 2026-12-07 [w]", lines.last())
        assertFalse("once a day", AutoNightWindowRunner.run(store, "w", afternoon.withHour(18), fake, null))
        // The next day nothing moved: kept, said.
        onWatch = mapOf("night_start" to "22:00", "night_end" to "08:00", "bedtime" to "23:00", "wake_time" to "07:00")
        assertTrue(AutoNightWindowRunner.run(store, "w", afternoon.plusDays(1), fake, null))
        assertEquals(2, written.size)
        assertTrue(lines.last(), lines.last().startsWith("Automatic night window: kept, nothing moved more than 60 min; from the last 7 nights"))
        assertEquals("the day it was placed stays", LocalDate.of(2026, 12, 7), store.plan("w")!!.day)
    }

    /** A settings read without the heart rate or quiet notifications value says nothing about the length. */
    @Test fun aReadWithoutAValueNeitherShortensTheBlockNorPlacesAShortOne() = runBlocking {
        AutoNightWindowRunner.resetForTest()
        AutoNightWindowRunner.log = { lines += it }
        store.setOn("w", true)
        val hours = mapOf<String, Any?>("night_start" to "21:00", "night_end" to "09:30", "bedtime" to "23:00", "wake_time" to "07:00")
        val known = hours + mapOf("hr_measurement" to "always", "notification_off_at_night" to "always")
        // No block yet: the day is not counted, nothing is written, the next check reads again.
        onWatch = hours + ("hr_measurement" to "always")
        assertFalse(AutoNightWindowRunner.run(store, "w", afternoon, fake, null))
        assertTrue(written.toString(), written.isEmpty())
        assertNull(store.plan("w"))
        assertEquals("Automatic night window: not placed now, the heart rate or quiet notifications setting was not read; tried again at the next check [w]", lines.last())
        onWatch = known
        assertTrue(AutoNightWindowRunner.run(store, "w", afternoon.plusMinutes(2), fake, null))
        assertEquals(listOf("night_start" to "20:00", "night_end" to "08:00"), written)
        // The next day the read gives no value: the 12 h block stays, nothing is written.
        onWatch = mapOf("night_start" to "20:00", "night_end" to "08:00", "bedtime" to "23:00", "wake_time" to "07:00")
        assertTrue(AutoNightWindowRunner.run(store, "w", afternoon.plusDays(1), fake, null))
        assertEquals(2, written.size)
        assertTrue(store.plan("w")!!.full)
        assertTrue(lines.last(), lines.last().startsWith("Automatic night window: kept, nothing moved"))
        // A value that is read and says otherwise does move it.
        onWatch = onWatch + mapOf("hr_measurement" to "activities", "notification_off_at_night" to "always")
        assertTrue(AutoNightWindowRunner.run(store, "w", afternoon.plusDays(2), fake, null))
        assertEquals(Moved.LENGTH, store.plan("w")!!.moved)
    }

    /** Never read on a day: after the day's tries the block is placed as not free, the shorter one. */
    @Test fun aValueNeverReadTodayGivesTheShorterBlockAfterTheTries() = runBlocking {
        AutoNightWindowRunner.resetForTest()
        store.setOn("w", true)
        onWatch = onWatch - "hr_measurement"
        repeat(AutoNightWindowRunner.WRITE_TRIES - 1) { assertFalse(AutoNightWindowRunner.run(store, "w", afternoon.plusMinutes(2L * it), fake, null)) }
        assertTrue(AutoNightWindowRunner.run(store, "w", afternoon.plusMinutes(10), fake, null))
        assertEquals(listOf("night_start" to "22:00", "night_end" to "08:00"), written)
    }

    @Test fun alwaysMeasuringAndNeverQuietGetsTheFullTwelveHoursAndTheAppsNightStaysAtTheUsualBedtime() = runBlocking {
        AutoNightWindowRunner.resetForTest()
        store.setOn("w", true)
        onWatch = onWatch + mapOf("hr_measurement" to "always", "notification_off_at_night" to "always")
        assertTrue(AutoNightWindowRunner.run(store, "w", afternoon, fake, null))
        assertEquals(listOf("night_start" to "20:00", "night_end" to "08:00"), written)
        assertEquals(io.github.excusemi.pulsesquared.utils.NightGuard.Own(20 * 60, 8 * 60, 22 * 60, 15), store.own("w"))
        // Off: the hours are the person's again, whatever the watch holds.
        store.setOn("w", false)
        assertNull(store.own("w"))
    }

    /**
     * Turned off, then the hours set by hand to 22:00 to 10:00: what the automatic hours left in the usual bedtime and
     * wake-up are the person's own usual times, inside those hours, so the night is 22:00 to 10:00. Before, they held
     * the block's start and end and stretched the night (and the quiet night after it) to the block's end.
     */
    @Test fun turnedOffWhatItLeftOnTheWatchDoesNotStretchTheNight() = runBlocking {
        AutoNightWindowRunner.resetForTest()
        store.setOn("w", true)
        onWatch = mapOf("night_start" to "03:00", "night_end" to "12:00", "bedtime" to "03:00", "wake_time" to "12:00", "hr_measurement" to "always", "notification_off_at_night" to "always")
        assertTrue(AutoNightWindowRunner.run(store, "w", afternoon, fake, null))
        val left = onWatch + written.toMap()
        assertEquals(mapOf("night_start" to "20:00", "night_end" to "08:00", "bedtime" to "23:00", "wake_time" to "07:00"), left.filterKeys { it in AutoNightWindow.IDS })
        store.setOn("w", false)
        val byHand = left + mapOf("night_start" to "22:00", "night_end" to "10:00")
        val night = io.github.excusemi.pulsesquared.utils.NightGuard.window(io.github.excusemi.pulsesquared.utils.NightGuard.owned(byHand, store.own("w")))
        assertEquals("22:00 to 10:00", io.github.excusemi.pulsesquared.utils.NightGuard.text(night))
        assertEquals("not changed during the night window 22:00 to 10:00, held until 12:00: it can cost the night's sleep record",
            io.github.excusemi.pulsesquared.utils.NightGuard.reason(night, 12 * 60))
    }

    @Test fun aLaterAlarmOutsideTheBlockMovesItBeforeTheNightAtMostTwiceADay() = runBlocking {
        AutoNightWindowRunner.resetForTest()
        AutoNightWindowRunner.log = { lines += it }
        store.setOn("w", true)
        assertTrue(AutoNightWindowRunner.run(store, "w", afternoon, fake, null))
        onWatch = onWatch + mapOf("night_start" to "22:00", "night_end" to "08:00")
        written.clear()
        // An alarm inside the block changes nothing.
        alarms = listOf(WakeAlarm("a", time = LocalTime.of(7, 30), days = java.time.DayOfWeek.entries.toSet()))
        assertFalse(AutoNightWindowRunner.run(store, "w", afternoon.withHour(19), fake, null))
        // Set to 09:10 in the evening: outside. Not in the quiet night; else moved now, the end an hour after it.
        alarms = listOf(WakeAlarm("a", time = LocalTime.of(9, 10), days = java.time.DayOfWeek.entries.toSet()))
        assertFalse(AutoNightWindowRunner.run(store, "w", afternoon.withHour(19), fake, "the night window"))
        assertEquals(emptyList<Pair<String, String>>(), written)
        assertTrue(AutoNightWindowRunner.run(store, "w", afternoon.withHour(19), fake, null))
        // More than 12 h with the start of before: the start gives way.
        assertEquals(listOf("night_start" to "22:15", "night_end" to "10:15"), written)
        assertEquals(Moved.ALARM, store.plan("w")!!.moved)
        assertTrue(lines.last(), lines.last().contains("the end after the 09:10 alarm") && lines.last().contains("the coming alarm was after its end on 2026-12-07"))
        // The night has begun (22:15): nothing more, whatever the alarm.
        onWatch = onWatch + mapOf("night_start" to "22:15", "night_end" to "10:15")
        alarms = listOf(WakeAlarm("a", time = LocalTime.of(11, 0), days = java.time.DayOfWeek.entries.toSet()))
        assertFalse(AutoNightWindowRunner.run(store, "w", afternoon.withHour(22).withMinute(20), fake, null))
        // Before it: a second move, then no third.
        assertTrue(AutoNightWindowRunner.run(store, "w", afternoon.withHour(21), fake, null))
        alarms = listOf(WakeAlarm("a", time = LocalTime.of(11, 45), days = java.time.DayOfWeek.entries.toSet()))
        assertFalse(AutoNightWindowRunner.run(store, "w", afternoon.withHour(21).withMinute(30), fake, null))
        assertEquals(listOf("night_end" to "10:15", "night_end" to "12:00"), written.filter { it.first == "night_end" })
    }

    private val evening = LocalDateTime.of(2026, 12, 7, 22, 43)
    private val old = AutoNightWindow.Plan(75, 450, 15, 510, 15, 4, Source.WATCH, day = LocalDate.of(2026, 11, 12))
    private fun page(now: LocalDateTime, quiet: Boolean = false, watch: String = "w") = AutoWindowUi.of(store, watch, now, quiet)

    @Test fun turningItOnForgetsTheOldBlockAndPlacesOneAtOnce() = runBlocking {
        AutoNightWindowRunner.resetForTest()
        AutoNightWindowRunner.log = { lines += it }
        store.setPlan("w", old)
        store.setDay("w", "2026-12-07")
        store.setPlan("other", old)
        val before = AutoNightWindowRunner.changed.value
        AutoNightWindowRunner.turn(store, "w", true) {
            assertEquals("the page before the block is there", AutoWindowUi(true, null, AutoNightWindow.Wait.WATCH), page(evening))
            assertEquals("Automatic night window: turned on by hand [w]", lines.last())
            assertTrue("the page reads again", AutoNightWindowRunner.changed.value > before)
            assertTrue("also with a run of today before it", AutoNightWindowRunner.run(store, "w", evening, fake, null))
        }
        val shown = page(evening)
        assertEquals(evening.toLocalDate(), shown.plan!!.day)
        assertEquals(22 * 60, shown.plan!!.start)
        assertEquals("the other watch keeps its own", old, page(evening, watch = "other").plan)
        // Off: forgotten too, and nothing runs.
        AutoNightWindowRunner.turn(store, "w", false) { throw AssertionError("nothing to check") }
        assertEquals(null, store.plan("w"))
    }

    /**
     * A plan of an older version does not read (0.1.513: 12 fields, 0.1.524: 14, 0.1.525: 15): it is never shown, the
     * run of that day counts for nothing, so the block is placed at the next check, once; until then nothing is
     * written, the watch keeps its hours.
     */
    @Test fun afterAnUpdateAnOlderPlanIsNotShownAndTheBlockIsPlacedOnce() = runBlocking {
        for (fields in listOf(12, 14, 15)) {
            AutoNightWindowRunner.resetForTest()
            AutoNightWindowRunner.log = { lines += it }
            written.clear()
            val ws = WatchStore(Mem())
            val s = AutoNightWindow.Store(ws)
            s.setOn("w", true)
            val text = (listOf(75, 450, 1365, 450, 4, "WATCH") + List(fields - 6) { "-" }).joinToString("|")
            fun older() { ws.put("w", AutoNightWindow.Store.PLAN, text); ws.put("w", AutoNightWindow.Store.DAY_KEY, "2026-12-07") }
            fun page(now: LocalDateTime) = AutoWindowUi.of(s, "w", now, false)
            older()
            assertEquals("$fields: the switch stays on", true, page(evening).on)
            assertEquals("$fields: no old plan on the page", null, page(evening).plan)
            assertEquals("$fields: nor as the app's own night", null, s.own("w"))
            assertEquals(AutoNightWindow.Wait.WATCH, page(evening).wait)
            assertEquals("nor after midnight", AutoNightWindow.Wait.AFTERNOON, page(evening.plusHours(3)).wait)
            assertTrue("$fields: nothing written before the run", written.isEmpty())
            assertTrue(AutoNightWindowRunner.run(s, "w", evening, fake, null))
            assertEquals(evening.toLocalDate(), page(evening).plan!!.day)
            assertFalse(AutoNightWindowRunner.run(s, "w", evening.plusMinutes(2), fake, null))
            // Too few nights: that run counts, no new one every 2 minutes, and the page says what is missing.
            older()
            val none = object : AutoNightWindowRunner.Io by fake { override fun watchNights() = emptyList<NightRow>() }
            assertTrue(AutoNightWindowRunner.run(s, "w", evening, none, null))
            assertFalse(AutoNightWindowRunner.run(s, "w", evening.plusMinutes(2), none, null))
            assertEquals(AutoNightWindow.Wait.NIGHTS, page(evening).wait)
            assertEquals(null, page(evening).plan)
        }
    }

    @Test fun whatTheNextPlanWaitsFor() {
        val w = AutoNightWindow.Wait.entries.associateBy { it.name }
        assertEquals(w["AFTERNOON"], AutoNightWindow.wait(evening.withHour(10), "2026-12-06", false))
        assertEquals("the quiet night: not before the night is read", w["SLEEP"], AutoNightWindow.wait(evening, null, true))
        assertEquals(w["SLEEP"], AutoNightWindow.wait(evening.withHour(15), "2026-12-06", true))
        assertEquals(w["AFTERNOON"], AutoNightWindow.wait(evening.withHour(10), "2026-12-06", true))
        assertEquals(w["WATCH"], AutoNightWindow.wait(evening, "2026-12-06", false))
        assertEquals("ran, without a plan", w["NIGHTS"], AutoNightWindow.wait(evening, "2026-12-07", true))
        assertEquals("and after midnight", w["NIGHTS"], AutoNightWindow.wait(evening.plusHours(3), "2026-12-07", false))
        assertEquals("turned on after midnight", w["AFTERNOON"], AutoNightWindow.wait(evening.plusHours(3), null, false))
    }

    @Test fun turnedOffWhileItRunsNothingIsWritten() = runBlocking {
        store.setOn("w", true)
        val offMeanwhile = object : AutoNightWindowRunner.Io by fake {
            override suspend fun read(): Map<String, Any?> { store.setOn("w", false); return onWatch }
        }
        assertTrue(AutoNightWindowRunner.run(store, "w", evening, offMeanwhile, null))
        assertEquals(emptyList<Pair<String, String>>(), written)
    }

    // A write the link let down does not count as today's run: tried again at the next check, 3 writes a day at most;
    // a refusal ends the day at once.
    @Test fun aFailureOnTheLinkIsTriedAgainUpToThreeTimesADay() = runBlocking {
        AutoNightWindowRunner.resetForTest()
        AutoNightWindowRunner.log = { lines += it }
        store.setOn("w", true)
        var writes = 0
        var outcome: WriteOutcome = WriteOutcome.Failed(io.github.excusemi.pulsesquared.watchvalues.SettingReasons.BUSY)
        val flaky = object : AutoNightWindowRunner.Io by fake {
            override suspend fun write(values: Map<String, String>): Map<String, WriteOutcome> { writes++; return values.mapValues { outcome } }
        }
        assertFalse(AutoNightWindowRunner.run(store, "w", afternoon, flaky, null))
        assertTrue(lines.last(), lines.last().endsWith("; tried again at the next check [w]"))
        assertFalse(AutoNightWindowRunner.run(store, "w", afternoon.plusMinutes(2), flaky, null))
        assertTrue("the third failure ends the day", AutoNightWindowRunner.run(store, "w", afternoon.plusMinutes(4), flaky, null))
        assertTrue(lines.last(), lines.last().endsWith("; 3 tries today, tried again tomorrow [w]"))
        assertFalse(AutoNightWindowRunner.run(store, "w", afternoon.plusMinutes(6), flaky, null))
        assertEquals(3, writes)
        // The next day: a refusal ends the day at once.
        outcome = WriteOutcome.Failed(io.github.excusemi.pulsesquared.watchvalues.SettingReasons.LIB_REFUSED)
        assertTrue(AutoNightWindowRunner.run(store, "w", afternoon.plusDays(1), flaky, null))
        assertFalse(AutoNightWindowRunner.run(store, "w", afternoon.plusDays(1).plusMinutes(2), flaky, null))
        assertEquals(4, writes)
        AutoNightWindowRunner.resetForTest()
    }
}
