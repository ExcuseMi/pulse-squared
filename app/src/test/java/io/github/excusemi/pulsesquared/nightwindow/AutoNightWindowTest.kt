package io.github.excusemi.pulsesquared.nightwindow

import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Night
import io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Source
import io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Kind
import io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Why
import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.utils.HhMm
import io.github.excusemi.pulsesquared.wakeup.OneOff
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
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

/** The automatic night window: tonight's kind, the plan from the nights of that kind, and when and what it writes. */
class AutoNightWindowTest {
    private fun night(day: Int, ah: Int, am: Int, uh: Int, um: Int): Night {
        val a = if (ah >= 12) LocalDateTime.of(2026, 12, day - 1, ah, am) else LocalDateTime.of(2026, 12, day, ah, am)
        return Night(a, LocalDateTime.of(2026, 12, day, uh, um))
    }

    @Test fun mediansRoundedAndPaddedAcrossMidnight() {
        val nights = listOf(night(2, 23, 10, 7, 5), night(3, 23, 40, 6, 50), night(4, 0, 20, 7, 20), night(5, 22, 55, 7, 0), night(6, 23, 20, 7, 40))
        val p = AutoNightWindow.plan(nights, Source.WATCH)!!
        // Medians 23:20 and 07:05, rounded to 23:15 and 07:00; sways 23 and 14 min, so the least margin, 1 h: 22:15 to 08:00.
        assertEquals("23:15 07:00 22:15 08:00", listOf(p.asleep, p.up, p.start, p.end).joinToString(" ") { io.github.excusemi.pulsesquared.utils.HhMm.of(it) })
        assertEquals(5, p.nights)
        assertEquals(mapOf("night_start" to "22:15", "night_end" to "08:00", "bedtime" to "22:15", "wake_time" to "08:00"), p.values)
        assertEquals(60, p.before)
        assertEquals(60, p.after)
    }

    @Test fun theMarginIsTwiceTheSwayWhenThatIsMoreThanAnHour() {
        // The owner's nights: usual bedtime 00:40 swaying 18 min, wake-up 07:59 swaying 36 min.
        val nights = listOf(night(2, 0, 40, 7, 59), night(3, 0, 13, 7, 5), night(4, 1, 7, 8, 53))
        val p = AutoNightWindow.plan(nights, Source.WATCH)!!
        // Margins 60 (2 x 18 is less) and 75 (2 x 36 = 72, up to the next 15); medians rounded to 00:45 and 08:00.
        assertEquals(60, p.before)
        assertEquals(75, p.after)
        assertEquals("00:45 08:00 23:45 09:15", listOf(p.asleep, p.up, p.start, p.end).joinToString(" ") { HhMm.of(it) })
        assertTrue(p.explain().endsWith("window 23:45 to 09:15, start 1 h before the usual bedtime, end 1 h 15 min after the usual wake-up"))
    }

    @Test fun keptToTheWatchsSixToTwelveHours() {
        // The end is kept (waking outside the window loses the night), the start moves.
        val short = AutoNightWindow.plan(List(3) { night(it + 1, 2, 0, 5, 0) }, Source.WATCH)!!
        assertEquals(0, short.start)
        assertEquals(6 * 60, short.end)
        assertEquals(AutoNightWindow.Limit.SHORT, short.limit)
        val long = AutoNightWindow.plan(List(3) { night(it + 2, 20, 0, 11, 0) }, Source.WATCH)!!
        assertEquals(0, long.start)
        assertEquals(12 * 60, long.end)
        assertEquals(AutoNightWindow.Limit.LONG, long.limit)
    }

    @Test fun onlyTheNewestSevenAndAtLeastThree() {
        assertNull(AutoNightWindow.plan(List(2) { night(it + 2, 23, 0, 7, 0) }, Source.WATCH))
        val old = List(5) { night(it + 2, 21, 0, 5, 0) }
        val new = List(7) { night(it + 10, 23, 0, 7, 0) }
        assertEquals(22 * 60, AutoNightWindow.plan(old + new, Source.WATCH)!!.start)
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
        val p = AutoNightWindow.Plan(23 * 60, 7 * 60, 22 * 60 + 30, 7 * 60 + 30, 7, Source.WATCH)
        val c = AutoNightWindow.changes(mapOf("night_start" to "22:20", "night_end" to "07:00", "bedtime" to "22:30", "wake_time" to null), p)
        assertEquals(mapOf("night_end" to "07:30", "wake_time" to "07:30"), c)
        // Across midnight: 23:50 to 00:05 is 15 minutes.
        assertTrue(AutoNightWindow.changes(mapOf("night_start" to "23:50"), p.copy(start = 5)).containsKey("night_start"))
    }

