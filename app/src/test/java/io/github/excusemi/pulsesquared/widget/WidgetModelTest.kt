package io.github.excusemi.pulsesquared.widget

import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.battery.BatteryScale
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.insights.ReadinessResult
import io.github.excusemi.pulsesquared.theme.AppTheme
import io.github.excusemi.pulsesquared.theme.SwTokens
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the home screen widget shows of made-up stored values. */
class WidgetModelTest {
    private val noon = LocalDateTime.of(2026, 3, 10, 12, 0)
    private val night = NightRow("2026-03-10", rechargeStatus = 5, rechargeLevel = 40, totalMin = 452, hrvBaseline = 40)
    private val day = DayRow("2026-03-10", steps = 6420)
    private val battery = BatteryNow("w", BatteryScale.percent(4), 0, steps = true)

    private fun of(now: LocalDateTime = noon, nights: List<NightRow> = listOf(night), day: DayRow? = this.day, readiness: ReadinessResult? = null) =
        WidgetModel.of(battery, nights, readiness, day, now)

    @Test fun nothingYet() {
        val c = WidgetModel.of(null, emptyList(), null, null, noon)
        assertEquals(WidgetContent(), c)
        assertNull("nothing of a day: no alarm", WidgetModel.oldAt(c, emptyList(), noon))
    }

    @Test fun allThere() = assertEquals(WidgetContent(WidgetBattery(BatteryScale.percent(4), true), ring = 11, recovery = 5, sleepMin = 452, steps = 6420), of())

    @Test fun aMissingNightIsNotAnOlderOne() {
        val c = of(nights = listOf(night.copy(date = "2026-03-09")))
        assertEquals(listOf(null, null, null, 6420), listOf(c.ring, c.recovery, c.sleepMin, c.steps))
    }

    @Test fun yesterdaysStepsAreNotTodays() = assertNull(of(day = day.copy(date = "2026-03-09")).steps)

    private fun hr(minute: Int, bpm: Int, reliability: Int? = 100, date: String = "2026-03-10") = HrSlotRow(date, minute, bpm, reliability)
    private fun at(h: Int, m: Int) = LocalDateTime.of(2026, 3, 10, h, m)

    /** The newest one the watch trusts, at the end of its two minutes or, while they run, at the time of the read. */
    @Test fun theHeartRateWithItsTime() {
        val slots = listOf(hr(11 * 60 + 40, 64), hr(11 * 60 + 50, 71), hr(11 * 60 + 52, 140, reliability = 25))
        assertEquals(WidgetHeart(71, LocalTime.of(11, 52)), WidgetModel.heart(slots, null, noon))
        assertEquals(WidgetHeart(71, LocalTime.of(11, 51)), WidgetModel.heart(slots, at(11, 51), noon))
        assertNull(WidgetModel.heart(listOf(hr(700, 71, reliability = 0)), null, noon))
        assertNull("yesterday's", WidgetModel.heart(listOf(hr(700, 71, date = "2026-03-09")), null, noon))
        assertNull(WidgetModel.heart(emptyList(), null, noon))
        // The two minutes still running, read in their first one: not 12:01 at 12:00.
        assertEquals(WidgetHeart(66, LocalTime.of(12, 0)), WidgetModel.heart(listOf(hr(12 * 60, 66)), at(12, 0), noon))
    }

    /** Measuring at night and in activities only: the morning's last one is all there is, grey, until midnight. */
    @Test fun anOldHeartRateIsGreyAndGoesAtMidnight() {
        val slots = listOf(hr(10 * 60 + 34, 71))
        fun shown(now: LocalDateTime) = WidgetContent(heart = WidgetModel.heart(slots, null, now))
        val fresh = shown(at(10, 40))
        assertEquals(WidgetHeart(71, LocalTime.of(10, 36)), fresh.heart)
        assertEquals("one moment, and then no more until midnight", at(11, 6), WidgetModel.oldAt(fresh, emptyList(), at(10, 40)))
        assertEquals(false, shown(at(11, 5)).heart?.old)
        val old = shown(at(11, 6))
        assertEquals(WidgetHeart(71, LocalTime.of(10, 36), old = true), old.heart)
        assertEquals(old, shown(at(23, 15)))
        val midnight = LocalDateTime.of(2026, 3, 11, 0, 0)
        assertEquals(midnight, WidgetModel.oldAt(old, emptyList(), at(23, 15)))
        assertNull(shown(midnight).heart)
    }

