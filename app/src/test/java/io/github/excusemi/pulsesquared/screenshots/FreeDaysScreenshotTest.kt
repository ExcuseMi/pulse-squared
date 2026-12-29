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

    private val page = @Composable { FreeDaysContent(FreeDaysUi(holiday = holiday, today = today, alarms = 2)) }
    private val plain = @Composable { FreeDaysContent(FreeDaysUi(today = today)) }
    private val settings = @Composable {
        SettingsContent(SettingsUi(pluginSummary = "2 on"), freeDays = { FreeDaysRow(WeekendWindow(), true, holiday, today) {} }, links = io.github.excusemi.pulsesquared.ui.settings.SettingsLinks(calendars = {}))
    }

    @Test fun pageLightAndDark() = snapBoth("free_days", content = page)
    @Test fun plainLightAndDark() = snapBoth("free_days_none", content = plain)
    @Test fun settingsLightAndDark() = snapBoth("free_days_settings", content = settings)
}
