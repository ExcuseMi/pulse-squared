package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import java.time.LocalDate
import org.junit.Test

/** Holiday mode: the line on the Device tab. */
class HolidayScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 11, 27)
    private val device = DeviceUi("CASIO GBX-H5600", 83, true, holiday = Holiday(today, LocalDate.of(2026, 11, 30)))
    @Test fun deviceLight() = snap("holiday_device", false) { DeviceContent(device, DeviceLinks()) }
    @Test fun deviceDark() = snap("holiday_device", true) { DeviceContent(device, DeviceLinks()) }
}