    @Test fun dueInTheAfternoonOnceADay() {
        assertFalse(AutoNightWindow.due(LocalDateTime.of(2026, 12, 4, 13, 59), null))
        assertTrue(AutoNightWindow.due(LocalDateTime.of(2026, 12, 4, 14, 0), "2026-12-03"))
        assertFalse(AutoNightWindow.due(LocalDateTime.of(2026, 12, 4, 18, 0), "2026-12-04"))
    }

    // ---- Workdays and free days: four realistic weeks ----

    /** Mornings Nov 17 to Dec 14: workdays asleep about 23:15, up about 07:00 (alarm 06:45); weekends asleep about 01:30, up about 10:30. */
    private val weeks: List<Night> = (0L until 28L).map { b ->
        val day = LocalDate.of(2026, 12, 14).minusDays(b)
        val jitter = listOf(-10, 0, 10, 5, -5)[(b % 5).toInt()].toLong()
        if (day.dayOfWeek.value >= 6) Night(day.atTime(1, 30).plusMinutes(jitter), day.atTime(10, 30).plusMinutes(jitter))
        else Night(day.minusDays(1).atTime(23, 15).plusMinutes(jitter), day.atTime(7, 0).plusMinutes(jitter / 2))
    }
    private val alarm = WakeAlarm("work", time = LocalTime.of(6, 45), days = WakeAlarm.WORK_DAYS)

    private fun days(today: LocalDate, alarms: List<WakeAlarm> = listOf(alarm), oneOffs: List<OneOff> = emptyList(), free: FreeDays = FreeDays()) =
        AutoNightWindow.Days(free, alarms, oneOffs, emptyList(), today, ZoneId.of("Europe/Amsterdam"))

    private fun planFor(today: LocalDate, d: AutoNightWindow.Days, nights: List<Night> = weeks) =
        AutoNightWindow.plan(nights.filter { !it.up.toLocalDate().isAfter(today) }, Source.WATCH, today, d.tonight(), d::kindOf)!!

    private fun AutoNightWindow.Plan.text() = listOf(asleep, up, start, end).joinToString(" ") { HhMm.of(it) }

    @Test fun aWorkdayNightGoesByTheLastFourWorkdayNights() {
        val today = LocalDate.of(2026, 12, 14) // Monday afternoon: Tuesday's alarm 06:45
        val d = days(today)
        assertEquals(AutoNightWindow.Tonight(Kind.WORK, Why.ALARM, 6 * 60 + 45), d.tonight())
        val p = planFor(today, d)
        assertEquals("23:15 07:00 22:15 08:00", p.text())
        assertEquals(4, p.nights)
        assertTrue(p.byKind)
        assertFalse(p.alarmEnd)
        assertEquals(AutoNightWindow.Limit.NONE, p.limit)
    }

    @Test fun aWeekendNightGoesByTheLastFourWeekendNights() {
        val today = LocalDate.of(2026, 12, 11) // Friday afternoon: Saturday is free, no alarm
        val d = days(today)
        assertEquals(AutoNightWindow.Tonight(Kind.FREE, Why.WEEKEND, null), d.tonight())
        val p = planFor(today, d)
        assertEquals("01:30 10:30 00:30 11:30", p.text())
        assertEquals(4, p.nights)
        assertTrue(p.byKind)
        // Sunday night is a workday night: Monday is not wholly in the weekend.
        assertEquals(Kind.WORK, d.kindOf(LocalDate.of(2026, 12, 7)))
        assertEquals(Kind.FREE, d.kindOf(LocalDate.of(2026, 12, 6)))
    }

