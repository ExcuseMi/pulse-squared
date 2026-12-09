package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import io.github.excusemi.pulsesquared.MainTopActions
import io.github.excusemi.pulsesquared.battery.BatteryLife
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.catalog.FamilyBattery
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.ui.design.LocalTopStatus
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.devices.WatchChip
import io.github.excusemi.pulsesquared.ui.health.HealthState
import io.github.excusemi.pulsesquared.ui.sleep.SleepContent
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Test
import org.robolectric.annotation.Config

/** The watch battery: the top bar on Today, Sleep and Device at normal, low and red levels, the red card on Today, the Device card. */
class WatchBatteryScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 11, 24)
    private val seen = today.atTime(9, 40).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val days = (0 until 14).map { b ->
        DayRow(today.minusDays(b.toLong()).toString(), steps = 4000 + (b * 1373) % 7000, distanceM = 4700, kcal = 312, activeMin = 48, hrRest = 52 + b % 6, hrMin = 47, hrMax = 120 + (b * 7) % 40)
    }
    private val nights = (1 until 8).map { b ->
        val d = today.minusDays(b.toLong() - 1)
        val start = d.minusDays(1).atTime(23, 10)
        NightRow(d.toString(), score = 70 + b, fellAsleep = start.toString(), wokeUp = start.plusMinutes(450).toString(),
            totalMin = 445, deepMin = 95, lightMin = 285, remMin = 65, awakeMin = 5, hr = 54, breathing = 14.2f)
    }
    private val todayUi = TodayModel.of(HealthState(), 83, nights, null, days, today.atTime(15, 0))
    private val actions: @Composable RowScope.() -> Unit = { MainTopActions {} }

    private val normal = BatteryNow("w", 83, seen, BatteryLife.Days(12))
    private val amber = BatteryNow("w", 25, seen, BatteryLife.Days(9))
    private val red = BatteryNow("w", 12, seen, BatteryLife.Days(3))
    private val charging = BatteryNow("w", 50, seen, BatteryLife.Charging)
    private val overAWeek = BatteryNow("w", 83, seen, BatteryLife.MoreThanAWeek)
    private val solar = BatteryNow("w", 17, seen, null, FamilyBattery(listOf("solar"), 17))

    @Composable private fun Tab(status: WatchStatus, b: BatteryNow, content: @Composable () -> Unit) =
        CompositionLocalProvider(LocalTopStatus provides { WatchChip(status, onClick = {}, battery = b, seenAtMs = seen, today = today) }, content = content)

    private fun todayOf(status: WatchStatus, b: BatteryNow): @Composable () -> Unit = { Tab(status, b) { TodayContent(todayUi, today = today, actions = actions, battery = b) } }
    private fun deviceOf(status: WatchStatus, b: BatteryNow): @Composable () -> Unit = {
        Tab(status, b) { DeviceContent(DeviceUi("CASIO GBX-H5600", b.percent, status == WatchStatus.CONNECTED, batteryNow = b), DeviceLinks(), actions = actions) }
    }

    @Test fun todayNormalLight() = snap("battery_today_normal", false, content = todayOf(WatchStatus.CONNECTED, normal))
    @Test fun todayNormalDark() = snap("battery_today_normal", true, content = todayOf(WatchStatus.CONNECTED, normal))
    @Test fun todayRedLight() = snap("battery_today_red", false, content = todayOf(WatchStatus.NOT_CONNECTED, red))
    @Test fun todayRedDark() = snap("battery_today_red", true, content = todayOf(WatchStatus.NOT_CONNECTED, red))
    @Test fun todaySolarLight() = snap("battery_today_solar", false, content = todayOf(WatchStatus.CONNECTED, solar))
    @Test fun todaySolarDark() = snap("battery_today_solar", true, content = todayOf(WatchStatus.CONNECTED, solar))
    @Test fun sleepAmberLight() = snap("battery_sleep_amber", false) { Tab(WatchStatus.WAITING, amber) { SleepContent(nights, today, actions) } }
    @Test fun sleepAmberDark() = snap("battery_sleep_amber", true) { Tab(WatchStatus.WAITING, amber) { SleepContent(nights, today, actions) } }
    @Test fun deviceNormalLight() = snap("battery_device_normal", false, content = deviceOf(WatchStatus.CONNECTED, normal))
    @Test fun deviceNormalDark() = snap("battery_device_normal", true, content = deviceOf(WatchStatus.CONNECTED, normal))
    @Test fun deviceChargingLight() = snap("battery_device_charging", false, content = deviceOf(WatchStatus.CONNECTED, charging))
    @Test fun deviceChargingDark() = snap("battery_device_charging", true, content = deviceOf(WatchStatus.CONNECTED, charging))
    @Test fun deviceOverAWeekLight() = snap("battery_device_over_a_week", false, content = deviceOf(WatchStatus.CONNECTED, overAWeek))
    @Test fun deviceOverAWeekDark() = snap("battery_device_over_a_week", true, content = deviceOf(WatchStatus.CONNECTED, overAWeek))
    @Test fun deviceRedLight() = snap("battery_device_red", false, content = deviceOf(WatchStatus.NOT_CONNECTED, red))
    @Test fun deviceRedDark() = snap("battery_device_red", true, content = deviceOf(WatchStatus.NOT_CONNECTED, red))

    /** The smallest phone at a large font size: the top bar and the red card still fit. */
    @Test @Config(qualifiers = "w360dp-h740dp-420dpi", fontScale = 1.3f)
    fun todayRedSmallLight() = snap("battery_today_red_small", false, content = todayOf(WatchStatus.NOT_CONNECTED, red))
}
