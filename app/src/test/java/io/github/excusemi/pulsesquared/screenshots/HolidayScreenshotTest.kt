package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.notifications.AppEntry
import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.settings.PhoneNotificationsContent
import io.github.excusemi.pulsesquared.ui.settings.PhoneNotificationsUi
import java.time.LocalDate
import org.junit.Test

/** Holiday mode: the "Weekends and holidays" line on "Apps that notify the watch" (with work apps) and the line on the Device tab. */
class HolidayScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 11, 27)
    private val apps = listOf(
        AppEntry("com.whatsapp", "WhatsApp"), AppEntry("com.microsoft.teams", "Teams"), AppEntry("com.google.android.gm", "Gmail"), AppEntry("com.spotify.music", "Spotify"),
    )
    private val chosen = setOf("com.whatsapp", "com.microsoft.teams", "com.google.android.gm")
    private val ui = PhoneNotificationsUi(true, apps, chosen, quiet = setOf("com.microsoft.teams", "com.google.android.gm"), holiday = Holiday(today, LocalDate.of(2026, 11, 30)), today = today)

    @Composable private fun Page() = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        PhoneNotificationsContent(ui, {}, { _, _ -> })
    }

    @Test fun cardLight() = snap("holiday_card", false) { Page() }
    @Test fun cardDark() = snap("holiday_card", true) { Page() }

    private val device = DeviceUi("CASIO GBX-H5600", 83, true, holiday = Holiday(today, LocalDate.of(2026, 11, 30)))
    @Test fun deviceLight() = snap("holiday_device", false) { DeviceContent(device, DeviceLinks()) }
    @Test fun deviceDark() = snap("holiday_device", true) { DeviceContent(device, DeviceLinks()) }
}
