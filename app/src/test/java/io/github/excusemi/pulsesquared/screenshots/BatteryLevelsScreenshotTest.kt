package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import io.github.excusemi.pulsesquared.ui.battery.BatteryGlyph
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.battery.BatteryHistoryStore
import io.github.excusemi.pulsesquared.battery.BatteryReading
import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.battery.WatchCharging
import io.github.excusemi.pulsesquared.catalog.FamilyBattery
import io.github.excusemi.pulsesquared.ui.battery.BatteryContent
import io.github.excusemi.pulsesquared.ui.battery.BatteryPageUi
import io.github.excusemi.pulsesquared.ui.devices.WatchChip
import io.github.excusemi.pulsesquared.session.WatchStatus
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Test
import org.robolectric.annotation.Config

/** A GBX-H5600 (solar and cable, 7 steps): the Battery page and the top bar chip, as the app builds them from readings. */
class BatteryLevelsScreenshotTest : ScreenshotTest() {
    private val day = BatteryHistoryStore.DAY_MS
    // 2026-11-27 12:00 UTC.
    private val now = 1_795_780_800_000L
    private fun r(daysAgo: Double, p: Int) = BatteryReading(now - (daysAgo * day).toLong(), p)
    private val name = "CASIO GBX-H5600"
    private val family = FamilyBattery(listOf("usb", "solar"), 17)

    /** Down a step every day or two, back up to HIGH about every ten days. */
    private val all = run {
        val rs = mutableListOf<BatteryReading>()
        var p = 100
        var d = 95.0
        while (d >= 0.2) {
            rs += r(d, p)
            p -= 17
            if (p < 33) { rs += r(d - 0.6, 33); d -= 0.7; p = 100; rs += r(d, p) }
            d -= 1.6
        }
        rs.filter { it.atMs <= now }.sortedBy { it.atMs }
    }

    private fun battery(rs: List<BatteryReading>) = WatchBattery.of("w", rs, family, now, WatchCharging.of(name, family), steps = true)!!

    private val page = run {
        val rs = all.filter { it.atMs > now - 30 * day }
        BatteryPageUi(battery(rs), rs, now, days = io.github.excusemi.pulsesquared.battery.BatteryRollup.build(all, ZoneOffset.UTC).days)
    }

    private fun pageOf(all: List<BatteryReading>) = all.filter { it.atMs > now - 30 * day }.let { rs ->
        BatteryPageUi(battery(rs), rs, now, notify = false, days = io.github.excusemi.pulsesquared.battery.BatteryRollup.build(all, ZoneOffset.UTC).days)
    }

    /** From High down to 1 bar in 26 days, then away (Low is never read) until a charge: all three colours. */
    private val discharge = pageOf(listOf(r(28.0, 100), r(23.0, 83), r(18.0, 67), r(13.0, 50), r(8.0, 33), r(5.0, 33), r(2.0, 83), r(0.2, 83)))
    /** Down to 1 bar, where it still is. */
    private val oneBar = pageOf(listOf(r(28.0, 100), r(23.0, 83), r(17.0, 67), r(9.0, 50), r(1.2, 33), r(0.2, 33)))
    /** A week only, never under 4 bars. */
    private val charged = pageOf(listOf(r(6.8, 100), r(5.0, 100), r(4.0, 83), r(2.0, 100), r(0.2, 100)))

    /** Two weeks in the light: a step down and back up. */
    private val light = pageOf(listOf(r(14.0, 83), r(9.0, 67), r(8.0, 83), r(4.0, 67), r(3.0, 83), r(0.2, 83)))
    /** At 2 bars: the glyph and the line in the battery's own amber. */
    private val twoBars = pageOf(listOf(r(20.0, 83), r(13.0, 67), r(8.0, 50), r(0.2, 50)))

