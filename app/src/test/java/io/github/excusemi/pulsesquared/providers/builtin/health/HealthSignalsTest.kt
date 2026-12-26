package io.github.excusemi.pulsesquared.providers.builtin.health

import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.catalog.FamilyBattery
import io.github.excusemi.pulsesquared.providers.builtin.BuiltinMessage
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The health signals engine, per signal: baseline, not worn, cooldowns, once per occurrence. */
class HealthSignalsTest {
    private val utc = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 2)
    private fun at(h: Int, m: Int = 0, date: LocalDate = today) = ZonedDateTime.of(date, LocalTime.of(h, m), utc).toInstant().toEpochMilli()
    private val now = at(15, 10)

    /** 20 days of resting heart rate around 60 before today. */
    private val usual = (1..20).map { DayHealth(today.minusDays(it.toLong()), hrRest = listOf(58, 60, 62)[it % 3]) }

    /** Worn from 13:00 to 15:00: a trusted value every 10 minutes. */
    private val wornHr = (0 until 12).map { HrSample(at(13) + it * 600_000L, 70, 75) }

    private fun snap(
        nowMs: Long = now, days: List<DayHealth> = usual, hours: List<HourSteps> = emptyList(), hr: List<HrSample> = emptyList(),
        goal: Int? = null, battery: BatteryNow? = null, asleep: Boolean? = null,
    ) = HealthSnapshot("w1", nowMs, utc, days, hours, hr, goal, battery, asleep)

    private fun kinds(r: HealthResult) = r.signals.map { it.kind }

    // Resting heart rate.

    @Test fun baselineIsTheMedianOfEnoughDays() {
        assertEquals(60, HealthRules.baseline(usual, today))
        assertEquals(null, HealthRules.baseline(usual.take(13), today))
        assertEquals(70, HealthRules.rhrThreshold(60))
        assertEquals(92, HealthRules.rhrThreshold(80))
    }

    @Test fun rhrHighAgainstOwnBaseline() {
        val r = HealthSignals.check(snap(days = usual + DayHealth(today, hrRest = 71)), HealthState())
        assertEquals(listOf(HealthSignal.RhrHigh(today, 71, 60)), r.signals)
        assertEquals("Health signal resting heart rate higher than usual (watch w1): fired, 71 bpm, usual 60 bpm (over 70)", HealthLog.line("w1", r.decisions.single()))
        // A little higher is not unusual; too few days gives nothing.
        assertEquals(emptyList<HealthSignal>(), HealthSignals.check(snap(days = usual + DayHealth(today, hrRest = 69)), HealthState()).signals)
        assertEquals(emptyList<HealthSignal>(), HealthSignals.check(snap(days = usual.take(10) + DayHealth(today, hrRest = 90)), HealthState()).signals)
    }

    @Test fun rhrOncePerDayAndCooldown() {
        val first = HealthSignals.check(snap(days = usual + DayHealth(today, hrRest = 75)), HealthState())
        assertEquals(1, first.signals.size)
        assertEquals(emptyList<HealthSignal>(), HealthSignals.check(snap(days = usual + DayHealth(today, hrRest = 75)), first.state).signals)
        val tomorrow = today.plusDays(1)
        val next = HealthSignals.check(snap(nowMs = now + 86_400_000L, days = usual + DayHealth(today, hrRest = 75) + DayHealth(tomorrow, hrRest = 76)), first.state)
        assertEquals(emptyList<HealthSignal>(), next.signals)
        assertEquals("told less than 72 h ago", next.decisions.single().why)
        val later = HealthSignals.check(snap(nowMs = now + 3 * 86_400_000L, days = usual + DayHealth(today.plusDays(3), hrRest = 78)), first.state)
        assertEquals(listOf(HealthSignalKind.RHR_HIGH), kinds(later))
    }

    // No movement.

    private val stillHours = listOf(HourSteps(at(13), 20), HourSteps(at(14), 15))

    @Test fun stillWhenWornDuringTheDay() {
        val r = HealthSignals.check(snap(hours = stillHours, hr = wornHr), HealthState())
        assertEquals(listOf(HealthSignal.Still(at(13), at(15), 35, "2026-12-02T15")), r.signals)
        assertEquals("health:still:2026-12-02T15", r.signals.single().key)
    }

    @Test fun stillNotWhenNotWorn() {
        // No heart rate, or only values the watch does not trust (put on just now).
        val untrusted = wornHr.map { it.copy(reliability = 25) }
        for (hr in listOf(emptyList(), untrusted, wornHr.take(6))) {
            val r = HealthSignals.check(snap(hours = stillHours, hr = hr), HealthState())
            assertEquals(emptyList<HealthSignal>(), r.signals)
            assertEquals("not worn", r.decisions.single().why)
        }
    }

    @Test fun stillNotWhenTheWatchWasTakenOff() {
        // A heart rate every 2 minutes up to 14:30, then none: the watch lies still on a table, which is no "no movement".
        val hr = (0..45).map { HrSample(at(13) + it * 120_000L, 90, 75) }
        val r = HealthSignals.check(snap(hours = stillHours, hr = hr), HealthState())
        assertTrue(r.signals.isEmpty())
        assertEquals("taken off (no heart rate since 14:30)", r.decisions.single().why)
    }

    @Test fun aHeartRateTheWatchStoppedByItselfIsNoTakenOff() {
        // As above, but the watch measures in activities and at night only: the same end at 14:30 is a workout's.
        val hr = (0..45).map { HrSample(at(13) + it * 120_000L, 90, 75) }
        val set = io.github.excusemi.pulsesquared.autolight.HrMeasuring("activities", 0, io.github.excusemi.pulsesquared.utils.NightGuard.Span(23 * 60, 8 * 60), utc)
        val r = HealthSignals.check(snap(hours = stillHours, hr = hr).copy(measuring = set), HealthState())
        assertEquals(listOf(HealthSignalKind.STILL), kinds(r))
    }

    @Test fun stillNotAtNightAsleepOrWithoutData() {
        val night = at(23, 10)
        val nightHours = listOf(HourSteps(at(21), 0), HourSteps(at(22), 0))
        val nightHr = (0 until 12).map { HrSample(at(21) + it * 600_000L, 60, 100) }
        assertEquals(emptyList<HealthSignal>(), HealthSignals.check(snap(nowMs = night, hours = nightHours, hr = nightHr), HealthState()).signals)
        assertEquals("asleep", HealthSignals.check(snap(hours = stillHours, hr = wornHr, asleep = true), HealthState()).decisions.single().why)
        assertTrue(HealthSignals.check(snap(hours = stillHours.take(1), hr = wornHr), HealthState()).decisions.isEmpty())
        assertTrue(HealthSignals.check(snap(hours = listOf(HourSteps(at(13), 20), HourSteps(at(14), 400)), hr = wornHr), HealthState()).signals.isEmpty())
    }

    @Test fun stillNotWhileTheWindowOverlapsTheNight() {
        // Up at 13:40: the window 13:00 to 15:00 holds 40 min of sleep.
        val r = HealthSignals.check(snap(hours = stillHours, hr = wornHr).copy(upSinceMs = at(13, 40)), HealthState())
        assertTrue(r.signals.isEmpty())
        assertEquals("not yet, up since 13:40", r.decisions.single().why)
        assertEquals("Health signal no movement for 2 h (watch w1): held back, not yet, up since 13:40", HealthLog.line("w1", r.decisions.single()))
        // The quiet night on, or the night not read yet: not either.
        val held = HealthSignals.check(snap(hours = stillHours, hr = wornHr).copy(upSinceMs = at(12, 30), nightHeld = "the quiet night"), HealthState())
        assertTrue(held.signals.isEmpty())
        assertEquals("the quiet night", held.decisions.single().why)
    }

    @Test fun stillAfterTwoFullHoursUp() {
        // Up at 13:00 sharp, few steps until 15:00: told.
        val r = HealthSignals.check(snap(hours = stillHours, hr = wornHr).copy(upSinceMs = at(13)), HealthState())
        assertEquals(listOf(HealthSignalKind.STILL), kinds(r))
        // Up since the morning: the daytime rule as before.
        val day = HealthSignals.check(snap(hours = stillHours, hr = wornHr).copy(upSinceMs = at(8, 15)), HealthState())
        assertEquals(listOf(HealthSignal.Still(at(13), at(15), 35, "2026-12-02T15")), day.signals)
    }

    @Test fun stillNotWhenTheWatchRemindedItself() {
        val days = usual + DayHealth(today, stepReminders = listOf(LocalTime.of(14, 0)))
        val r = HealthSignals.check(snap(days = days, hours = stillHours, hr = wornHr), HealthState())
        assertEquals("the watch gave its own step reminder", r.decisions.single().why)
    }

    @Test fun stillOncePerSpellUntilMoved() {
        val first = HealthSignals.check(snap(hours = stillHours, hr = wornHr), HealthState())
        val hr2 = wornHr + (0 until 12).map { HrSample(at(15) + it * 600_000L, 70, 100) }
        val stillOn = stillHours + HourSteps(at(15), 10) + HourSteps(at(16), 10)
        val again = HealthSignals.check(snap(nowMs = at(17, 5), hours = stillOn, hr = hr2 + (0 until 6).map { HrSample(at(16) + it * 600_000L, 70, 100) }), first.state)
        assertEquals(emptyList<HealthSignal>(), again.signals)
        assertEquals("still since the last time told", again.decisions.single().why)
        // Moved at 15:00, then still again 16:00 to 18:00: told again.
        val hours = stillHours + HourSteps(at(15), 900) + HourSteps(at(16), 5) + HourSteps(at(17), 5)
        val hr3 = (0 until 18).map { HrSample(at(16) + it * 400_000L, 70, 100) }
        val moved = HealthSignals.check(snap(nowMs = at(18, 2), hours = hours, hr = hr3), first.state)
        assertEquals(listOf(HealthSignalKind.STILL), kinds(moved))
    }

    // Step goal.

    @Test fun stepGoalOncePerDay() {
        val days = usual + DayHealth(today, steps = 10_250)
        val r = HealthSignals.check(snap(days = days, goal = 10_000), HealthState())
        assertEquals(listOf(HealthSignal.StepGoal(today, 10_250, 10_000)), r.signals)
        assertEquals(emptyList<HealthSignal>(), HealthSignals.check(snap(days = days, goal = 10_000), r.state).signals)
        assertEquals(emptyList<HealthSignal>(), HealthSignals.check(snap(days = usual + DayHealth(today, steps = 9_000), goal = 10_000), HealthState()).signals)
        assertEquals(emptyList<HealthSignal>(), HealthSignals.check(snap(days = days, goal = null), HealthState()).signals)
        // From the hours when the day has no total yet.
        val fromHours = HealthSignals.check(snap(hours = listOf(HourSteps(at(9), 3_000), HourSteps(at(10), 3_000)), goal = 6_000), HealthState())
        assertEquals(listOf(HealthSignalKind.STEP_GOAL), kinds(fromHours))
    }

    // Battery.

    private fun battery(p: Int, atMs: Long, solar: Boolean = false, low: Int? = null) =
        BatteryNow("w1", p, atMs, family = FamilyBattery(if (solar) listOf("solar") else listOf("usb"), low))

    @Test fun batteryLowOncePerDischarge() {
        var st = HealthState()
        val fired = mutableListOf<Int>()
        for ((i, p) in listOf(40, 15, 14, 12, 20, 30, 14, 36, 26, 14).withIndex()) {
            val r = HealthSignals.check(snap(battery = battery(p, now - 100_000L + i)), st)
            if (r.signals.isNotEmpty()) fired += p
            st = r.state
        }
        // 15 tells, lower ones not, 30 is no charge yet, 36 (more than 20 above 15) re-arms, 14 tells again.
        assertEquals(listOf(15, 14), fired)
        // The same reading looked at again tells nothing.
        val once = HealthSignals.check(snap(battery = battery(10, 1L)), HealthState())
        assertEquals(1, once.signals.size)
        assertEquals(0, HealthSignals.check(snap(battery = battery(10, 1L)), once.state.copy(batteryAlerted = false)).signals.size)
    }

    @Test fun batteryUsesTheWatchsOwnLowMarkAndSolar() {
        val r = HealthSignals.check(snap(battery = battery(19, now, solar = true, low = 20)), HealthState())
        val sig = r.signals.single() as HealthSignal.BatteryLow
        assertTrue(sig.now.solarOnly)
        assertEquals("19 %, line 20 %, charged by light", r.decisions.single().why)
    }

    @Test fun anH5600TellsAtOneBarOncePerDischarge() {
        var st = HealthState()
        val why = mutableListOf<String>()
        for ((i, p) in listOf(67, 50, 33, 50, 33, 17, 67, 50, 17).withIndex()) {
            val r = HealthSignals.check(snap(battery = BatteryNow("w1", p, now - 100_000L + i, family = FamilyBattery(listOf("usb", "solar"), 17), steps = true)), st)
            why += r.decisions.map { it.why }
            st = r.state
        }
        assertEquals(listOf("1 bar (33 %), line 1 bar (33 %)", "Low (17 %), line 1 bar (33 %)"), why)
    }

    // The provider facade with a fake data source.

    private class MapKv : KeyValueStore {
        val m = mutableMapOf<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    private object Words : HealthWords {
        override fun fields(sig: HealthSignal) = mapOf("kind" to sig.kind.id)
    }

    @Test fun providerKeepsStateAndLogsChangesOnly() {
        var data = snap(hours = stillHours, hr = emptyList())
        val got = mutableListOf<Triple<String, String, Map<String, String>>>()
        val lines = mutableListOf<String>()
        val p = HealthProvider({ _, _ -> data }, MapKv(), Words, { lines += it }) { id, w, f -> got += Triple(id, w, f) }
        p.check("w1", now); p.check("w1", now)
        assertEquals(listOf("Health signal no movement for 2 h (watch w1): held back, not worn"), lines)
        data = snap(hours = stillHours, hr = wornHr, days = usual + DayHealth(today, steps = 12_000), goal = 10_000)
        p.check("w1", now); p.check("w1", now)
        // The signals fire their triggers once (no message of their own), each with its line.
        assertEquals(listOf("still", "step_goal"), got.map { it.first })
        assertEquals(mapOf("kind" to "still"), got.first().third)
        assertEquals("w1", got.first().second)
        assertTrue(lines.drop(1).all { it.contains(": fired, ") })
    }
}
