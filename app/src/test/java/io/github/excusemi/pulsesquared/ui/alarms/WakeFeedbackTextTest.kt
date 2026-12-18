package io.github.excusemi.pulsesquared.ui.alarms

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.settings.HolidayCardContent
import io.github.excusemi.pulsesquared.ui.settings.HolidayLog
import io.github.excusemi.pulsesquared.wakeup.NextWakeChange
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The words around a holiday ended at 04:31 on a Friday (alarm 08:00, days off 10:00): the next wake-up before and
 * after, a days-off edit that leaves Friday alone, and the note that says whether the coming morning is a day off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class WakeFeedbackTextTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val zone = ZoneId.systemDefault()
    private val friday = LocalDate.of(2026, 12, 18)
    private fun at(d: LocalDate, h: Int) = d.atTime(h, 0).atZone(zone)
    private val alarm = WakeAlarm("wake-1", "Opstaan", time = LocalTime.of(8, 0), days = WakeAlarm.WORK_DAYS, free = FreeRule(Mode.OTHER, 10 * 60))
    private val holiday = Holiday(LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 21))

    private fun editor(free: FreeDays, hour: Int, minute: Int, notice: String? = null) {
        val ui = AlarmsUi(listOf(alarm), free = free, today = friday, now = friday.atTime(hour, minute))
        rule.setContent { PulseSquaredTheme(darkTheme = false) { WakeAlarmEditor(alarm, false, ui, at(friday, 8), {}, notice = notice) } }
        rule.waitForIdle()
    }

    @Test fun movedNamesEachAlarm() {
        // An alarm without a name by its time.
        val gym = WakeAlarm("wake-2", time = LocalTime.of(7, 0))
        assertEquals("Opstaan: next wake-up is now Fri 08:00 (was 10:00).\n07:00: next wake-up is now Mon 07:00 (was Sat 10:00).",
            movedText(rule.activity, listOf(NextWakeChange.AlarmMove(alarm, at(friday, 10), at(friday, 8)),
                NextWakeChange.AlarmMove(gym, at(friday.plusDays(1), 10), at(friday.plusDays(3), 7))), true))
        assertEquals(null, movedText(rule.activity, emptyList(), true))
    }

    @Test fun staysSaysFromWhen() {
        assertEquals("Next wake-up stays Fri 08:00; 11:00 applies from Sat.",
            staysText(rule.activity, NextWakeChange.Stays(at(friday, 8), friday.plusDays(1), LocalTime.of(11, 0)), true))
        assertEquals("Next wake-up stays Fri 08:00; no alarm on days off from Sat.",
            staysText(rule.activity, NextWakeChange.Stays(at(friday, 8), friday.plusDays(1), null), true))
    }

    @Test fun noteAt0431SaysTodayIsAWorkDay() {
        editor(FreeDays(), 4, 31, notice = "Next wake-up stays Fri 08:00; 11:00 applies from Sat.")
        rule.onNodeWithText("Today is not a day off. Next day off: Sat.").assertExists()
        rule.onNodeWithTag(WAKEALARM_NOTICE_TAG).assertExists()
        rule.onNodeWithText("Next wake-up stays Fri 08:00; 11:00 applies from Sat.").assertExists()
    }

    @Test fun noteAfterTheAlarmSaysTomorrow() {
        editor(FreeDays(), 9, 0)
        rule.onNodeWithText("Tomorrow is a day off.").assertExists()
        rule.onNodeWithTag(WAKEALARM_NOTICE_TAG).assertDoesNotExist()
    }

    @Test fun noteInTheHoliday() {
        editor(FreeDays(holiday = holiday), 4, 31)
        rule.onNodeWithText("Holiday until", substring = true).assertExists()
        rule.onNodeWithText("every day is a day off.", substring = true).assertExists()
    }

    @Test fun holidayCardShowsTheMove() {
        rule.setContent { PulseSquaredTheme(darkTheme = false) { HolidayCardContent(null, friday, "Next wake-up is now Fri 08:00 (was 10:00).") {} } }
        rule.onNodeWithText("Next wake-up is now Fri 08:00 (was 10:00).").assertExists()
    }

    @Test fun holidayLogLines() {
        assertEquals("Holiday turned off by hand", HolidayLog.line(null))
        assertEquals("Holiday set by hand: from 2026-12-13 to 2026-12-21", HolidayLog.line(holiday))
        assertEquals("Holiday set by hand: from 2026-12-13, until turned off", HolidayLog.line(holiday.copy(until = null)))
    }
}
