package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.ui.battery.BATTERY_SHARE_TAG
import io.github.excusemi.pulsesquared.ui.battery.BATTERY_DAY_TAG
import io.github.excusemi.pulsesquared.ui.battery.BATTERY_DAY_BACK_TAG
import io.github.excusemi.pulsesquared.battery.BatteryEstimate
import io.github.excusemi.pulsesquared.battery.BatteryHistoryStore
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.battery.BatteryReading
import io.github.excusemi.pulsesquared.ui.battery.BatteryContent
import io.github.excusemi.pulsesquared.ui.battery.BatteryPageUi
import java.time.ZoneOffset
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import org.junit.Test

/** The Battery page: a drain with its way to empty, charging, and too few readings for a chart. */
class BatteryPageScreenshotTest : ScreenshotTest() {
    private val day = BatteryHistoryStore.DAY_MS
    // 2026-11-27 12:00 UTC.
    private val now = 1_795_780_800_000L
    private fun r(daysAgo: Double, p: Int) = BatteryReading(now - (daysAgo * day).toLong(), p)
    private fun ui(rs: List<BatteryReading>) =
        BatteryPageUi(rs.last().let { BatteryNow("w", it.percent, it.atMs, BatteryEstimate.life(rs, now)) }, rs, now)

    /** An H5600 (7 steps): down, a charge a week ago, down again. */
    private val normal = ui(listOf(r(13.5, 83), r(12.0, 67), r(9.0, 50), r(7.5, 100), r(6.0, 83), r(3.0, 67), r(0.2, 67)))
    private val charging = ui(listOf(r(11.0, 83), r(9.0, 67), r(6.0, 50), r(3.0, 33), r(0.1, 67)))
    private val little = ui(listOf(r(0.1, 83)))

    private fun page(ui: BatteryPageUi): @androidx.compose.runtime.Composable () -> Unit = { BatteryContent(ui, zone = ZoneOffset.UTC, work = kotlinx.coroutines.Dispatchers.Unconfined) }

    @Test fun normalLightAndDark() = snapBoth("battery_page_normal", content = page(normal))
    @Test fun chargingLightAndDark() = snapBoth("battery_page_charging", content = page(charging))
    /**
     * Two months of an H5600: about 3 points a day the month before, about 5 this month (a step of 17 every three or four
     * days), charged twice. The drain chart below the level.
     */
    private val drain = run {
        val rs = mutableListOf<BatteryReading>()
        var p = 100
        var d = 60.0
        while (d >= 0.2) {
            val stepDays = if (d > 30) 5.5 else 3.4
            rs += r(d, p); rs += r(d - stepDays / 2, p)
            p -= 17
            if (p < 17) { d -= stepDays; rs += r(d, 33); d -= 0.1; p = 100; rs += r(d, p) } else d -= stepDays
        }
        val past = rs.filter { it.atMs <= now }.sortedBy { it.atMs }
        val days = io.github.excusemi.pulsesquared.battery.BatteryRollup.build(past, ZoneOffset.UTC).days
        ui(past.filter { it.atMs > now - 30 * day }).copy(days = days)
    }
    private fun toDrain() { composeRule.onNode(androidx.compose.ui.test.hasTestTag(io.github.excusemi.pulsesquared.ui.battery.BATTERY_DRAIN_TAG)).performScrollTo() }

    @Test fun drainLightAndDark() = snapBoth("battery_page_drain", before = ::toDrain, content = page(drain))
    /** A pinch out across the middle of the chart tagged [tag]: zoomed in on the time axis, "Show all" under it. */
    private fun pinch(tag: String): () -> Unit = {
        composeRule.onNode(androidx.compose.ui.test.hasTestTag(tag)).performScrollTo().performTouchInput {
            pinch(center - androidx.compose.ui.geometry.Offset(40f, 0f), center - androidx.compose.ui.geometry.Offset(width * 0.4f, 0f),
                center + androidx.compose.ui.geometry.Offset(40f, 0f), center + androidx.compose.ui.geometry.Offset(width * 0.4f, 0f), 400)
        }
        composeRule.waitForIdle()
    }

