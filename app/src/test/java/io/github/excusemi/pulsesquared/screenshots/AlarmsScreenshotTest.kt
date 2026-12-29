package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.notifications.WeekendWindow
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import io.github.excusemi.pulsesquared.ui.alarms.AlarmsContent
import io.github.excusemi.pulsesquared.ui.alarms.AlarmsUi
import io.github.excusemi.pulsesquared.ui.alarms.CalendarChoice
import io.github.excusemi.pulsesquared.ui.alarms.OneOffList
import io.github.excusemi.pulsesquared.ui.alarms.WakeAlarmEditor
import io.github.excusemi.pulsesquared.ui.alarms.WATCH_ALARMS_TAG
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.onChildAt
import io.github.excusemi.pulsesquared.ui.alarms.WatchAlarmsUi
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.design.SaveState
import io.github.excusemi.pulsesquared.ui.design.SwFrame
import io.github.excusemi.pulsesquared.wakeup.FirstAppointment
import io.github.excusemi.pulsesquared.wakeup.OneOff
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakeLevel
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import org.avmedia.gshockapi.model.Alarm
import io.github.excusemi.pulsesquared.wakeup.MorningWhat.*
import org.junit.Test

/** The Alarms page: wake-up alarms, the edit sheet, the exceptions; and at the end the alarms stored on the watch. */
class AlarmsScreenshotTest : ScreenshotTest() {
    private val zone = java.time.ZoneId.of("Europe/Brussels")
    private val today = LocalDate.of(2026, 11, 27)
    private fun at(s: String) = ZonedDateTime.of(java.time.LocalDateTime.parse(s), zone)
    private val work = WakeAlarm("wake-1", "Work", time = LocalTime.of(7, 0), days = WakeAlarm.WORK_DAYS, free = FreeRule(Mode.OFF),
        holiday = FreeRule(Mode.OTHER, 9 * 60), level = WakeLevel.WATCH_THEN_PHONE, heavy = true, awakeCheck = true)
    private val appt = WakeAlarm("wake-2", time = LocalTime.of(8, 0), days = WakeAlarm.WORK_DAYS,
        appointment = FirstAppointment(60, setOf("phone:1")), free = FreeRule(Mode.OFF), window = 45)
    private val weekend = WakeAlarm("wake-3", "Weekend", on = false, time = LocalTime.of(9, 0), days = WakeAlarm.WEEKEND)
    private val ui = AlarmsUi(listOf(work, appt, weekend), mapOf("wake-1" to at("2026-11-30T07:00"), "wake-2" to at("2026-11-30T07:15")),
        listOf(OneOff(LocalDate.of(2026, 12, 4), "wake-1", null), OneOff(LocalDate.of(2026, 12, 8), null, LocalTime.of(6, 0))),
        FreeDays(WeekendWindow(), Holiday(LocalDate.of(2026, 12, 21), LocalDate.of(2027, 1, 3))), today,
        calendars = listOf(CalendarChoice("phone:1", "Work"), CalendarChoice("phone:2", "Family")),
        last = "Up at 6:52 AM (alarm 6:45 AM)", week = io.github.excusemi.pulsesquared.wakeup.WakeWeek(4, 4, 6))

    private val list = @Composable { AlarmsContent(ui) }
    private val failed = @Composable { AlarmsContent(ui.copy(failed = true)) }
    private val empty = @Composable { AlarmsContent(AlarmsUi(today = today)) }
    private val sheet = @Composable { SwFrame { WakeAlarmEditor(work, false, ui, at("2026-11-30T07:00"), {}) } }
    private val sheetAppt = @Composable { SwFrame { WakeAlarmEditor(appt, false, ui, at("2026-11-30T07:15"), {}) } }
    private val sheetWatch = @Composable { SwFrame { WakeAlarmEditor(work.copy(level = WakeLevel.WATCH, heavy = false), false, ui, at("2026-11-30T07:00"), {}) } }
    private val ask = @Composable { io.github.excusemi.pulsesquared.wakeup.AwakeAskContent("07:26", now = java.time.ZonedDateTime.parse("2026-11-30T07:24:00+01:00[Europe/Amsterdam]")) }
    private val oneOffs = @Composable { SwFrame { OneOffList(ui, {}) } }

