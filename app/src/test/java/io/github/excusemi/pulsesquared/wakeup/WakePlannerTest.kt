package io.github.excusemi.pulsesquared.wakeup

import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.notifications.WeekendWindow
import io.github.excusemi.pulsesquared.smartalarm.DayKind
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WakePlannerTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(s: String) = ZonedDateTime.of(java.time.LocalDateTime.parse(s), zone)
    private fun t(h: Int, m: Int = 0) = LocalTime.of(h, m)
    private val free = FreeDays(WeekendWindow())
    /** Mon to Fri 06:45, off on free days. */
    private val work = WakeAlarm("w", time = t(6, 45), days = WakeAlarm.WORK_DAYS, free = FreeRule(Mode.OFF))

    private fun nexts(now: String, vararg a: WakeAlarm, oneOffs: List<OneOff> = emptyList(), f: FreeDays = free, appts: List<Appointment> = emptyList(), n: Int = 4) =
        WakePlanner.occurrences(at(now), a.toList(), oneOffs, f, appts).take(n).map { it.at.toLocalDateTime().toString() }

    @Test fun daysAndFreeDays() {
        // Friday evening: Monday is next; the weekend is off.
        assertEquals(listOf("2026-11-30T06:45", "2026-12-01T06:45"), nexts("2026-11-27T20:00", work, n = 2))
        // Free days at another time ring on every free day, whatever the weekdays.
        val other = work.copy(free = FreeRule(Mode.OTHER, 9 * 60))
        assertEquals(listOf("2026-11-28T09:00", "2026-11-29T09:00", "2026-11-30T06:45"), nexts("2026-11-27T20:00", other, n = 3))
        // "Same": the weekdays hold, so a Mon-to-Fri alarm still does not ring on Saturday, an every-day one does.
        assertEquals("2026-11-28T06:45", nexts("2026-11-27T20:00", work.copy(days = WakeAlarm.EVERY_DAY, free = FreeRule(Mode.SAME)), n = 1).single())
    }

    @Test fun aHolidayIsAFreeDayAndMayHaveItsOwnRule() {
        val f = FreeDays(WeekendWindow(), Holiday(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2)))
        assertEquals(listOf("2026-11-30T06:45", "2026-12-03T06:45"), nexts("2026-11-29T20:00", work, f = f, n = 2))
        val own = work.copy(holiday = FreeRule(Mode.OTHER, 8 * 60))
        assertEquals(listOf("2026-11-30T06:45", "2026-12-01T08:00", "2026-12-02T08:00"), nexts("2026-11-29T20:00", own, f = f, n = 3))
        val occ = WakePlanner.occurrences(at("2026-11-30T12:00"), listOf(own), emptyList(), f).first()
        assertEquals(DayKind.HOLIDAY, occ.kind)
        assertEquals(WakeWhy.FREE_DAY, occ.why)
    }

    @Test fun oneOffDaysWinForTheirAlarmOrAll() {
        val b = WakeAlarm("b", time = t(7, 30), days = WakeAlarm.EVERY_DAY)
        val once = listOf(
            OneOff(LocalDate.of(2026, 11, 30), "w", t(5, 30)),
            OneOff(LocalDate.of(2026, 12, 1), null, null),
            // A one-off rings also on a day the alarm never rings.
            OneOff(LocalDate.of(2026, 11, 28), "w", t(10, 0)),
        )
        assertEquals(listOf("2026-11-28T07:30", "2026-11-28T10:00", "2026-11-29T07:30", "2026-11-30T05:30", "2026-11-30T07:30", "2026-12-02T06:45"),
            nexts("2026-11-27T20:00", work, b, oneOffs = once, n = 6))
        assertEquals(WakeWhy.ONE_OFF, WakePlanner.forDay(LocalDate.of(2026, 11, 30), work, once, free, emptyList(), zone)!!.why)
        assertEquals(listOf(OneOff(LocalDate.of(2026, 12, 1), null, null)), WakePlanner.withoutPast(once, LocalDate.of(2026, 12, 1)))
    }

    @Test fun aOneOffIsShownUntilItsTimeHasPassed() {
        val d = LocalDate.of(2026, 11, 28)
        val once = listOf(OneOff(d.minusDays(1), "w", t(8, 0)), OneOff(d, "w", t(8, 0)), OneOff(d, "b", null), OneOff(d.plusDays(1), "w", t(6, 0)))
        assertEquals(once.drop(1), WakePlanner.shown(once, d.atTime(7, 59)))
        assertEquals(once.drop(2), WakePlanner.shown(once, d.atTime(20, 0)))
        // The planner keeps today's all day, so the alarm's own later time does not ring after all.
        assertEquals(once.drop(1), WakePlanner.withoutPast(once, d))
    }

    @Test fun beforeTheFirstAppointment() {
        val a = work.copy(appointment = FirstAppointment(before = 60, calendars = setOf("phone:1"), earliest = t(6, 0), fallback = true), time = t(7, 0))
        fun appt(s: String, cal: String = "phone:1") = Appointment(cal, at(s).toInstant())
        val appts = listOf(
            appt("2026-11-30T09:15"), appt("2026-11-30T08:30"),
            // Another calendar and the day before do not count.
            appt("2026-12-01T07:00", "phone:2"), appt("2026-11-30T23:30"),
            // Too early: never before 06:00.
            appt("2026-12-02T06:30"),
        )
        val occ = WakePlanner.occurrences(at("2026-11-29T20:00"), listOf(a), emptyList(), free, appts).take(3)
        assertEquals(listOf("2026-11-30T07:30", "2026-12-01T07:00", "2026-12-02T06:00"), occ.map { it.at.toLocalDateTime().toString() })
        assertEquals(listOf(WakeWhy.APPOINTMENT, WakeWhy.NO_APPOINTMENT, WakeWhy.APPOINTMENT), occ.map { it.why })
        // No fallback: a day without an appointment has no alarm. Empty calendars: all of them.
        val strict = a.copy(appointment = a.appointment!!.copy(fallback = false, calendars = emptySet()))
        assertEquals(listOf("2026-11-30T07:30", "2026-12-01T06:00", "2026-12-02T06:00"), nexts("2026-11-29T20:00", strict, appts = appts, n = 3))
        // No earliest: never before the day's midnight.
        val early = strict.copy(appointment = strict.appointment!!.copy(earliest = null))
        assertEquals("2026-12-02T00:00", WakePlanner.forDay(LocalDate.of(2026, 12, 2), early, emptyList(), free,
            listOf(appt("2026-12-02T00:30")), zone)!!.at.toLocalDateTime().toString())
    }

    @Test fun daylightSavingAndMidnight() {
        // Spring: 02:30 does not exist on 29 March, java.time moves it to 03:30.
        val night = WakeAlarm("n", time = t(2, 30), days = WakeAlarm.EVERY_DAY)
        assertEquals(Instant.parse("2026-03-29T01:30:00Z"), WakePlanner.next(at("2026-03-28T12:00"), listOf(night), emptyList(), free)!!.instant)
        // Autumn: 02:30 comes twice on 25 October; the first one rings.
        assertEquals(Instant.parse("2026-10-25T00:30:00Z"), WakePlanner.next(at("2026-10-24T12:00"), listOf(night), emptyList(), free)!!.instant)
        // Just after midnight it is that day's alarm; one that rang already is not planned again.
        val mid = WakeAlarm("m", time = t(0, 15), days = WakeAlarm.EVERY_DAY)
        val n = WakePlanner.next(at("2026-11-27T00:10"), listOf(mid), emptyList(), free)!!
        assertEquals(at("2026-11-27T00:15").toInstant(), n.instant)
        assertEquals(at("2026-11-28T00:15").toInstant(), WakePlanner.next(at("2026-11-27T00:10"), listOf(mid), emptyList(), free, after = n.instant)!!.instant)
    }

    @Test fun offAlarmsAndNoDaysNeverRing() {
        assertNull(WakePlanner.next(at("2026-11-27T20:00"), listOf(work.copy(on = false)), emptyList(), free))
        assertNull(WakePlanner.next(at("2026-11-27T20:00"), listOf(work.copy(days = emptySet())), emptyList(), free))
        val chosen = work.copy(days = setOf(DayOfWeek.WEDNESDAY))
        assertEquals("2026-12-02T06:45", nexts("2026-11-27T20:00", chosen, n = 1).single())
        // Two alarms at once: "Watch, then phone" first, so the phone part is planned.
        val phone = work.copy(id = "p", level = WakeLevel.WATCH_THEN_PHONE)
        assertEquals("p", WakePlanner.next(at("2026-11-27T20:00"), listOf(work, phone), emptyList(), free)!!.alarmId)
        assertEquals(setOf("w", "p"), WakePlanner.nextOf(at("2026-11-27T20:00"), listOf(work, phone), emptyList(), free).keys)
    }

    @Test fun keptTextReadsBack() {
        val list = listOf(
            work, WakeAlarm("x", "Gym | early", false, t(5, 0), setOf(DayOfWeek.TUESDAY), FirstAppointment(45, setOf("phone:1", "link:a b"), null, false),
                FreeRule(Mode.OTHER, 600), FreeRule(Mode.SAME, 400), WakeLevel.WATCH_THEN_PHONE, 45, heavy = true),
            WakeAlarm("y", days = emptySet()),
        )
        assertEquals(list, WakeAlarmCodec.decode(WakeAlarmCodec.encode(list)))
        assertEquals(emptyList<WakeAlarm>(), WakeAlarmCodec.decode("garbage"))
        assertEquals(emptyList<WakeAlarm>(), WakeAlarmCodec.decode(null))
        val once = listOf(OneOff(LocalDate.of(2026, 11, 28), "w", t(7, 0)), OneOff(LocalDate.of(2026, 11, 29), null, null))
        assertEquals(once, WakeAlarmCodec.decodeOneOffs(WakeAlarmCodec.encodeOneOffs(once)))
        assertEquals(emptyList<OneOff>(), WakeAlarmCodec.decodeOneOffs("x;2026-13-01=w=07:00"))
    }

    private val sat = LocalDate.of(2026, 11, 28)
    private val mon = LocalDate.of(2026, 11, 30)
    private val holiday = FreeDays(WeekendWindow(), Holiday(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2)))

    private fun day(d: LocalDate, a: WakeAlarm, oneOffs: List<OneOff> = emptyList(), f: FreeDays = free, appts: List<Appointment> = emptyList()) =
        WakePlanner.forDay(d, a, oneOffs, f, appts, zone)?.at?.toLocalTime()

    @Test fun aOneOffDayOfAnAlarmThatIsOffDoesNotRing() {
        val off = work.copy(on = false)
        listOf("w", null).forEach { id -> assertNull(day(mon, off, listOf(OneOff(mon, id, t(5, 30))))) }
        assertEquals(t(5, 30), day(mon, work, listOf(OneOff(mon, "w", t(5, 30)))))
    }

    @Test fun aNoAlarmDayIsThatDayOnlyAndThatAlarmOnly() {
        val b = work.copy(id = "b")
        val none = listOf(OneOff(mon, "w", null))
        assertNull(day(mon, work, none))
        assertEquals(t(6, 45), day(mon.plusDays(1), work, none))
        assertEquals(t(6, 45), day(mon, b, none))
        // Also with an appointment and on a day off with its own time.
        val appt = work.copy(appointment = FirstAppointment())
        assertNull(day(mon, appt, none, appts = listOf(Appointment("phone:1", at("2026-11-30T09:00").toInstant()))))
        assertNull(day(sat, work.copy(free = FreeRule(Mode.OTHER, 540)), listOf(OneOff(sat, "w", null))))
    }

    @Test fun thePresetEveryDayRingsOnDaysOffToo() {
        val every = work.withPreset(WakeAlarm.EVERY_DAY)
        assertEquals(Mode.SAME, every.free.mode)
        assertEquals(t(6, 45), day(sat, every))
        // A holiday follows the days off, unless it has a rule of its own.
        assertEquals(t(6, 45), day(LocalDate.of(2026, 12, 1), every, f = holiday))
        val own = work.copy(holiday = FreeRule(Mode.OFF)).withPreset(WakeAlarm.EVERY_DAY)
        assertEquals(FreeRule(Mode.OFF), own.holiday)
        assertNull(day(LocalDate.of(2026, 12, 1), own, f = holiday))
        assertEquals(t(6, 45), day(sat, own))
        // Another time stays, and so do days off with any other preset.
        val other = FreeRule(Mode.OTHER, 540)
        assertEquals(other, work.copy(free = other).withPreset(WakeAlarm.EVERY_DAY).free)
        listOf(WakeAlarm.WORK_DAYS, WakeAlarm.WEEKEND).forEach { assertEquals(work.copy(days = it), work.withPreset(it)) }
        // Off stays off, and an alarm read back from the store is as it was kept.
        assertNull(day(sat, work.copy(on = false).withPreset(WakeAlarm.EVERY_DAY)))
        val kept = work.copy(days = WakeAlarm.EVERY_DAY)
        assertEquals(kept, WakeAlarmCodec.decode(WakeAlarmCodec.encode(listOf(kept))).single())
        assertNull(day(sat, kept))
    }

    /** Whatever the alarm, the preset takes no morning away: each day that rang rings at the same time. */
    @Test fun thePresetTakesNoMorningAway() {
        val rules = listOf(FreeRule(Mode.SAME), FreeRule(Mode.OFF), FreeRule(Mode.OTHER, 540))
        for (days in listOf(WakeAlarm.EVERY_DAY, WakeAlarm.WORK_DAYS, WakeAlarm.WEEKEND, emptySet())) for (r in rules) for (h in rules + null) for (on in listOf(true, false)) {
            val a = work.copy(on = on, days = days, free = r, holiday = h)
            (0L..14L).map { sat.plusDays(it) }.forEach { d ->
                day(d, a, f = holiday)?.let { assertEquals("$a on $d", it, day(d, a.withPreset(WakeAlarm.EVERY_DAY), f = holiday)) }
            }
        }
    }

    private fun event(start: String, allDay: Boolean = false, todo: Boolean = false, declined: Boolean = false) = at(start).toInstant().toEpochMilli().let {
        io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent("e$start", "phone:1", "Made up", "Made up", it, it + 1_800_000, allDay, "", emptyList(), todo = todo, declined = declined)
    }

    @Test fun declinedEventsAndToDosAreNoFirstAppointment() {
        val a = work.copy(appointment = FirstAppointment(before = 60), time = t(7, 30))
        fun wake(alarm: WakeAlarm, vararg e: io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent) =
            day(mon, alarm, appts = WakeUpRuntime.appointmentsOf(e.toList()))
        val nine = event("2026-11-30T09:00")
        assertEquals(t(8), wake(a, event("2026-11-30T07:30", declined = true), event("2026-11-30T08:00", todo = true), event("2026-11-30T00:00", allDay = true), nine))
        assertEquals("nothing else counts less", t(8), wake(a, nine, event("2026-11-30T11:00")))
        // Only declined ones and to-dos: a day without an appointment, with its own time or none.
        val only = arrayOf(event("2026-11-30T09:00", declined = true), event("2026-11-30T10:00", todo = true))
        assertEquals(t(7, 30), wake(a, *only))
        assertNull(wake(a.copy(appointment = a.appointment!!.copy(fallback = false)), *only))
    }
}
