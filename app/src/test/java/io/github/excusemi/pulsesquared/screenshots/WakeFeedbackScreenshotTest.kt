package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.platform.LocalContext
import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import io.github.excusemi.pulsesquared.ui.alarms.AlarmsUi
import io.github.excusemi.pulsesquared.ui.alarms.WakeAlarmEditor
import io.github.excusemi.pulsesquared.ui.alarms.movedText
import io.github.excusemi.pulsesquared.ui.alarms.staysText
import io.github.excusemi.pulsesquared.ui.design.SwFrame
import io.github.excusemi.pulsesquared.ui.settings.HolidayCardContent
import io.github.excusemi.pulsesquared.wakeup.NextWakeChange
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * 04:31 on Friday 18 Dec, the alarm 08:00 on workdays and 10:00 on days off: the sheet after its days-off time went to
 * 11:00 (the next morning stays, the note says today is no day off), the same in the holiday, and the holiday card
 * after it was ended.
 */
@Config(qualifiers = "w360dp-h1800dp-420dpi")
class WakeFeedbackScreenshotTest : ScreenshotTest() {
    private val zone = java.time.ZoneId.of("Europe/Brussels")
    private val friday = LocalDate.of(2026, 12, 18)
    private fun at(d: LocalDate, h: Int) = d.atTime(h, 0).atZone(zone)
    private val alarm = WakeAlarm("wake-1", "Opstaan", time = LocalTime.of(8, 0), days = WakeAlarm.WORK_DAYS, free = FreeRule(Mode.OTHER, 11 * 60))
    private val holiday = Holiday(LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 21))

    private fun workDay(name: String) = snap(name, false) {
        val text = staysText(LocalContext.current, NextWakeChange.Stays(at(friday, 8), friday.plusDays(1), LocalTime.of(11, 0)), true)
        SwFrame { WakeAlarmEditor(alarm, false, AlarmsUi(listOf(alarm), free = FreeDays(), today = friday, now = friday.atTime(4, 31)), at(friday, 8), {}, notice = text) }
    }

    private fun inHoliday(name: String) = snap(name, false) {
        SwFrame { WakeAlarmEditor(alarm, false, AlarmsUi(listOf(alarm), free = FreeDays(holiday = holiday), today = friday, now = friday.atTime(4, 31)), at(friday, 11), {}) }
    }

    private fun ended(name: String) = snap(name, false) {
        val text = movedText(LocalContext.current, listOf(NextWakeChange.AlarmMove(alarm, at(friday, 10), at(friday, 8))), true)
        SwFrame { HolidayCardContent(null, friday, text) {} }
    }

    @Test fun workDayEn() = workDay("wakefeedback_workday")
    @Test @Config(qualifiers = "+nl") fun workDayNl() = workDay("wakefeedback_workday_nl")
    @Test fun holidayEn() = inHoliday("wakefeedback_holiday")
    @Test @Config(qualifiers = "+nl") fun holidayNl() = inHoliday("wakefeedback_holiday_nl")
    @Test fun endedEn() = ended("wakefeedback_ended")
    @Test @Config(qualifiers = "+nl") fun endedNl() = ended("wakefeedback_ended_nl")
}
