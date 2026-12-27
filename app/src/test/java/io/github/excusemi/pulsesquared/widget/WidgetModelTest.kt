package io.github.excusemi.pulsesquared.widget

import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.battery.BatteryScale
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.insights.ReadinessResult
import io.github.excusemi.pulsesquared.theme.AppTheme
import io.github.excusemi.pulsesquared.theme.SwTokens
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
