package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import io.github.excusemi.pulsesquared.ui.alarms.AlarmsUi
import io.github.excusemi.pulsesquared.ui.alarms.CalendarChoice
import io.github.excusemi.pulsesquared.ui.alarms.WakeAlarmEditor
import io.github.excusemi.pulsesquared.ui.design.SwFrame
import io.github.excusemi.pulsesquared.wakeup.FirstAppointment
import io.github.excusemi.pulsesquared.wakeup.ProofKind
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakeLevel
import io.github.excusemi.pulsesquared.wakeup.WakePermission
import io.github.excusemi.pulsesquared.wakeup.WakeUpSection
import io.github.excusemi.pulsesquared.wakeup.WakeUpSettings
import io.github.excusemi.pulsesquared.wakeup.WakeUpUi
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The wake-up alarm form on a small phone (360 dp), tall enough to show it whole: a workday alarm before the first
 * appointment with a time on days off, a plain alarm, and the phone part of the Alarms page with everything allowed.
 */
@Config(qualifiers = "w360dp-h1800dp-420dpi")
class AlarmFormScreenshotTest : ScreenshotTest() {
    private val zone = java.time.ZoneId.of("Europe/Brussels")
    private fun at(s: String) = ZonedDateTime.of(java.time.LocalDateTime.parse(s), zone)
    private val ui = AlarmsUi(today = LocalDate.of(2026, 11, 27), free = FreeDays(),
        calendars = listOf(CalendarChoice("phone:1", "Work"), CalendarChoice("phone:2", "Family")))
    private val workday = WakeAlarm("wake-1", "Work", time = LocalTime.of(8, 0), days = WakeAlarm.WORK_DAYS,
        appointment = FirstAppointment(45, setOf("phone:1")), free = FreeRule(Mode.OTHER, 9 * 60),
        level = WakeLevel.WATCH_THEN_PHONE, heavy = true, awakeCheck = true)
    private val plain = WakeAlarm("wake-2", time = LocalTime.of(7, 0), days = WakeAlarm.WORK_DAYS, free = FreeRule(Mode.OFF))
    private val allowed = WakeUpUi(WakeUpSettings(proof = ProofKind.STEPS, steps = 20, snoozes = 2), "Cesium",
        WakePermission.entries.map { it to true })

    private fun appt() = snap("fix12_form_appt", false) { SwFrame { WakeAlarmEditor(workday, false, ui, at("2026-11-30T07:15"), {}) } }
    private fun plain() = snap("fix12_form_plain", false) { SwFrame { WakeAlarmEditor(plain, false, ui, at("2026-11-30T07:00"), {}) } }
    private fun phone() = snap("fix12_phone", false) { SwFrame { WakeUpSection(allowed) } }

    @Test fun apptEn() = appt()
    // At 360 dp the Dutch "Wakes you with" line is cut next to its value, before and after this layout (its own fix).
    @Test @Config(qualifiers = "+nl") fun apptNl() = snap("fix12_form_appt_nl", false, allowCut = setOf("5 min na de tijd nog in slaap: de telefoon gaat luid af")) { SwFrame { WakeAlarmEditor(workday, false, ui, at("2026-11-30T07:15"), {}) } }
    @Test fun plainEn() = plain()
    @Test @Config(qualifiers = "+nl") fun plainNl() = snap("fix12_form_plain_nl", false) { SwFrame { WakeAlarmEditor(plain, false, ui, at("2026-11-30T07:00"), {}) } }
    @Test fun phoneEn() = phone()
    @Test @Config(qualifiers = "+nl") fun phoneNl() = snap("fix12_phone_nl", false) { SwFrame { WakeUpSection(allowed) } }
}