    private fun chip(n: Int): () -> Unit = {
        composeRule.onNode(androidx.compose.ui.test.hasText(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
            .getQuantityString(io.github.excusemi.pulsesquared.R.plurals.battery_range_days, n, n)) and androidx.compose.ui.test.hasClickAction()).performClick()
        composeRule.waitForIdle()
    }

    @Test fun dischargeLight() = snap("battery_discharge", false) { BatteryContent(discharge, zone = ZoneOffset.UTC) }
    @Test fun dischargeDark() = snap("battery_discharge", true) { BatteryContent(discharge, zone = ZoneOffset.UTC) }
    @Test fun lightKeptLight() = snap("battery_kept_by_light", false) { BatteryContent(light, zone = ZoneOffset.UTC) }
    @Test fun twoBarsLight() = snap("battery_two_bars", false) { BatteryContent(twoBars, zone = ZoneOffset.UTC) }
    @Test fun twoBarsDark() = snap("battery_two_bars", true) { BatteryContent(twoBars, zone = ZoneOffset.UTC) }
    @Test fun oneBarLight() = snap("battery_one_bar", false) { BatteryContent(oneBar, zone = ZoneOffset.UTC) }
    @Test fun chargedLight() = snap("battery_charged_week", false) { BatteryContent(charged, zone = ZoneOffset.UTC) }
    @Test fun chargedDark() = snap("battery_charged_week", true) { BatteryContent(charged, zone = ZoneOffset.UTC) }
    @Test fun ninetyDaysLight() = snap("battery_levels_90", false, before = chip(90)) { BatteryContent(page, zone = ZoneOffset.UTC) }
    @Test fun ninetyDaysDark() = snap("battery_levels_90", true, before = chip(90)) { BatteryContent(page, zone = ZoneOffset.UTC) }
    @Test fun yearLight() = snap("battery_levels_365", false, before = chip(365)) { BatteryContent(page, zone = ZoneOffset.UTC) }
    @Test @Config(qualifiers = "de-w360dp-h740dp-420dpi", fontScale = 1.3f) fun dischargeGermanLargeText() =
        snap("battery_discharge_de_360_font130", false) { BatteryContent(discharge, zone = ZoneOffset.UTC) }

    /** The Watch tab of a watch that dropped off at 1 bar and stays away. */
    private fun droppedOff() {
        val down = LocalDate.now().atTime(0, 1).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        io.github.excusemi.pulsesquared.session.LinkOutages.showForTest(listOf(io.github.excusemi.pulsesquared.session.Outage(down)))
    }
    private fun away() = @androidx.compose.runtime.Composable {
        io.github.excusemi.pulsesquared.ui.device.DeviceContent(io.github.excusemi.pulsesquared.ui.device.DeviceUi(name, 33, false, batteryNow = battery(listOf(r(0.1, 33)))),
            io.github.excusemi.pulsesquared.ui.device.DeviceLinks())
    }
    @org.junit.After fun noOutages() = io.github.excusemi.pulsesquared.session.LinkOutages.showForTest(emptyList())
    @Test fun awayLight() { droppedOff(); snap("battery_watch_away", false, content = away()) }
    @Test fun awayDark() { droppedOff(); snap("battery_watch_away", true, content = away()) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun awayDutchNarrow() { droppedOff(); snap("battery_watch_away_nl_360", false, content = away()) }
    /** The card on Today at 1 bar. */
    @Test fun todayOneBarLight() = snap("battery_today_one_bar", false) { io.github.excusemi.pulsesquared.ui.battery.LowBatteryCard(battery(listOf(r(0.1, 33)))) {} }

    private fun chips() = @androidx.compose.runtime.Composable {
        Column(Modifier.padding(16.dp)) {
            listOf(100, 83, 50, 33, 17).forEach { p ->
                WatchChip(WatchStatus.CONNECTED, onClick = {}, battery = battery(listOf(r(0.1, p))), today = LocalDate.of(2026, 11, 27))
            }
        }
    }

    /** The glyph at each H5600 step (High .. Low, Charging) and a cell watch's fill, at the chip's 22 dp and the page's 40 dp. */
    private fun glyphs() = @androidx.compose.runtime.Composable {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(22.dp, 40.dp).forEach { w ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    (6 downTo 0).forEach { s -> BatteryGlyph(Math.round(s * 100f / 6), true, width = w) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf(90, 60, 25, 10).forEach { p -> BatteryGlyph(p, false, width = w) }
                }
            }
        }
    }