    private val watchAlarms = listOf(
        Alarm(6, 45, true, name = "Work"), Alarm(8, 0, false, false), Alarm(12, 30, false, false), Alarm(7, 3, true, false),
    )
    private fun smart(on: Boolean) = CategoryUi(SettingsCatalog.ALARMS,
        SaverState(shown = mapOf("smart_alarm" to on, "smart_alarm_time" to "07:00", "smart_alarm_window_min" to 30, "smart_alarm_snooze" to true)),
        TestCaps.H5600_PLAIN, connected = true)
    // The Alarms page ends in one row to the alarms stored on the watch; they have their own page.
    private val side = @Composable { AlarmsContent(ui, watch = { io.github.excusemi.pulsesquared.ui.alarms.WatchAlarmsRow(managed = true, io.github.excusemi.pulsesquared.ui.alarms.WatchSlotsCount.of(watchAlarms, true, 3)) {} }) }
    private val sideFailed = @Composable { AlarmsContent(ui.copy(alarms = listOf(weekend)), watch = { io.github.excusemi.pulsesquared.ui.alarms.WatchAlarmsRow(managed = false) {} }) }
    private val watchPage = @Composable {
        io.github.excusemi.pulsesquared.ui.alarms.WatchAlarmsPageContent(WatchAlarmsUi(watchAlarms, save = SaveState.Saved, smart = smart(true), managed = true, backupSlot = 3))
    }
    private val watchPageFailed = @Composable {
        io.github.excusemi.pulsesquared.ui.alarms.WatchAlarmsPageContent(WatchAlarmsUi(watchAlarms, error = "The alarms were not sent. Connect the watch and try again.", smart = smart(false)))
    }
    private fun step(at: String, what: io.github.excusemi.pulsesquared.wakeup.MorningWhat, n: Int = 0) =
        io.github.excusemi.pulsesquared.wakeup.MorningStep(at("2026-11-$at").toInstant(), what, n)
    private val mornings = listOf(
        io.github.excusemi.pulsesquared.wakeup.Morning(at("2026-11-27T08:00").toInstant(), listOf(step("27T08:00", BUZZED), step("27T08:05", PHONE_RANG),
            step("27T08:06", SUM_INSTEAD), step("27T08:12", TURNED_OFF), step("27T08:12", NO_SIGN))),
        io.github.excusemi.pulsesquared.wakeup.Morning(at("2026-11-26T07:00").toInstant(), listOf(step("26T06:41", WOKE_IN_WINDOW), step("26T06:41", UP))),
        io.github.excusemi.pulsesquared.wakeup.Morning(at("2026-11-25T07:00").toInstant(), listOf(step("24T22:10", NOT_WRITTEN), step("25T07:00", RANG),
            step("25T07:01", SNOOZED), step("25T07:10", RANG_AGAIN), step("25T07:12", PROOF_STEPS, 20), step("25T07:12", UP))),
        io.github.excusemi.pulsesquared.wakeup.Morning(at("2026-11-22T09:00").toInstant(), listOf(step("22T09:00", SKIPPED_WEEKEND))),
    )
    private val withMornings = @Composable { io.github.excusemi.pulsesquared.ui.design.SwFrame { io.github.excusemi.pulsesquared.ui.alarms.MorningsSection(mornings, zone) } }
    private val openFirst = { composeRule.onNodeWithTag("morning:${mornings.first().alarm.toEpochMilli()}").performClick(); Unit }
    private val toBackup = { composeRule.onNodeWithTag("alarm:3").performScrollTo(); Unit }
    private val toWatch = { composeRule.onNodeWithTag(WATCH_ALARMS_TAG).performScrollTo(); Unit }

