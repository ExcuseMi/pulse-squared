package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionPicker
import io.github.excusemi.pulsesquared.conditions.ConditionSheet
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenEditor
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.notifications.AppFilter
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ConditionCall
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.ui.alarms.AlarmsUi
import io.github.excusemi.pulsesquared.ui.alarms.OneOffList
import io.github.excusemi.pulsesquared.ui.alarms.WakeAlarmEditor
import io.github.excusemi.pulsesquared.ui.design.SwFrame
import io.github.excusemi.pulsesquared.ui.routine.AppFilterContent
import io.github.excusemi.pulsesquared.ui.routine.ROUTINE_ADD_CONDITION_TAG
import io.github.excusemi.pulsesquared.ui.routine.RoutineFixtures
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageContent
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageUi
import io.github.excusemi.pulsesquared.wakeup.FirstAppointment
import io.github.excusemi.pulsesquared.wakeup.OneOff
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import java.time.LocalDate
import java.time.LocalTime
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** Settings that say what they do: silent notification types, the weekend of a day off, one-off days, the "never before" limit. */
class SettingsSaySoScreenshotTest : ScreenshotTest() {
    private val f = RoutineFixtures
    private val today = LocalDate.of(2026, 11, 27)
    private val work = WakeAlarm("w", "Work", time = LocalTime.of(7, 0), appointment = FirstAppointment(45))
    private val gym = WakeAlarm("g", "Gym", on = false, time = LocalTime.of(6, 0))
    private val days = listOf(OneOff(LocalDate.of(2026, 12, 4), "w", null), OneOff(LocalDate.of(2026, 12, 7), "g", LocalTime.of(5, 30)), OneOff(LocalDate.of(2026, 12, 8), null, LocalTime.of(8, 0)))
    private val ui = AlarmsUi(listOf(work, gym), oneOffs = days, today = today)

    private fun screen(name: String, dark: Boolean, vararg tap: () -> Unit, content: @Composable () -> Unit) {
        composeRule.setContent { ThemedFrame(dark, content) }
        tap.forEach { it(); composeRule.waitForIdle() }
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/say_${name}_${if (dark) "dark_nl" else "light"}.png")
    }

    private fun tag(t: String): () -> Unit = { composeRule.onNodeWithTag(t).let { runCatching { it.performScrollTo() }; it.performClick() }; Unit }

    private val filter = @Composable {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { AppFilterContent(AppFilter(off = listOf("promo")), f.appNames.copy(silent = setOf("sync"),
            types = f.appNames.types!! + ("sync" to "Sync"))) {} }
    }
    private fun toNote() { composeRule.onNodeWithText(str(R.string.pnf_silent_note)).performScrollTo() }
    @Test fun filterLight() { screen("filter", false, ::toNote, content = filter); composeRule.onNodeWithText(str(R.string.pnf_type_silent)).assertExists() }
    @Test @Config(qualifiers = "+nl") fun filterDark() = screen("filter", true, ::toNote, content = filter)

    private val routine = @Composable {
        val r = f.calendar.copy(conditions = listOf(ConditionCall(Call(B.FREE_DAY), not = true)))
        RoutinePageContent(RoutinePageUi(r, RoutineHealth.of(r, f.env.catalog, f.env.refs)), f.env())
    }
    private val adding = @Composable {
        val r = f.calendar.copy(conditions = emptyList())
        RoutinePageContent(RoutinePageUi(r, RoutineHealth.of(r, f.env.catalog, f.env.refs)), f.env())
    }
    private val free = Condition.FreeDay(Mode.NOT_WHEN)
    private val whenUi = WhenUi(WhenFeature.ROUTINE, WhenChoice(on = true, custom = Rule(listOf(free))), connected = true)
    private val editor = @Composable { Column { WhenEditor(whenUi, showNow = false); ConditionSheet(whenUi, free) } }
    private val picker = @Composable { ConditionPicker(whenUi, Rule(emptyList())) }
    @Test fun routineLight() = screen("routine_weekend", false, content = routine)
    @Test @Config(qualifiers = "+nl") fun routineDark() = screen("routine_weekend", true, content = routine)
    @Test fun routinePickLight() = screen("routine_pick", false, tag(ROUTINE_ADD_CONDITION_TAG), content = adding)
    @Test @Config(qualifiers = "+nl") fun routinePickDark() = screen("routine_pick", true, tag(ROUTINE_ADD_CONDITION_TAG), content = adding)
    @Test fun whileLight() = screen("while_weekend", false, content = editor)
    @Test @Config(qualifiers = "+nl") fun whileDark() = screen("while_weekend", true, content = editor)
    @Test fun whilePickLight() = screen("while_pick", false, content = picker)
    @Test @Config(qualifiers = "+nl") fun whilePickDark() = screen("while_pick", true, content = picker)

