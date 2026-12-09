package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import io.github.excusemi.pulsesquared.MainTopActions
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
import org.junit.Test
import org.robolectric.annotation.Config

/** The top bar of Today, Sleep and Device on a small phone at a large font size, with the status and every action. */
@Config(qualifiers = "w360dp-h740dp-420dpi", fontScale = 1.3f)
class TopBarScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 11, 24)
    private val days = (0 until 14).map { b ->
        DayRow(today.minusDays(b.toLong()).toString(), steps = 4000 + (b * 1373) % 7000, distanceM = 4700, kcal = 312, activeMin = 48, hrRest = 52 + b % 6, hrMin = 47, hrMax = 120 + (b * 7) % 40)
    }
    private val todayUi = TodayModel.of(HealthState(), 83, emptyList(), null, days, today.atTime(15, 0))
    private val nights = (1 until 8).map { b ->
        val d = today.minusDays(b.toLong() - 1)
        val start = d.minusDays(1).atTime(23, 10)
        NightRow(d.toString(), score = 70 + b, fellAsleep = start.toString(), wokeUp = start.plusMinutes(450).toString(),
            totalMin = 445, deepMin = 95, lightMin = 285, remMin = 65, awakeMin = 5, hr = 54, breathing = 14.2f)
    }
    private val actions: @Composable RowScope.() -> Unit = { MainTopActions {} }

    @Composable private fun Tab(status: WatchStatus, content: @Composable () -> Unit) =
        CompositionLocalProvider(LocalTopStatus provides { WatchChip(status, onClick = {}) }, content = content)

    @Test fun todayLight() = snap("topbar_today", false) { Tab(WatchStatus.CONNECTED) { TodayContent(todayUi, today = today, actions = actions) } }
    @Test fun todayDark() = snap("topbar_today", true) { Tab(WatchStatus.CONNECTED) { TodayContent(todayUi, today = today, actions = actions) } }
    @Test fun sleepLight() = snap("topbar_sleep", false) { Tab(WatchStatus.WAITING) { SleepContent(nights, today, actions) } }
    @Test fun sleepDark() = snap("topbar_sleep", true) { Tab(WatchStatus.WAITING) { SleepContent(nights, today, actions) } }
    @Test fun deviceLight() = snap("topbar_device", false) { Tab(WatchStatus.NOT_CONNECTED) { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, false), DeviceLinks(), actions = actions) } }
    @Test fun deviceDark() = snap("topbar_device", true) { Tab(WatchStatus.NOT_CONNECTED) { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, false), DeviceLinks(), actions = actions) } }
    @Test @Config(qualifiers = "+nl") fun deviceDutch() = snap("topbar_device_nl", false) { Tab(WatchStatus.NOT_CONNECTED) { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, false), DeviceLinks(), actions = actions) } }
}