    @Test fun aFreeWednesdayByAOneOffDayWithoutAlarmOrByTheHoliday() {
        val today = LocalDate.of(2026, 12, 8) // Tuesday afternoon
        val wed = LocalDate.of(2026, 12, 9)
        val noAlarm = days(today, oneOffs = listOf(OneOff(wed, null, null)))
        assertEquals(AutoNightWindow.Tonight(Kind.FREE, Why.NO_ALARM, null), noAlarm.tonight())
        assertEquals("01:30 10:30 00:30 11:30", planFor(today, noAlarm).text())
        val holiday = days(today, free = FreeDays(holiday = Holiday(wed, wed)))
        assertEquals(Kind.FREE, holiday.tonight().kind)
        assertEquals(Why.HOLIDAY, holiday.tonight().why)
        // Without wake-up alarms at all, a workday without one is still a workday.
        assertEquals(AutoNightWindow.Tonight(Kind.WORK, Why.WORKDAY, null), days(today, alarms = emptyList()).tonight())
    }

    @Test fun alarmsOnFourDaysMakeFridayFree() {
        val today = LocalDate.of(2026, 12, 10) // Thursday afternoon
        val d = days(today, alarms = listOf(alarm.copy(days = WakeAlarm.WORK_DAYS - java.time.DayOfWeek.FRIDAY)))
        assertEquals(AutoNightWindow.Tonight(Kind.FREE, Why.NO_ALARM, null), d.tonight())
        assertEquals(Kind.FREE, d.kindOf(LocalDate.of(2026, 12, 4)))
        assertEquals(Kind.WORK, d.kindOf(LocalDate.of(2026, 12, 3)))
    }

    @Test fun tooFewNightsOfTheKindGoesByAllTheLastSeven() {
        val today = LocalDate.of(2026, 12, 11) // Friday: tonight free, only Dec 5 and 6 of that kind known
        val d = days(today)
        val p = planFor(today, d, weeks.filter { it.up.toLocalDate() >= LocalDate.of(2026, 12, 5) })
        assertFalse(p.byKind)
        assertEquals(7, p.nights)
        // Two weekend nights among five workday nights: sways 42 and 62 min, margins 1 h 30 min and 2 h 15 min.
        assertEquals("23:15 07:00 21:45 09:15", p.text())
        assertEquals(90, p.before)
        assertEquals(135, p.after)
        assertTrue(p.explain().startsWith("tonight is before a free day (the weekend); too few free-day nights, from all the last 7 nights"))
    }

    @Test fun anAlarmLaterThanTheUsualWakeMovesTheEnd() {
        val today = LocalDate.of(2026, 12, 14)
        val d = days(today, oneOffs = listOf(OneOff(LocalDate.of(2026, 12, 15), null, LocalTime.of(8, 40))))
        assertEquals(8 * 60 + 40, d.tonight().alarm)
        val p = planFor(today, d)
        // 08:40 plus the end's margin (1 h), up to the next 15 min: 09:45.
        assertEquals("23:15 07:00 22:15 09:45", p.text())
        assertTrue(p.alarmEnd)
        assertTrue(p.explain().contains("alarm 08:40; window 22:15 to 09:45, start 1 h before the usual bedtime, end 1 h after the usual wake-up, the end moved to the alarm plus 1 h"))
    }

    @Test fun whenTheAlarmMakesItTooLongTheEndIsKept() {
        val nights = List(4) { night(it + 2, 20, 0, 7, 0) }
        val p = AutoNightWindow.plan(nights, Source.WATCH, LocalDate.of(2026, 12, 5),
            AutoNightWindow.Tonight(Kind.WORK, Why.ALARM, 8 * 60), { Kind.WORK })!!
        assertEquals("20:00 07:00 21:00 09:00", p.text())
        assertEquals(AutoNightWindow.Limit.LONG, p.limit)
        assertTrue(p.explain().endsWith("the end kept and the start moved later to stay within 12 h"))
    }