    @Test fun zoomed() = snapBoth("battery_page_zoomed", before = pinch(io.github.excusemi.pulsesquared.ui.battery.BATTERY_CHART_TAG), content = page(normal))
    @Test fun littleLightAndDark() = snapBoth("battery_page_little", content = page(little))
    /** Days of readings into a page for the watch named [name]: the readings of the last 30 days, the summaries of all. */
    private fun watchPage(name: String, family: io.github.excusemi.pulsesquared.catalog.FamilyBattery?, all: List<BatteryReading>): BatteryPageUi {
        val steps = io.github.excusemi.pulsesquared.battery.BatteryScale.isH5600(name)
        // As the app reads an H5600: every six hours the level of the last one.
        val past = all.filter { it.atMs <= now }.sortedBy { it.atMs }.let { l ->
            if (!steps) l else l.zipWithNext().flatMap { (a, b) -> (a.atMs until b.atMs step day / 4).map { BatteryReading(it, a.percent) } } + l.last() }
        val charging = io.github.excusemi.pulsesquared.battery.WatchCharging.of(name, family)
        val rs = past.filter { it.atMs > now - 30 * day }
        val last = rs.last()
        // As the app: a watch that light keeps charged has no days left ([io.github.excusemi.pulsesquared.battery.WatchBattery]).
        val life = if (charging?.charging?.solar == true) null else BatteryEstimate.life(rs, now)
        return BatteryPageUi(BatteryNow("w", last.percent, last.atMs, life, family, charging, steps = io.github.excusemi.pulsesquared.battery.BatteryScale.isH5600(name)), rs, now,
            days = io.github.excusemi.pulsesquared.battery.BatteryRollup.run { shown(build(past, ZoneOffset.UTC, steps = io.github.excusemi.pulsesquared.battery.BatteryScale.isH5600(name)), ZoneOffset.UTC) })
    }

    /** A GMW-B5000 (solar) over 120 days: up in the light by day, down a little at night, a duller month in between. */
    private val solarGmw = watchPage("CASIO GMW-B5000", null, (0 until 240).map { h ->
        val d = 120.0 - h * 0.5
        val dull = if (d in 40.0..70.0) 8 else 0
        r(d, (if (h % 2 == 0) 92 else 86) - dull + ((h / 20) % 3))
    })

    /** A DW-H5600 (solar and cable, 7 steps): down a step every day or two, back to HIGH about every ten days. */
    private val solarUsbH5600 = watchPage("CASIO DW-H5600", io.github.excusemi.pulsesquared.catalog.FamilyBattery(listOf("usb", "solar"), 17), run {
        val rs = mutableListOf<BatteryReading>()
        var p = 100
        var d = 95.0
        while (d >= 0.2) {
            rs += r(d, p)
            p -= 17
            if (p < 33) { rs += r(d - 0.6, 33); d -= 0.7; p = 100; rs += r(d, p) }
            d -= 1.6
        }
        rs
    })

    /** A DW-B5600 (a cell): the drain view as before. */
    private val cellWatch = watchPage("CASIO DW-B5600", null, (0 until 120).map { r(120.0 - it, 100 - it * 2 / 3) })

    @Test fun solar() = snapBoth("battery_page_solar_gmw", content = page(solarGmw))
    @Test fun solarUsb() = snapBoth("battery_page_solar_usb_h5600", content = page(solarUsbH5600))
    /** Solar and cable (NL): the watch's own scale, no days left. */
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun solarUsbDutch() = snap("battery_page_solar_usb_h5600_nl", false, content = page(solarUsbH5600))
    /** A drain watch with no drain measured yet (NL): no empty Drain section under the days left. */
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun normalDutch() = snap("battery_page_normal_nl", false, content = page(normal))
    @Test fun cell() = snapBoth("battery_page_cell", before = ::toDrain, content = page(cellWatch))