    /** As Android 12 picks: the nearest that fits; two cells wide is never the list. */
    @Test fun theLayoutForAPlace() {
        val picked = mapOf((57 to 118) to WidgetSize.NARROW_LOW, (57 to 150) to WidgetSize.NARROW, (72 to 180) to WidgetSize.NARROW_NAMES,
            (78 to 224) to WidgetSize.NARROW_TALL, (110 to 110) to WidgetSize.SQUARE, (127 to 117) to WidgetSize.SQUARE_MIDDLE,
            (155 to 150) to WidgetSize.SQUARE_LARGE, (172 to 205) to WidgetSize.SQUARE_TALL, (200 to 205) to WidgetSize.SQUARE_LARGEST,
            (172 to 224) to WidgetSize.SQUARE_HIGH, (200 to 220) to WidgetSize.SQUARE_HIGHEST,
            (240 to 110) to WidgetSize.LINE, (290 to 110) to WidgetSize.LINE_LONG, (276 to 180) to WidgetSize.WIDE,
            (276 to 220) to WidgetSize.WIDE_TALL, (360 to 220) to WidgetSize.WIDE_TALL, (45 to 118) to WidgetSize.NARROWEST, (30 to 30) to WidgetSize.NARROWEST)
        assertEquals(picked, picked.mapValues { (p, _) -> WidgetSize.of(p.first, p.second) })
    }

    @Test fun zeroStepsIsAValue() = assertEquals(0, of(day = day.copy(steps = 0)).steps)

    /** The watch has no usual values yet and the app's readiness disagrees: its word, without a place on the watch's ring. */
    @Test fun theAppsVerdictHasNoRing() {
        val c = of(nights = listOf(night.copy(hrvBaseline = null)), readiness = ReadinessResult.Score(20, 452, 460, null, null, null, null))
        assertEquals(listOf(null, 1), listOf(c.ring, c.recovery))
    }

    /** At the moment given, not before it, the clock changes what shows: first midnight, then the night's end at 04:00. */
    @Test fun theClockChangesItAtTheMomentsGiven() {
        val nights = listOf(night)
        val midnight = WidgetModel.oldAt(of(), nights, noon)!!
        assertEquals(LocalDateTime.of(2026, 3, 11, 0, 0), midnight)
        assertEquals(of(), of(now = midnight.minusMinutes(1)))
        val after = of(now = midnight)
        assertEquals(of().copy(steps = null), after)
        val four = WidgetModel.oldAt(after, nights, midnight)!!
        assertEquals(LocalDateTime.of(2026, 3, 11, 4, 0), four)
        assertEquals(after, of(now = four.minusMinutes(1)))
        val empty = of(now = four)
        assertEquals(WidgetContent(after.battery), empty)
        assertNull(WidgetModel.oldAt(empty, nights, four))
    }

    private val seven = WidgetValue.entries.toList()
    private val scored = night.copy(score = 82, hrv = 48)
    private fun load(date: String, strain: Int, tolerance: Int = 30) = DayRow(date, hrRest = 54, cardioRatio = 1.1f, cardioStrain = strain, cardioTolerance = tolerance, cardioFeedback = 2)
    private fun chosen(vararg shown: WidgetValue, now: LocalDateTime = noon, nights: List<NightRow> = listOf(scored), days: List<DayRow> = listOf(load("2026-03-10", 42)),
        readiness: ReadinessResult? = ReadinessResult.Score(74, 452, 460)) =
        WidgetModel.of(battery, nights, readiness, day, now, listOf(hr(11 * 60 + 40, 64)), null, shown.toList(), days)

    @Test fun theOtherValues() {
        val c = chosen(*seven.toTypedArray())
        assertEquals(listOf(82, WidgetStrain(42), 74, 48, 54), listOf(c.score, c.strain, c.readiness, c.hrv, c.resting))
        assertEquals("as the standard ones", listOf(11, 5, 452, 6420, 64), listOf(c.ring, c.recovery, c.sleepMin, c.steps, c.heart?.bpm))
        val none = chosen(*seven.toTypedArray(), nights = emptyList(), days = emptyList(), readiness = null)
        assertEquals(listOf(null, null, null, null, null), listOf(none.score, none.strain, none.readiness, none.hrv, none.resting))
        assertNull("too few nights to know", chosen(WidgetValue.READINESS, readiness = ReadinessResult.NotEnough(452, 2, 5)).readiness)
        val older = chosen(WidgetValue.SCORE, WidgetValue.READINESS, WidgetValue.HRV, nights = listOf(scored.copy(date = "2026-03-09")))
        assertEquals("not last night's", listOf(null, null, null), listOf(older.score, older.readiness, older.hrv))
    }

    /** The newest load of the last seven days, as Today shows it; no load at all is no value, never 0. */
    @Test fun theStrain() {
        val today = noon.toLocalDate()
        assertEquals(WidgetStrain(42), WidgetModel.strain(listOf(load("2026-03-08", 30), load("2026-03-10", 42)), today))
        assertEquals(WidgetStrain(30, LocalDate.of(2026, 3, 8)), WidgetModel.strain(listOf(load("2026-03-08", 30), DayRow("2026-03-10", steps = 5)), today))
        assertEquals(WidgetStrain(30, LocalDate.of(2026, 3, 4)), WidgetModel.strain(listOf(load("2026-03-04", 30)), today))
        assertNull("a week old", WidgetModel.strain(listOf(load("2026-03-03", 30)), today))
        assertNull("no load", WidgetModel.strain(listOf(load("2026-03-10", 0, 0)), today))
        assertNull("no load now, whatever there was", WidgetModel.strain(listOf(load("2026-03-08", 30), load("2026-03-10", 0, 0)), today))
        assertEquals("rested", WidgetStrain(0), WidgetModel.strain(listOf(load("2026-03-10", 0)), today))
        assertNull(WidgetModel.strain(listOf(load("2026-03-10", 1000)), today))
        assertNull(WidgetModel.strain(emptyList(), today))
    }