    @Test fun listLight() = snap("wakealarms", false, content = list)
    @Test fun listDark() = snap("wakealarms", true, content = list)
    @Test fun failedLight() = snap("wakealarms_failed", false, content = failed)
    @Test fun emptyLight() = snap("wakealarms_empty", false, content = empty)
    @Test fun sheetLight() = snap("wakealarm_sheet", false, content = sheet)
    @Test fun sheetDark() = snap("wakealarm_sheet", true, content = sheet)
    @Test fun sheetWatchLight() = snap("wakealarm_sheet_watch", false, before = { composeRule.onNodeWithText("Awake check").performScrollTo(); Unit }, content = sheetWatch)
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun sheetDutch() = snap("wakealarm_sheet_nl", false,
        before = { composeRule.onNodeWithText("Wakker-check").performScrollTo(); Unit }, content = sheet)
    /** A new alarm: kept only by its Save, Cancel next to it. */
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun sheetNewDutch() = snap("wakealarm_sheet_new_nl", false) {
        SwFrame { WakeAlarmEditor(WakeAlarm("wake-4", days = WakeAlarm.WORK_DAYS, free = FreeRule(Mode.OFF)), true, ui, at("2026-11-30T07:00"), {}) }
    }
    /** "Also when you're already up" in its closed group, off by default. */
    private fun openNameGroup() { composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.alarms.WAKEALARM_GROUP_UP_TAG).performScrollTo().performClick() }
    @Test fun sheetAlsoWhenUpLight() = snap("wakealarm_sheet_also_when_up", false,
        before = { openNameGroup(); composeRule.onNodeWithText("Also when you're already up").performScrollTo(); Unit }, content = sheetWatch)
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun sheetAlsoWhenUpDutch() = snap("wakealarm_sheet_also_when_up_nl", false,
        before = { openNameGroup(); composeRule.onNodeWithText("Ook als je al op bent").performScrollTo(); Unit }, content = sheetWatch)
    @Test fun askLight() = snap("wakeup_awake_ask", false, content = ask)
    @Test fun askDark() = snap("wakeup_awake_ask", true, content = ask)
    @Test fun sheetApptLight() = snap("wakealarm_sheet_appointment", false, content = sheetAppt)
    @Test fun oneOffsLight() = snap("wakealarm_oneoffs", false, content = oneOffs)
    @Test fun morningsLight() = snap("wakealarm_mornings", false, before = openFirst, content = withMornings)
    @Test fun morningsDark() = snap("wakealarm_mornings", true, content = withMornings)
    @Test fun sideLight() = snap("alarms", false, before = toWatch, content = side)
    @Test fun sideDark() = snap("alarms", true, before = toWatch, content = side)
    @Test fun hrStepsLight() = snap("wakealarms_hr_steps", false) { AlarmsContent(ui.copy(hrSensor = io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode.WORKOUTS)) }
    @Test fun hrOffLight() = snap("wakealarms_hr_off", false) { AlarmsContent(ui.copy(hrSensor = io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode.OFF)) }
    @Test fun hrAlwaysDark() = snap("wakealarms_hr_always", true) { AlarmsContent(ui.copy(hrSensor = io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode.ALWAYS)) }
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun hrStepsDutch() = snap("wakealarms_hr_steps_nl", false) { AlarmsContent(ui.copy(hrSensor = io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode.WORKOUTS)) }
    @Test fun sideFailedLight() = snap("alarms_smart_off_failed", false, before = toWatch, content = sideFailed)
    @Test fun watchPageLight() = snap("watch_alarms_page", false, content = watchPage)
    @Test fun watchPageDark() = snap("watch_alarms_page", true, content = watchPage)
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun watchPageDutch() = snap("watch_alarms_page_nl", false, content = watchPage)
    @Test fun watchPageFailedLight() = snap("watch_alarms_page_failed", false, content = watchPageFailed)
    // A narrow phone in both languages: the Alarms page's line about the watch's own alarms, and their page.
    @Test @org.robolectric.annotation.Config(qualifiers = "w360dp-h740dp-420dpi") fun sideNarrow() = snap("alarms_en_360", false, before = toWatch, content = side)
    @Test @org.robolectric.annotation.Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun sideDutchNarrow() = snap("alarms_nl_360", false, before = toWatch,
        // A wake-up alarm's own line, longer than 360 dp in Dutch: not this row's, left for its own fix.
        allowCut = setOf("Horloge, dan telefoon · Volgende: Ma 07:00"), content = side)
    @Test @org.robolectric.annotation.Config(qualifiers = "w360dp-h740dp-420dpi") fun watchPageNarrow() = snap("watch_alarms_page_en_360", false, before = toBackup, content = watchPage)
    @Test @org.robolectric.annotation.Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun watchPageDutchNarrow() = snap("watch_alarms_page_nl_360", false, before = toBackup, content = watchPage)

    // The page's top: the watch's own alarms right under the wake-up alarms, above their history; One-off by that name.
    @Test @org.robolectric.annotation.Config(qualifiers = "w360dp-h900dp-420dpi") fun fix53Top() = snap("fix53_alarms_top", false, content = side)
    @Test @org.robolectric.annotation.Config(qualifiers = "nl-w360dp-h900dp-420dpi") fun fix53TopDutch() = snap("fix53_alarms_top_nl", false,
        allowCut = setOf("Horloge, dan telefoon · Volgende: Ma 07:00"), content = side)

    /** The watch's own alarms come right after the wake-up alarms, before the history line. */
    @Test fun theWatchRowIsRightUnderTheWakeUpAlarms() {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) { androidx.compose.material3.Surface { side() } } }
        val alarms = composeRule.onNodeWithTag("wakealarms").fetchSemanticsNode().boundsInRoot
        val watch = composeRule.onNodeWithTag(WATCH_ALARMS_TAG).fetchSemanticsNode().boundsInRoot
        val history = composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.alarms.HISTORY_TAG).fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(watch.top >= alarms.bottom && watch.bottom <= history.top)
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.wakeup_once_title)).assertExists()
    }

    /** "Before the appointment" reads as one duration in the row, the dialog's value and its picks ("1 h", "1 h 30 min"). */
    @Test fun beforeTheAppointmentIsOneDurationText() {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) { androidx.compose.material3.Surface {
            SwFrame { WakeAlarmEditor(appt, false, ui, at("2026-11-30T07:15"), {}) } } } }
        org.junit.Assert.assertTrue(composeRule.onAllNodesWithText("1 h", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        composeRule.onNodeWithTag("setting:" + str(io.github.excusemi.pulsesquared.R.string.wakealarm_before))
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.design.MinutesTags.VALUE + 60).assertTextEquals("1 h")
        composeRule.onNodeWithText("1 h 30 min", useUnmergedTree = true).assertExists()
        org.junit.Assert.assertTrue(composeRule.onAllNodesWithText("60 min", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    /** "Before the appointment": any minutes; the quick picks replace the one value, Other types it. */
    @Test fun beforeTheAppointmentTakesMinutes() {
        var changed: WakeAlarm? = null
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) { androidx.compose.material3.Surface {
            SwFrame { WakeAlarmEditor(appt, false, ui, at("2026-11-30T07:15"), { changed = it }) } } } }
        composeRule.onNodeWithTag("setting:" + str(io.github.excusemi.pulsesquared.R.string.wakealarm_before))
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.design.MinutesTags.OTHER, useUnmergedTree = true).assertExists()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/wakealarm_before_dialog_light.png")
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.design.MinutesTags.QUICK + 30, useUnmergedTree = true).onChildAt(0)
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.ok)).performClick()
        org.junit.Assert.assertEquals(30, changed?.appointment?.before)
    }
}
