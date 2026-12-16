package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.ui.settings.SETTINGS_CALENDARS_TAG
import io.github.excusemi.pulsesquared.ui.settings.SettingsContent
import io.github.excusemi.pulsesquared.ui.settings.SettingsLinks
import io.github.excusemi.pulsesquared.ui.settings.SettingsUi
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** Calendars in App settings, with Places, Connections and Plugins: one tap to the calendar links and phone calendars. */
class CalendarsEntryScreenshotTest : ScreenshotTest() {
    private var opened = 0
    private val settings = @androidx.compose.runtime.Composable { SettingsContent(SettingsUi(), links = SettingsLinks(calendars = { opened++ })) }
    private val toRow = { composeRule.onNodeWithTag(SETTINGS_CALENDARS_TAG).performScrollTo(); Unit }

    @Test fun settingsLight() = snap("settings_calendars_entry", false, before = toRow, content = settings)
    @Test @Config(qualifiers = "+nl") fun settingsDutchLight() = snap("settings_calendars_entry_nl", false, before = toRow, content = settings)

    @Test fun theRowOpensCalendars() {
        composeRule.setContent { settings() }
        composeRule.onNodeWithTag(SETTINGS_CALENDARS_TAG).performScrollTo().performClick()
        assertEquals(1, opened)
    }
}
