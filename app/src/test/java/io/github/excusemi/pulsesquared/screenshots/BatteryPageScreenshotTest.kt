package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.battery.BatteryEstimate
import io.github.excusemi.pulsesquared.battery.BatteryHistoryStore
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.battery.BatteryReading
import io.github.excusemi.pulsesquared.ui.battery.BatteryContent
import io.github.excusemi.pulsesquared.ui.battery.BatteryPageUi
import java.time.ZoneOffset
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onLast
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

    private fun page(ui: BatteryPageUi): @androidx.compose.runtime.Composable () -> Unit = { BatteryContent(ui, zone = ZoneOffset.UTC) }

    @Test fun normalLight() = snap("battery_page_normal", false, content = page(normal))
    @Test fun normalDark() = snap("battery_page_normal", true, content = page(normal))
    @Test fun chargingLight() = snap("battery_page_charging", false, content = page(charging))
    @Test fun chargingDark() = snap("battery_page_charging", true, content = page(charging))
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

    @Test fun drainLight() = snap("battery_page_drain", false, before = ::toDrain, content = page(drain))
    @Test fun drainDark() = snap("battery_page_drain", true, before = ::toDrain, content = page(drain))
    /** A pinch out across the middle of the chart tagged [tag]: zoomed in on the time axis, "Show all" under it. */
    private fun pinch(tag: String): () -> Unit = {
        composeRule.onNode(androidx.compose.ui.test.hasTestTag(tag)).performScrollTo().performTouchInput {
            pinch(center - androidx.compose.ui.geometry.Offset(40f, 0f), center - androidx.compose.ui.geometry.Offset(width * 0.4f, 0f),
                center + androidx.compose.ui.geometry.Offset(40f, 0f), center + androidx.compose.ui.geometry.Offset(width * 0.4f, 0f), 400)
        }
        composeRule.waitForIdle()
    }

    @Test fun zoomedLight() = snap("battery_page_zoomed", false, before = pinch(io.github.excusemi.pulsesquared.ui.battery.BATTERY_CHART_TAG), content = page(normal))
    @Test fun zoomedDark() = snap("battery_page_zoomed", true, before = pinch(io.github.excusemi.pulsesquared.ui.battery.BATTERY_CHART_TAG), content = page(normal))
    @Test fun littleLight() = snap("battery_page_little", false, content = page(little))
    @Test fun littleDark() = snap("battery_page_little", true, content = page(little))
    /** Days of readings into a page for the watch named [name]: the readings of the last 30 days, the summaries of all. */
    private fun watchPage(name: String, family: io.github.excusemi.pulsesquared.catalog.FamilyBattery?, all: List<BatteryReading>): BatteryPageUi {
        val past = all.filter { it.atMs <= now }.sortedBy { it.atMs }
        val charging = io.github.excusemi.pulsesquared.battery.WatchCharging.of(name, family)
        val rs = past.filter { it.atMs > now - 30 * day }
        val last = rs.last()
        // As the app: only a watch that light alone charges has no days left ([io.github.excusemi.pulsesquared.battery.WatchBattery]).
        val life = if (charging?.charging == io.github.excusemi.pulsesquared.battery.Charging.SOLAR) null else BatteryEstimate.life(rs, now)
        return BatteryPageUi(BatteryNow("w", last.percent, last.atMs, life, family, charging), rs, now,
            days = io.github.excusemi.pulsesquared.battery.BatteryRollup.build(past, ZoneOffset.UTC).days)
    }

    /** A GMW-B5000 (solar) over 120 days: up in the light by day, down a little at night, a duller month in between. */
    private val solarGmw = watchPage("CASIO GMW-B5000", null, (0 until 240).map { h ->
        val d = 120.0 - h * 0.5
        val dull = if (d in 40.0..70.0) 8 else 0
        r(d, (if (h % 2 == 0) 92 else 86) - dull + ((h / 20) % 3))
    })

    /** A DW-H5600 (solar and cable, 7 steps): down a step every day or two, a charge by cable about every ten days. */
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

    @Test fun solarLight() = snap("battery_page_solar_gmw", false, content = page(solarGmw))
    @Test fun solarDark() = snap("battery_page_solar_gmw", true, content = page(solarGmw))
    @Test fun solarUsbLight() = snap("battery_page_solar_usb_h5600", false, content = page(solarUsbH5600))
    @Test fun solarUsbDark() = snap("battery_page_solar_usb_h5600", true, content = page(solarUsbH5600))
    /** Solar and cable with days left (NL): no "kept charged by light" beside them, a note that matches. */
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun solarUsbDutch() = snap("battery_page_solar_usb_h5600_nl", false, content = page(solarUsbH5600))
    /** A drain watch with no drain measured yet (NL): no empty Drain section under the days left. */
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun normalDutch() = snap("battery_page_normal_nl", false, content = page(normal))
    @Test fun cellLight() = snap("battery_page_cell", false, before = ::toDrain, content = page(cellWatch))
    @Test fun cellDark() = snap("battery_page_cell", true, before = ::toDrain, content = page(cellWatch))

    /**
     * A month of the watch's temperature beside the drain: about 31 to 34 °C on the wrist by day, 21 to 23 °C on the
     * nightstand, colder walks outdoors.
     */
    private fun temperatures(days: Int, from: Long = now - days * day) = (0 until ((now - from) / (day / 96)).toInt()).map { q ->
        val at = from + q * day / 96
        val hour = java.time.Instant.ofEpochMilli(at).atZone(ZoneOffset.UTC).hour
        val c = when {
            hour < 7 -> 21 + q % 3
            hour == 12 -> 17 + q % 2
            else -> 31 + (q / 3) % 4 + (at / day % 5).toInt() / 2
        }
        io.github.excusemi.pulsesquared.battery.TemperatureReading(at, c)
    }
    private val warm = drain.copy(temperatures = temperatures(30))
    /** Readings since this morning only (the watch got its first today). */
    private val sinceToday = drain.copy(temperatures = temperatures(0, from = now - 9 * 60 * 60 * 1000L))
    private fun toTemperature() { composeRule.onNode(androidx.compose.ui.test.hasTestTag(io.github.excusemi.pulsesquared.ui.battery.BATTERY_TEMPERATURE_NOTE_TAG)).performScrollTo() }
    private fun daysChip(n: Int): () -> Unit = {
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        // The temperature's chips come last on the page (the drain has a "30 days" too).
        composeRule.onAllNodes(androidx.compose.ui.test.hasText(res.getQuantityString(io.github.excusemi.pulsesquared.R.plurals.battery_range_days, n, n))
            and androidx.compose.ui.test.hasClickAction()).onLast().performScrollTo().performClick()
        composeRule.waitForIdle()
        toTemperature()
    }

    @Test fun temperatureLight() = snap("battery_page_temperature", false, before = ::toTemperature, content = page(warm))
    @Test fun temperatureDark() = snap("battery_page_temperature", true, before = ::toTemperature, content = page(warm))
    @Test @org.robolectric.annotation.Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun temperatureDutchNarrow() =
        snap("battery_page_temperature_nl_360", false, before = ::toTemperature, content = page(warm))
    @Test fun temperatureZoomedLight() = snap("battery_page_temperature_zoomed", false,
        before = { pinch(io.github.excusemi.pulsesquared.ui.battery.BATTERY_TEMPERATURE_TAG)(); toTemperature() }, content = page(warm))
    @Test fun temperatureFahrenheitLight() = snap("battery_page_temperature_f", false, before = ::toTemperature, content = page(warm.copy(fahrenheit = true)))
    @Test fun temperatureWeekLight() = snap("battery_page_temperature_week", false, before = daysChip(7), content = page(warm))
    @Test fun temperatureWeekDark() = snap("battery_page_temperature_week", true, before = daysChip(7), content = page(warm))
    @Test fun temperatureMonthLight() = snap("battery_page_temperature_month", false, before = daysChip(30), content = page(warm))
    @Test fun temperatureMonthDark() = snap("battery_page_temperature_month", true, before = daysChip(30), content = page(warm))
    @Test @org.robolectric.annotation.Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun temperatureMonthDutchNarrow() =
        snap("battery_page_temperature_month_nl_360", false, before = daysChip(30), content = page(warm))
    @Test fun temperatureSinceTodayLight() = snap("battery_page_temperature_since_today", false, before = ::toTemperature, content = page(sinceToday))
    @Test fun temperatureSinceTodayDark() = snap("battery_page_temperature_since_today", true, before = ::toTemperature, content = page(sinceToday))
    @Test fun temperatureSinceTodayWeekLight() = snap("battery_page_temperature_since_today_week", false, before = daysChip(7), content = page(sinceToday))
    @Test fun temperatureSinceTodayMonthLight() = snap("battery_page_temperature_since_today_month", false, before = daysChip(30), content = page(sinceToday))
}
