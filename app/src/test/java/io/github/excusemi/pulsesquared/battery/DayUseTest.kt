package io.github.excusemi.pulsesquared.battery

import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What each day asked of a watch: the heart rate sensor's day, recorded or worked out, the counts, and the averages. */
class DayUseTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        var puts = 0
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value; puts++ }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val mem = Mem()
    private val zone: ZoneId = ZoneOffset.UTC
    private val hour = 3_600_000L
    private val start = LocalDate.of(2026, 11, 1)
    private fun at(d: Int, h: Int, min: Int = 0, z: ZoneId = zone) = start.plusDays(d.toLong()).atTime(h, min).atZone(z).toInstant().toEpochMilli()
    private fun date(d: Int) = start.plusDays(d.toLong())
    private fun recorder(z: ZoneId = zone) = DayUseRecorder(DayUseStore(WatchStore(mem))) { z }
    private val always = UseSettings(hrAlways = true, autoLight = true, longLight = false)
    private val night = always.copy(hrAlways = false)

    /** The settings seen every hour of the days [days]. */
    private fun DayUseRecorder.seen(watch: String, days: IntRange, s: UseSettings, z: ZoneId = zone) =
        days.forEach { d -> (0..23).forEach { h -> settings(watch, s, at(d, h, z = z)); save(watch, at(d, h, z = z)) } }

    // The recorded setting.

    @Test fun aDayIsAlwaysOnOrNotByWhatWasRecorded() {
        val r = recorder()
        r.seen("w", 0..1, always); r.seen("w", 2..4, night)
        val u = r.days("w", at(5, 0))
        assertEquals(HrDay.ALWAYS, u.recordedHr(date(0), at(5, 0), zone))
        assertEquals(HrDay.NOT, u.recordedHr(date(3), at(5, 0), zone))
        assertNull("before the recording", u.recordedHr(date(-1), at(5, 0), zone))
    }

    @Test fun aDayWithAChangeGoesByItsShare() {
        val r = recorder()
        r.settings("w", always, at(0, 0))
        r.settings("w", always, at(1, 0))
        // Changed by the app at noon: half and half. The next day at 1:00: 23 of 24 hours.
        r.settings("w", night, at(1, 12), wrote = true)
        r.settings("w", always, at(2, 1), wrote = true)
        r.settings("w", always, at(3, 0))
        val u = r.days("w", at(3, 0))
        assertEquals(HrDay.MIXED, u.recordedHr(date(1), at(3, 0), zone))
        assertEquals(HrDay.ALWAYS, u.recordedHr(date(2), at(3, 0), zone))
    }

    @Test fun aChangeOnTheWatchAtAnUnknownMomentCountsForNeither() {
        val r = recorder()
        r.settings("w", always, at(0, 0)); r.settings("w", night, at(0, 20)); r.settings("w", night, at(1, 0))
        val u = r.days("w", at(1, 0))
        assertEquals(4 * 60, u.days.single().hrKnown)
        assertNull("4 of 24 hours known", u.recordedHr(date(0), at(1, 0), zone))
    }

    @Test fun daysWithoutTheWatchAreNotKnown() {
        val r = recorder()
        r.settings("w", always, at(0, 0)); r.settings("w", always, at(6, 0))
        assertNull(r.days("w", at(7, 0)).recordedHr(date(3), at(7, 0), zone))
    }

    @Test fun aSettingNeverReadIsNotKnown() {
        val r = recorder()
        r.seen("w", 0..0, UseSettings())
        assertNull(r.days("w", at(1, 0)).recordedHr(date(0), at(1, 0), zone))
    }

    @Test fun aDayOf25HoursAndOneOf23AddUp() {
        val z = ZoneId.of("Europe/Brussels")
        // 25 October 2026 has 25 hours, 28 March 2027 has 23.
        for ((day, hours) in listOf(LocalDate.of(2026, 10, 25) to 25, LocalDate.of(2027, 3, 28) to 23)) {
            val from = day.atStartOfDay(z).toInstant().toEpochMilli()
            val to = day.plusDays(1).atStartOfDay(z).toInstant().toEpochMilli()
            val parts = DayUse.split(from - hour, to + hour, z) { d, m -> UseDay(d, connected = m) }
            assertEquals(listOf(60, hours * 60, 60), parts.map { it.connected })
        }
    }

    // The days before the recording.

    private val full = (0..23).associateWith { 29 }
    private val walked = (0..23).associateWith { 300 }

    @Test fun readingsAllDayAreAlwaysOn() = assertEquals(true, HrDayEstimate.of(full, walked, emptySet()))
    @Test fun stepsWithoutReadingsAreNotAlwaysOn() = assertEquals(false, HrDayEstimate.of((0..7).associateWith { 29 }, walked, emptySet()))
    @Test fun aWatchNotWornSaysNothing() = assertNull(HrDayEstimate.of(emptyMap(), emptyMap(), emptySet()))
    @Test fun fewReadingsSayNothing() = assertNull(HrDayEstimate.of((11..15).associateWith { 29 }, emptyMap(), emptySet()))
    @Test fun aChangeHalfWaySaysNothing() = assertNull(HrDayEstimate.of((0..14).associateWith { 29 }, walked, emptySet()))

    @Test fun workoutsInTheDaytimeAreNotAlwaysOn() {
        // Activity & night time with workouts from 12 to 15: their readings do not count, the hours around them do.
        val busy = BusySpan(LocalDateTime.of(2026, 11, 1, 12, 10), LocalDateTime.of(2026, 11, 1, 15, 0)).hoursOn(start)
        assertEquals(setOf(12, 13, 14), busy)
        assertEquals(false, HrDayEstimate.of((12..14).associateWith { 30 }, walked, busy))
        // Workouts nearly all day: nothing left to tell by.
        assertNull(HrDayEstimate.of(full, walked, (11..19).toSet()))
    }

    @Test fun recordedBeatsTheEstimateAndAMixedDayStaysMixed() {
        val r = recorder()
        r.seen("w", 0..0, night)
        r.settings("w", night, at(1, 0)); r.settings("w", always, at(1, 12), wrote = true); r.settings("w", always, at(2, 0))
        r.save("w", at(2, 0))
        DayUseStore(WatchStore(mem)).let { s -> s.save("w", s.load("w").copy(estimates = mapOf(date(-1), date(0), date(1)).mapKeys { it.key.toString() })) }
        val u = DayUseStore(WatchStore(mem)).load("w")
        assertEquals(listOf(HrDay.ALWAYS, HrDay.NOT, HrDay.MIXED), listOf(-1, 0, 1).map { u.hr(date(it), at(2, 0), zone) })
        assertEquals(listOf(true, false, false), listOf(-1, 0, 1).map { u.estimated(date(it), at(2, 0), zone) })
    }
    private fun mapOf(vararg d: LocalDate) = d.associateWith { true }

    @Test fun olderDaysAreWorkedOutOnceADayAndKept() {
        val asked = mutableListOf<List<LocalDate>>()
        val r = recorder()
        val all = (0..9).map(::date)
        fun run(now: Long) = r.estimate("w", all, now) { l -> asked += l; l.filter { it <= date(4) }.associateWith { true } }
        assertTrue(run(at(8, 9)))
        assertFalse("not again the same day", run(at(8, 20)))
        assertTrue(run(at(9, 9)))
        // Today never; the next day only the last days that said nothing.
        assertEquals(listOf((0..7).map(::date), listOf(5, 6, 7, 8).map(::date)), asked)
        assertEquals(true, DayUseStore(WatchStore(mem)).load("w").estimates[date(3).toString()])
    }

    // The counts.

    @Test fun buzzesAndTheConnectionAreCountedFromTheFirstWholeDay() {
        val r = recorder()
        r.buzz("w", at(0, 15)); r.link("w", true, at(0, 15))
        repeat(3) { r.buzz("w", at(1, 9 + it)) }
        r.link("w", false, at(1, 10)); r.link("w", true, at(1, 22)); r.link("w", true, at(1, 23)); r.link("w", false, at(2, 1))
        r.save("w", at(2, 1))
        val u = DayUseStore(WatchStore(mem)).load("w")
        assertNull("the first day began before the count", u.counted(date(0), zone))
        assertEquals(3 to 12 * 60, u.counted(date(1), zone)!!.let { it.buzzes to it.connected })
    }

    /** The watch's data was deleted: paired again before the app restarts, it starts from nothing. */
    @Test fun aForgottenWatchLeavesNothingInMemory() {
        val r = recorder()
        r.link("w", true, at(0, 8)); r.settings("w", always, at(0, 9)); r.save("w", at(0, 9))
        r.buzz("w", at(0, 10)); r.buzz("other", at(0, 10))
        DayUseStore(WatchStore(mem)).let { mem.delete("${DayUseStore.KEY}@w") }
        r.forget("w")
        assertFalse(r.save("w", at(0, 11)))
        assertEquals(DayUse(), r.days("w", at(0, 11)))
        r.settings("w", night, at(1, 9)); r.save("w", at(1, 9))
        assertEquals(DayUse(sinceMs = at(1, 9), lastMs = at(1, 9), settings = night), DayUseStore(WatchStore(mem)).load("w"))
        assertEquals("another watch keeps its own", 1, r.days("other", at(1, 9)).days.sumOf { it.buzzes })
    }

    /** Restored on another phone: the day of the backup, those until the watch is there again, and that day are not known. */
    @Test fun daysNotRecordedAfterARestoreCountForNothing() {
        val old = recorder()
        for (d in 0..4) for (h in 0..23) { old.buzz("w", at(d, h)); old.settings("w", always, at(d, h)); old.save("w", at(d, h)) }
        old.buzz("w", at(5, 1)); old.settings("w", always, at(5, 2)); old.save("w", at(5, 2))
        // The backup is taken in on day 7, the watch paired on day 9 at noon; days 10 to 12 are whole.
        val moved = DayUseStore.restored(mem.m.toMap(), at(7, 15))
        assertEquals(setOf("${DayUseStore.KEY}@w"), moved.keys)
        mem.m.putAll(moved)
        val new = recorder()
        for (d in 9..13) for (h in 0..23) if (d > 9 || h >= 12) { new.buzz("w", at(d, h)); new.settings("w", always, at(d, h)); new.save("w", at(d, h)) }
        val u = new.days("w", at(13, 23))
        assertEquals(listOf(1, 2, 3, 4, 10, 11, 12, 13), (0..13).filter { u.counted(date(it), zone) != null })
        assertEquals(24.0, BatterySummary.of(emptyList(), u, emptyMap(), 30, at(13, 23), zone).buzzes!!, 0.0)
        assertEquals("nothing to change", emptyMap<String, String>(), DayUseStore.restored(mapOf("battery_days@w" to "{}"), at(7, 0)))
    }

    @Test fun fewWritesAndLittleLost() {
        val r = recorder()
        r.save("w", at(0, 0)); mem.puts = 0
        // A battery reading every ten minutes for a day, with a buzz each time.
        (1..143).forEach { i -> val t = at(0, 0) + i * 600_000L; r.buzz("w", t); r.settings("w", always, t); r.save("w", t) }
        assertTrue("writes: ${mem.puts}", mem.puts <= 9)
        // The app is killed: what is stored is at most three hours behind.
        val kept = DayUseStore(WatchStore(mem)).load("w").days.sumOf { it.buzzes }
        assertTrue("kept $kept of 143", kept >= 143 - 18)
        assertEquals(143, r.days("w", at(0, 23, 50)).days.sumOf { it.buzzes })
    }

    @Test fun eachWatchHasItsOwnDays() {
        val r = recorder()
        r.seen("a", 0..1, always); r.seen("b", 0..1, night); r.buzz("a", at(1, 12))
        assertEquals(HrDay.ALWAYS, r.days("a", at(2, 0)).hr(date(1), at(2, 0), zone))
        assertEquals(HrDay.NOT, r.days("b", at(2, 0)).hr(date(1), at(2, 0), zone))
        assertEquals(0, r.days("b", at(2, 0)).counted(date(1), zone)!!.buzzes)
    }

    /** Nothing but dates, times and numbers is stored (and so backed up): no name, text, app or number of a notification. */
    @Test fun onlyCountsAreStored() {
        val fields = setOf("date", "connected", "buzzes", "hrKnown", "hrAlways", "lightKnown", "lightOn", "longKnown", "longOn")
        assertEquals(fields, UseDay::class.java.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }.map { it.name }.toSet())
        assertTrue(UseDay::class.java.declaredFields.filter { it.type == String::class.java }.all { it.name == "date" })
        val r = recorder()
        r.seen("w", 0..1, always); r.buzz("w", at(1, 23)); r.link("w", true, at(1, 22)); r.save("w", at(2, 0))
        val stored = DayUseStore(WatchStore(mem)).let { com.google.gson.Gson().toJson(it.load("w")) }
        val words = Regex("[A-Za-z]+").findAll(stored).map { it.value }.toSet()
        assertEquals(emptySet<String>(), words - fields - setOf("days", "sinceMs", "lastMs", "settings", "autoLight", "longLight", "estimates", "estimatedTo", "gaps", "true", "false"))
        // The counters take a watch and a time only.
        assertEquals(listOf("String", "long"), DayUseRecorder::class.java.declaredMethods.single { it.name == "buzz" }.parameterTypes.map { it.simpleName })
    }

    // The averages.

    private fun day(d: Int, points: Double, from: Int = d, to: Int = d) = BatteryDay(date(d).toString(), 80, 70, 70, 80, 2, false, points, 24 * hour,
        from.takeIf { it != d || to != d }?.let { date(it).toString() }, to.takeIf { it != d || from != d }?.let { date(it).toString() })
    private fun use(always: IntRange, not: IntRange) = DayUse(estimates = (always.associate { date(it).toString() to true }) + not.associate { date(it).toString() to false })

    @Test fun withAndWithoutNeedEnoughDaysOfBoth() {
        val now = at(20, 0)
        val ten = (0..9).map { day(it, 12.0) } + (10..19).map { day(it, 6.0) }
        BatterySummary.of(ten, use(0..9, 10..19), emptyMap(), 30, now, zone).let {
            assertEquals(12.0, it.withHr!!, 0.01); assertEquals(6.0, it.withoutHr!!, 0.01)
            assertEquals(10 to 20, it.hrAlways to it.hrKnown)
        }
        // Four days of one kind: neither is shown.
        BatterySummary.of(ten, use(0..3, 10..19), emptyMap(), 30, now, zone).let { assertNull(it.withHr); assertNull(it.withoutHr); assertEquals(9.0, it.perDay!!, 0.01) }
    }

    @Test fun aDropOverBothKindsIsLeftOut() {
        val hr = { d: LocalDate -> if (d < date(5)) HrDay.ALWAYS else HrDay.NOT }
        assertTrue(BatterySummary.clean(day(3, 5.0, 2, 4), HrDay.ALWAYS, hr))
        assertFalse(BatterySummary.clean(day(3, 5.0, 3, 6), HrDay.ALWAYS, hr))
        // No days known of the drop: not beside a day of the other kind.
        assertTrue(BatterySummary.clean(day(3, 5.0), HrDay.ALWAYS, hr))
        assertFalse(BatterySummary.clean(day(4, 5.0), HrDay.ALWAYS, hr))
        assertFalse(BatterySummary.clean(day(5, 5.0), HrDay.ALWAYS, hr))
    }

    @Test fun aDropRemembersItsDays() {
        val days = BatteryRollup.build(listOf(BatteryReading(at(0, 12), 90), BatteryReading(at(2, 12), 70), BatteryReading(at(2, 18), 53)), zone).days
        assertEquals(listOf(date(0), date(0), date(0)).map { it.toString() }, days.map { it.from })
        assertEquals(List(3) { date(2).toString() }, days.map { it.to })
        BatteryRollup.build(listOf(BatteryReading(at(0, 6), 90), BatteryReading(at(0, 12), 70)), zone).days.single().let { assertNull(it.from); assertNull(it.to) }
    }

    @Test fun theAverageIsWeighedByTheTimeMeasured() {
        // A whole day of 6 points, and 12 hours of 9: 15 points in 36 hours; with a third day to reach the minimum.
        val s = BatterySummary.of(listOf(day(0, 6.0), day(1, 9.0).copy(drainMs = 12 * hour), day(2, 6.0), day(3, 6.0)), DayUse(), emptyMap(), 7, at(4, 0), zone)
        assertEquals(27.0 / 3.5, s.perDay!!, 0.01)
        assertEquals(84 to 4, s.measuredHours to s.measuredDays)
    }

    @Test fun nothingKnownHasNoLineAndNeverAZero() {
        val s = BatterySummary.of(emptyList(), DayUse(), emptyMap(), 30, at(20, 0), zone)
        assertTrue(s.isEmpty)
        // Two counted days are too few for an average, and days not recorded do not lower one.
        fun counted(n: Int) = DayUse((1..n).map { UseDay(date(it).toString(), buzzes = 30) }, sinceMs = at(0, 0))
        assertNull(BatterySummary.of(emptyList(), counted(2), emptyMap(), 30, at(20, 0), zone).buzzes)
        assertEquals(30.0, BatterySummary.of(emptyList(), counted(4), emptyMap(), 30, at(20, 0), zone).buzzes!!, 0.0)
    }

    @Test fun theSummaryFollowsItsRange() {
        val days = (0..13).map { day(it, if (it < 7) 5.0 else 10.0) }
        val work = WorkoutUse.byDay(listOf(WorkoutRow(at(2, 9), 1, "", totalSec = 3600), WorkoutRow(at(10, 9), 1, "", endMs = at(10, 9, 30))), zone)
        val week = BatterySummary.of(days, DayUse(), work, 7, at(13, 23, 59), zone)
        assertEquals(10.0, week.perDay!!, 0.01); assertEquals(5.0, week.before!!, 0.01); assertEquals(BatteryDirection.UP, week.direction)
        assertEquals(WorkoutUse(1, 30), week.workouts)
        assertEquals(WorkoutUse(2, 90), BatterySummary.of(days, DayUse(), work, 30, at(13, 23, 59), zone).workouts)
    }

    @Test fun aDaySaysWhatWasMeasuredOfIt() {
        fun of(b: BatteryDay?) = BatteryDayUse.of(date(1), b, DayUse(), emptyMap(), at(5, 0), zone)
        assertTrue(of(day(1, 6.0)).whole)
        of(day(1, 6.0).copy(drainMs = 14 * hour)).let { assertFalse(it.whole); assertEquals(14 * 60, it.measuredMin) }
        for (none in listOf(null, day(1, 0.0).copy(drainMs = 0))) of(none).let {
            assertNull(it.used); assertNull(it.buzzes); assertNull(it.hr); assertNull(it.lightMin); assertNull(it.connectedMin); assertNull(it.workouts)
        }
    }
}