    /** A value that is not chosen is not there: it draws nothing again and sets no clock. */
    @Test fun whatIsNotChosenNeedsNothing() {
        for (v in seven) {
            val c = chosen(v)
            val there = listOf(c.recovery, c.sleepMin, c.score, c.hrv, c.readiness, c.heart, c.resting, c.steps, c.strain)
            assertEquals("$v: one widget's part of all", c, chosen(*seven.toTypedArray()).only(listOf(v)))
            assertEquals("$v", listOf(v), seven.filterIndexed { i, _ -> there[i] != null })
            assertEquals("$v", v == WidgetValue.RECOVERY, c.ring != null)
        }
        fun old(vararg v: WidgetValue, now: LocalDateTime = noon, days: List<DayRow> = listOf(load("2026-03-10", 42))) = WidgetModel.oldAt(chosen(*v, now = now, days = days), listOf(scored), now)
        val midnight = LocalDateTime.of(2026, 3, 11, 0, 0)
        for (v in listOf(WidgetValue.RECOVERY, WidgetValue.SLEEP, WidgetValue.SCORE, WidgetValue.READINESS, WidgetValue.HRV)) assertEquals("$v", midnight.withHour(4), old(v))
        assertEquals("the heart rate goes grey", at(12, 12), old(WidgetValue.HEART, WidgetValue.SCORE))
        assertEquals(midnight, old(WidgetValue.STEPS, WidgetValue.SCORE))
        assertEquals(midnight, old(WidgetValue.STRAIN, WidgetValue.SCORE))
        assertEquals(midnight, old(WidgetValue.RESTING, WidgetValue.SCORE))
        val earlier = listOf(load("2026-03-08", 30))
        assertEquals("an earlier day's changes only when it goes", LocalDateTime.of(2026, 3, 15, 0, 0), old(WidgetValue.STRAIN, days = earlier))
        assertNull(old(WidgetValue.STRAIN, days = emptyList()))
    }

    /** Today's, by Today's rule: not yesterday's, and none that lies far below the days before it. */
    @Test fun theRestingHeartRate() {
        fun resting(vararg rest: Pair<String, Int?>) = chosen(WidgetValue.RESTING, days = rest.map { DayRow(it.first, hrRest = it.second) }).resting
        assertEquals(54, resting("2026-03-09" to 55, "2026-03-10" to 54))
        assertNull(resting("2026-03-09" to 55))
        assertNull(resting("2026-03-10" to null))
        val before = (4..9).map { "2026-03-0$it" to 60 as Int? }.toTypedArray()
        assertNull("a typed-in number", resting(*before, "2026-03-10" to 40))
        assertEquals(58, resting(*before, "2026-03-10" to 58))
    }

    /** At the moments given the strain changes, not before. */
    @Test fun theStrainAtItsMoments() {
        val days = listOf(load("2026-03-10", 42))
        fun at(now: LocalDateTime) = chosen(WidgetValue.STRAIN, now = now, days = days)
        val first = WidgetModel.oldAt(at(noon), emptyList(), noon)!!
        assertEquals(WidgetStrain(42), at(first.minusMinutes(1)).strain)
        assertEquals(WidgetStrain(42, LocalDate.of(2026, 3, 10)), at(first).strain)
        val gone = WidgetModel.oldAt(at(first), emptyList(), first)!!
        assertEquals(at(first), at(gone.minusMinutes(1)))
        assertNull(at(gone).strain)
        assertNull(WidgetModel.oldAt(at(gone), emptyList(), gone))
    }

    @Test fun theThemeSettingPicksThePalette() {
        val l = SwTokens.Light
        val d = SwTokens.Dark
        assertEquals(WidgetLook(l, d), WidgetLook.of(AppTheme.Choice.AUTO, phoneDark = true, sdk = 31))
        assertEquals(WidgetLook(d, d), WidgetLook.of(AppTheme.Choice.AUTO, phoneDark = true, sdk = 30))
        assertEquals(WidgetLook(l, l), WidgetLook.of(AppTheme.Choice.AUTO, phoneDark = false, sdk = 30))
        assertEquals(WidgetLook(l, l), WidgetLook.of(AppTheme.Choice.LIGHT, phoneDark = true, sdk = 36))
        assertEquals(WidgetLook(d, d), WidgetLook.of(AppTheme.Choice.DARK, phoneDark = false, sdk = 36))
    }
}