    /** The Watch tab's watch card: the glyph alone, no level word. */
    private fun watchCard() = @androidx.compose.runtime.Composable {
        io.github.excusemi.pulsesquared.ui.device.DeviceContent(io.github.excusemi.pulsesquared.ui.device.DeviceUi(name, 50, true, batteryNow = battery(listOf(r(0.1, 50)))),
            io.github.excusemi.pulsesquared.ui.device.DeviceLinks())
    }

    /** The Watches list: two H5600s by their glyph, a cell watch in percent. */
    private fun watchesList() = @androidx.compose.runtime.Composable {
        val a = "AA:00:00:00:00:01"; val b = "AA:00:00:00:00:02"; val c = "AA:00:00:00:00:03"
        io.github.excusemi.pulsesquared.ui.devices.DevicesContent(io.github.excusemi.pulsesquared.ui.devices.DevicesUi(
            devices = listOf(
                io.github.excusemi.pulsesquared.ui.devices.DeviceItem("GBX-H5600", a, isLastUsed = true, modelName = name),
                io.github.excusemi.pulsesquared.ui.devices.DeviceItem("DW-H5600", b, isLastUsed = false, modelName = "CASIO DW-H5600"),
                io.github.excusemi.pulsesquared.ui.devices.DeviceItem("GMW-B5000", c, isLastUsed = false, modelName = "CASIO GMW-B5000"),
            ),
            summaries = mapOf(a to io.github.excusemi.pulsesquared.ui.devices.WatchSummary(battery = 100), b to io.github.excusemi.pulsesquared.ui.devices.WatchSummary(battery = 33),
                c to io.github.excusemi.pulsesquared.ui.devices.WatchSummary(battery = 61)),
            nowMs = now,
        ), io.github.excusemi.pulsesquared.ui.devices.DevicesActions())
    }

    @Test @Config(qualifiers = "+nl") fun watchCardDutch() = snap("battery_icon_watch_card_nl", false, content = watchCard())
    @Test @Config(qualifiers = "+nl") fun watchCardDutchDark() = snap("battery_icon_watch_card_nl", true, content = watchCard())
    @Test @Config(qualifiers = "+nl") fun watchesListDutch() = snap("battery_icon_watches_nl", false, content = watchesList())
    @Test @Config(qualifiers = "+nl") fun watchesListDutchDark() = snap("battery_icon_watches_nl", true, content = watchesList())

    @Test fun glyphsLight() = snap("battery_glyphs", false, content = glyphs())
    @Test fun glyphsDark() = snap("battery_glyphs", true, content = glyphs())
    @Test @Config(qualifiers = "+nl") fun pageDutchDark() = snap("battery_levels_page_nl", true) { BatteryContent(page, zone = ZoneOffset.UTC) }
    @Test @Config(qualifiers = "+nl") fun chipDutchDark() = snap("battery_levels_chip_nl", true, content = chips())
    @Test fun pageLight() = snap("battery_levels_page", false) { BatteryContent(page, zone = ZoneOffset.UTC) }
    @Test @Config(qualifiers = "+nl") fun pageDutch() = snap("battery_levels_page_nl", false) { BatteryContent(page, zone = ZoneOffset.UTC) }
    @Test fun chipLight() = snap("battery_levels_chip", false, content = chips())
    @Test @Config(qualifiers = "+nl") fun chipDutch() = snap("battery_levels_chip_nl", false, content = chips())
}
