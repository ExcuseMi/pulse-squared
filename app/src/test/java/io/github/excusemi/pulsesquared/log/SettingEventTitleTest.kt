package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.Outcome
import io.github.excusemi.pulsesquared.events.OutcomeStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 12-18 04:31:51: a refused wake-up alarm write (0x50) said "Time not set: The watch refused the change." in the App
 * log and Recent, as if the clock was not set. A setting whose title only reads in its section has its own name there.
 */
class SettingEventTitleTest {
    private val refused = Outcome(OutcomeStatus.FAILED, "ERROR", "The watch refused the change. Nothing was changed.")

    @Test fun aRefusedSmartAlarmTimeNamesTheSmartAlarm() {
        assertEquals(
            "Smart alarm time not set: The watch refused the change. Nothing was changed.",
            RecentWords.settingsLine(mapOf("smart_alarm_time" to EventField("08:00")), refused, null),
        )
    }

    @Test fun aWrittenOneToo() {
        assertEquals("Smart alarm time: 08:00", RecentWords.settingsLine(mapOf("smart_alarm_time" to EventField("08:00")), Outcome(OutcomeStatus.OK), null))
        assertEquals("Running time goal", Words.English.settingTitle("monthly_run_hours"))
    }

    @Test fun otherSettingsKeepTheirTitle() {
        assertEquals("Light duration", Words.English.settingTitle("light_duration"))
        assertEquals("Smart alarm", Words.English.settingTitle("smart_alarm"))
    }
}
