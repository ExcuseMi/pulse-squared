package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import io.github.excusemi.pulsesquared.ui.battery.BatteryGlyph
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