    private val list = @Composable { SwFrame { OneOffList(ui, {}) } }
    @Test fun oneOffsLight() = screen("oneoffs", false, content = list)
    @Test @Config(qualifiers = "+nl") fun oneOffsDark() = screen("oneoffs", true, content = list)
    @Test fun oneOffDayLight() = screen("oneoff_day", false, tag("setting:Mon, Dec 7"), content = list)
    @Test @Config(qualifiers = "+nl") fun oneOffDayDark() = screen("oneoff_day", true, { composeRule.onNodeWithText("05:30").performClick(); Unit }, content = list)

    /** "Add a day" (the coming morning, as offered) asks which alarm: the one that is off says so. */
    private fun pickDate() {
        val d = org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.DatePickerDialog
        d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    }
    private fun add() { composeRule.onNodeWithText(str(R.string.wakeup_once_add)).performClick() }
    @Test fun oneOffPickLight() = screen("oneoff_pick", false, ::add, ::pickDate, content = list)
    @Test @Config(qualifiers = "+nl") fun oneOffPickDark() = screen("oneoff_pick", true, ::add, ::pickDate, content = list)

    private val sheet = @Composable { SwFrame { WakeAlarmEditor(work, false, ui, null, {}) } }
    @Test fun limitLight() {
        screen("never_before", false, content = sheet)
        composeRule.onNodeWithText("Wakes you 45 min before your first appointment every day, but never before 6:00 AM (7:00 AM on a day without one).").assertExists()
    }
    @Test @Config(qualifiers = "+nl") fun limitDark() = screen("never_before", true, content = sheet)
    @Test fun withoutALimitNothingIsSaidOfIt() {
        composeRule.setContent { ThemedFrame(false) { WakeAlarmEditor(work.copy(appointment = FirstAppointment(45, earliest = null)), false, ui, null, {}) } }
        composeRule.onNodeWithText("Wakes you 45 min before your first appointment every day (7:00 AM on a day without one).").assertExists()
    }

    /** The preset, not the chips: only a tap on Every day turns the days off on. */
    @Test fun everyDayPickedTurnsDaysOffOn() {
        val start = gym.copy(days = WakeAlarm.WORK_DAYS, free = io.github.excusemi.pulsesquared.smartalarm.FreeRule(io.github.excusemi.pulsesquared.smartalarm.Mode.OFF))
        var a by androidx.compose.runtime.mutableStateOf(start)
        composeRule.setContent { ThemedFrame(false) { WakeAlarmEditor(a, false, ui, null, { a = it }) } }
        assertEquals("shown: nothing changes", start, a)
        tag("setting:" + str(R.string.wakealarm_days))()
        composeRule.onNodeWithText("Every day").performClick()
        composeRule.waitForIdle()
        assertEquals(start.withPreset(WakeAlarm.EVERY_DAY), a)
        assertEquals(io.github.excusemi.pulsesquared.smartalarm.Mode.SAME, a.free.mode)
    }

    /** The same seven days ticked one by one leave the days off as they are. */
    @Test fun everyDayTickedLeavesDaysOffAlone() {
        val off = io.github.excusemi.pulsesquared.smartalarm.FreeRule(io.github.excusemi.pulsesquared.smartalarm.Mode.OFF)
        var a by androidx.compose.runtime.mutableStateOf(gym.copy(days = WakeAlarm.WORK_DAYS, free = off))
        composeRule.setContent { ThemedFrame(false) { WakeAlarmEditor(a, false, ui, null, { a = it }) } }
        tag("setting:" + str(R.string.wakealarm_days))()
        composeRule.onNodeWithText(str(R.string.wakealarm_days_choose)).performClick()
        listOf("Sat", "Sun").forEach { composeRule.onNodeWithText(it).performClick(); composeRule.waitForIdle() }
        assertEquals(WakeAlarm.EVERY_DAY to off, a.days to a.free)
    }

    private val same = @Composable {
        val r = f.calendar.copy(conditions = listOf(ConditionCall(Call(B.WINDOW, listOf(B.FROM, B.TO).associateWith { io.github.excusemi.pulsesquared.routine.model.Arg.Scalar("08:00") }))))
        RoutinePageContent(RoutinePageUi(r, RoutineHealth.of(r, f.env.catalog, f.env.refs)), f.env())
    }
    @Test fun sameTimesLight() = screen("same_times", false, content = same)
    @Test @Config(qualifiers = "+nl") fun sameTimesDark() = screen("same_times", true, content = same)

    private val workout = @Composable {
        io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutActivityContent(io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutActivityUi(activity = 1,
            run = org.avmedia.gshockapi.io.RunMeasurementCodec.Setting(true, true, true, 1000, 3),
            alerts = org.avmedia.gshockapi.io.TrainingAlertCodec.Setting(60, 30, 1, 1, 1, 255, 50, 0, 100, timeRepeat = 3)), {}, io.mockk.mockk(relaxed = true))
    }
    @Test fun workoutLight() = screen("workout", false, content = workout)
    @Test @Config(qualifiers = "+nl") fun workoutDark() = screen("workout", true, content = workout)
}