    /**
     * A GBX-H5600 over 75 days, made up: a step every three days with the heart rate sensor on Activity & night time,
     * every day and a half with it Always on (the last 14 days and some before); charged at 1 bar. Counts of each day.
     */
    private val uses = run {
        val rs = mutableListOf<BatteryReading>()
        val date = { d: Double -> java.time.Instant.ofEpochMilli(now - (d * day).toLong()).atZone(ZoneOffset.UTC).toLocalDate() }
        val today = date(0.0)
        fun always(ago: Int) = ago <= 12 || ago in 24..33
        var p = 100
        var d = 75.0
        while (d >= 0.1) {
            rs += r(d, p)
            val step = if (always(d.toInt())) 1.5 else 3.0
            if (p <= 33) { d -= 0.25; p = 100; rs += r(d, p) }
            d -= step; p -= 17
            if (d >= 0.1) rs += r(d + 0.1, p + 17)
        }
        val use = io.github.excusemi.pulsesquared.battery.DayUse(
            (0..19).map { i -> io.github.excusemi.pulsesquared.battery.UseDay(today.minusDays(i.toLong()).toString(), if (i == 0) 640 else 1200 - i * 17, 38 + (i * 7) % 23,
                if (i == 0) 720 else 1440, if (!always(i)) 0 else if (i == 5) 1000 else if (i == 0) 720 else 1440, if (i == 0) 720 else 1440, if (i % 3 == 0) 480 else if (i == 0) 720 else 1440, if (i == 0) 720 else 1440, 0) },
            sinceMs = now - 20 * day,
            estimates = (20..74).filter { it % 9 != 0 }.associate { today.minusDays(it.toLong()).toString() to always(it) })
        val work = (0..60 step 4).associate { today.minusDays(it.toLong() + 1) to io.github.excusemi.pulsesquared.battery.WorkoutUse(1, 35 + it % 30) }
        watchPage("CASIO GBX-H5600", io.github.excusemi.pulsesquared.catalog.FamilyBattery(listOf("usb", "solar"), 17), rs).copy(use = use, workouts = work)
    }
    private val topped = watchPage("CASIO GBX-H5600", io.github.excusemi.pulsesquared.catalog.FamilyBattery(listOf("usb", "solar"), 17),
        (0..14).flatMap { i -> listOf(r(30.0 - i * 2, 83), r(29.9 - i * 2, 100), r(28.6 - i * 2, 83)) })
        .copy(use = uses.use, workouts = uses.workouts)
    private fun day(pick: (io.github.excusemi.pulsesquared.battery.BatteryDay) -> Boolean): Int =
        uses.days.filter { pick(it) }.maxOf { it.date }.let { java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.parse(it), java.time.LocalDate.of(2026, 11, 27)).toInt() }
    private fun tag(t: String) = composeRule.onNode(androidx.compose.ui.test.hasTestTag(t))
    /** Back [n] days with the arrow, the list in view. */
    private fun back(n: Int, chip: String? = null): () -> Unit = {
        chip?.let { composeRule.onNode(androidx.compose.ui.test.hasText(it)).performScrollTo().performClick() }
        repeat(n + 1) { tag(BATTERY_DAY_BACK_TAG).performScrollTo().performClick() }
        tag(BATTERY_DAY_TAG).performScrollTo()
        composeRule.waitForIdle()
    }
    private fun summary(chip: String? = null): () -> Unit = {
        chip?.let { composeRule.onNode(androidx.compose.ui.test.hasText(it)).performScrollTo().performClick() }
        tag(BATTERY_SHARE_TAG).performScrollTo()
        composeRule.waitForIdle()
    }
    private val h = 3_600_000L
    private val charged get() = day { it.charged }
    private val whole get() = day { !it.charged && it.drainMs >= 23 * h && it.date < "2026-11-27" }

    @Test fun useMonth() = snapBoth("battery_use_month", content = page(uses))
    @Test fun useDayWhole() = snapBoth("battery_use_day_whole", before = back(whole), content = page(uses))
    @Test fun useDayWeek() = snap("battery_use_day_week", false, before = back(whole, "7 days"), content = page(uses))
    @Test fun useDayCharged() = snapBoth("battery_use_day_charged", before = back(charged), content = page(uses))
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun useDayChargedDutch() = snap("battery_use_day_charged_nl", false, before = back(charged), content = page(uses))
    @Test @org.robolectric.annotation.Config(qualifiers = "de-w360dp-h740dp-420dpi", fontScale = 1.3f) fun useDayChargedGermanLargeFont() =
        snap("battery_use_day_charged_de_large", false, before = back(charged), content = page(uses))
    /** The smallest phone: both signs in a week, in a month where they fit. */
    @Test @org.robolectric.annotation.Config(qualifiers = "w320dp-h700dp-420dpi", fontScale = 1.3f) fun useSmall() =
        snap("battery_use_small", false, before = back(charged), content = page(uses))
    /** Topped up by a step every other day: no average, and why. */
    @Test fun useTopped() = snapBoth("battery_use_topped", before = {
        tag(io.github.excusemi.pulsesquared.ui.battery.BATTERY_SUMMARY_NOTE_TAG).performScrollTo()
        composeRule.waitForIdle()
    }, content = page(topped))
    @Test @org.robolectric.annotation.Config(qualifiers = "de-w360dp-h740dp-420dpi", fontScale = 1.3f) fun useToppedGermanLargeFont() = snap("battery_use_topped_de_large", false, before = {
        tag(io.github.excusemi.pulsesquared.ui.battery.BATTERY_SUMMARY_NOTE_TAG).performScrollTo()
        composeRule.waitForIdle()
    }, content = page(topped))
    /** Yesterday, measured over 14 hours of it. */
    @Test fun useDayPart() = snap("battery_use_day_part", false, before = back(1), content = page(uses.copy(days = uses.days.map {
        if (it.date == "2026-11-26") it.copy(drain = 6.0, drainMs = 14 * h, charged = false) else it })))
    @Test fun useSummaryMonth() = snapBoth("battery_use_summary_month", before = summary(), content = page(uses))
    @Test fun useSummaryWeek() = snap("battery_use_summary_week", false, before = summary("7 days"), content = page(uses))
    @Test @org.robolectric.annotation.Config(qualifiers = "+de") fun useGerman() = snap("battery_use_day_de", false, before = back(whole), content = page(uses))
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun useDutch() = snap("battery_use_summary_nl", false, before = summary(), content = page(uses))
    @Test @org.robolectric.annotation.Config(qualifiers = "de-w360dp-h740dp-420dpi", fontScale = 1.3f) fun useGermanLargeFont() =
        snap("battery_use_day_de_large", false, before = back(whole), content = page(uses))
    @Test @org.robolectric.annotation.Config(qualifiers = "de-w360dp-h740dp-420dpi", fontScale = 1.3f) fun useSummaryGermanLargeFont() =
        snap("battery_use_summary_de_large", false, before = summary(), content = page(uses))
}
