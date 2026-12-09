package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.notifications.WeekendWindow
import io.github.excusemi.pulsesquared.ui.settings.FreeDaysContent
import io.github.excusemi.pulsesquared.ui.settings.FreeDaysRow
import io.github.excusemi.pulsesquared.ui.settings.FreeDaysUi
import io.github.excusemi.pulsesquared.ui.settings.SettingsContent
import io.github.excusemi.pulsesquared.ui.settings.SettingsUi
import java.time.LocalDate
import org.junit.Test

/** "Weekends and holidays": the page (a holiday from tomorrow, two wake-up alarms) and its link in Settings. */
class FreeDaysScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 11, 27)
    private val holiday = Holiday(LocalDate.of(2026, 11, 28), LocalDate.of(2026, 11, 30))

    private val page = @Composable { FreeDaysContent(FreeDaysUi(holiday = holiday, today = today, workApps = 2, alarms = 2)) }
    private val plain = @Composable { FreeDaysContent(FreeDaysUi(today = today)) }
    private val settings = @Composable {
        SettingsContent(SettingsUi(pluginSummary = "2 on"), freeDays = { FreeDaysRow(WeekendWindow(), true, holiday, today) {} }, links = io.github.excusemi.pulsesquared.ui.settings.SettingsLinks(calendars = {}))
    }

    @Test fun pageLight() = snap("free_days", false, content = page)
    @Test fun pageDark() = snap("free_days", true, content = page)
    @Test fun plainLight() = snap("free_days_none", false, content = plain)
    @Test fun plainDark() = snap("free_days_none", true, content = plain)
    @Test fun settingsLight() = snap("free_days_settings", false, content = settings)
    @Test fun settingsDark() = snap("free_days_settings", true, content = settings)
}