    @Test fun thePlanIsKeptAndAnOlderPlanStillReads() {
        val p = AutoNightWindow.Plan(60, 630, 30, 660, 4, Source.PHONE, Kind.FREE, Why.NO_ALARM, true, 405, true, AutoNightWindow.Limit.SHORT, 90, 75)
        assertEquals(p, AutoNightWindow.Plan.decode(p.encode()))
        assertEquals(p.copy(before = 60, after = 60), AutoNightWindow.Plan.decode(p.encode().substringBeforeLast('|').substringBeforeLast('|')))
        assertEquals(AutoNightWindow.Plan(1395, 420, 1365, 450, 7, Source.WATCH), AutoNightWindow.Plan.decode("1395|420|1365|450|7|WATCH"))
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
    private var onWatch: Map<String, Any?> = mapOf("night_start" to "21:00", "night_end" to "09:30", "bedtime" to "23:00", "wake_time" to "07:00")
    private val rows = (1..7).map { d ->
        val day = LocalDate.of(2026, 12, d)
        NightRow(day.toString(), fellAsleep = "${day.minusDays(1)}T23:00:00", wokeUp = "${day}T07:00:00", totalMin = 470)
    }
    private val fake = object : AutoNightWindowRunner.Io {
        override fun watchNights() = rows
        override fun phoneChanges() = emptyList<Pair<Long, Boolean>>()
        override fun wake() = WakeUpRuntime.Inputs(emptyList(), emptyList(), FreeDays(), emptyList())
        override suspend fun read() = onWatch
        override suspend fun write(values: Map<String, String>): Map<String, WriteOutcome> { written += values.toList(); return values.mapValues { WriteOutcome.Done } }
    }

    @After fun tearDown() { AutoNightWindowRunner.log = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) } }

    @Test fun offByDefaultThenSetInTheAfternoonOnceNeverInTheQuietNight() = runBlocking {
        AutoNightWindowRunner.log = { lines += it }
        val afternoon = LocalDateTime.of(2026, 12, 7, 15, 0)
        assertFalse("off by default", AutoNightWindowRunner.run(store, "w", afternoon, fake, null))
        store.setOn("w", true)
        assertFalse("not in the morning", AutoNightWindowRunner.run(store, "w", afternoon.withHour(10), fake, null))
        assertFalse("never in the quiet night", AutoNightWindowRunner.run(store, "w", afternoon, fake, "the night window"))
        assertTrue(lines.single().startsWith("Automatic night window: not checked now, the quiet night holds"))
        assertTrue(AutoNightWindowRunner.run(store, "w", afternoon, fake, null))
        // 22:00 to 08:00: the night window's both ends and the bedtime moved; the wake-up too.
        assertEquals(listOf("night_start" to "22:00", "night_end" to "08:00", "bedtime" to "22:00", "wake_time" to "08:00"), written)
        // Monday: tomorrow is a workday; no alarms, so only the weekend and the holiday make a free day.
        assertEquals("Automatic night window: set night_start 22:00, night_end 08:00, bedtime 22:00, wake_time 08:00; tonight is before a workday " +
            "(not in the weekend or the holiday); from the last 4 workday nights (the watch's recorded nights): asleep about 23:00, up about 07:00, " +
            "alarm none; window 22:00 to 08:00, start 1 h before the usual bedtime, end 1 h after the usual wake-up [w]", lines.last())
        assertEquals(22 * 60, store.plan("w")!!.start)
        assertFalse("once a day", AutoNightWindowRunner.run(store, "w", afternoon.withHour(18), fake, null))
        // The next day nothing moved: kept, said.
        onWatch = mapOf("night_start" to "22:00", "night_end" to "08:00", "bedtime" to "22:00", "wake_time" to "08:00")
        assertTrue(AutoNightWindowRunner.run(store, "w", afternoon.plusDays(1), fake, null))
        assertEquals(4, written.size)
        assertTrue(lines.last().startsWith("Automatic night window: kept, the watch is within 15 min; tonight is before a workday"))
    }

    // A write the link let down does not count as today's run: tried again at the next check, 3 writes a day at most;
    // a refusal ends the day at once.
    @Test fun aFailureOnTheLinkIsTriedAgainUpToThreeTimesADay() = runBlocking {
        AutoNightWindowRunner.resetForTest()
        AutoNightWindowRunner.log = { lines += it }
        val afternoon = LocalDateTime.of(2026, 12, 7, 15, 0)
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
