package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.notifications.Holiday
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The alarm chip beside Today's title: the next alarm's time or "Off", the whole line for a screen reader; a tap opens the alarms. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "nl-w412dp-h915dp-420dpi")
class AlarmLineTest {
    @get:Rule val compose = createComposeRule()
    // Saturday 28 Nov 2026; the next alarm Tuesday 1 Dec at 08:00.
    private val today = LocalDate.of(2026, 11, 28)
    private val tue = LocalDate.of(2026, 12, 1).atTime(8, 0).atZone(ZoneOffset.UTC)

    @Test fun theNextAlarmAndATapOpensTheAlarms() {
        var opened = 0
        compose.setContent { TodayContent(TodayUi(), today = today, alarm = TodayAlarm(tue, today = today), onOpenAlarms = { opened++ }) }
        compose.onNodeWithTag("today-alarm").assertContentDescriptionEquals("Wekker di 08:00")
        compose.onNodeWithTag("today-alarm").performClick()
        assertEquals(1, opened)
    }

    @Test fun duringAHolidayItsEndAndTheNextAlarm() {
        compose.setContent { AlarmChip(TodayAlarm(tue, Holiday(today.minusDays(3), LocalDate.of(2026, 11, 30)), today), {}) }
        compose.onNodeWithTag("today-alarm").assertContentDescriptionEquals("Vakantie tot en met ma 30 nov, volgende wekker di 08:00")
    }

    @Test fun noAlarmSaysOff() {
        compose.setContent { AlarmChip(TodayAlarm(null, today = today), {}) }
        compose.onNodeWithText("Uit", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("today-alarm").assertContentDescriptionEquals("Geen wekker")
    }

    @Test fun compactIsOnlyTheIcon() {
        compose.setContent { AlarmChip(TodayAlarm(tue, today = today), {}, compact = true) }
        compose.onNodeWithTag("today-alarm-text", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("today-alarm").assertContentDescriptionEquals("Wekker di 08:00")
    }
}
