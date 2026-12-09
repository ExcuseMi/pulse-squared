package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Evaluation
import io.github.excusemi.pulsesquared.conditions.ManualHold
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Reason
import io.github.excusemi.pulsesquared.conditions.ReasonKind
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.RuleState
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenContent
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.phoneevents.Place
import java.time.DayOfWeek
import org.junit.Assert.assertEquals
import org.junit.Test

/** The "Automatically" card of a setting a rule switches: off, a preset, a custom rule, the person's change holding (the editor itself: WhenEditorScreenshotTest). */
class WhenScreenshotTest : ScreenshotTest() {
    private val places = listOf(Place(PhonePlaces.HOME_ID, "Home", 0.0, 0.0, 150), Place("area:w", "Office", 0.0, 0.0, 200))
    private val notFree = Condition.FreeDay(Mode.NOT_WHEN)

    private val off = WhenUi(WhenFeature.STEP_REMINDER)
    private val preset = WhenUi(WhenFeature.STEP_REMINDER, WhenChoice(on = true, preset = "not_free_days"), connected = true,
        now = Evaluation(false, Reason(ReasonKind.NOT_MET, listOf(notFree))))
    private val custom = WhenUi(WhenFeature.STEP_REMINDER,
        WhenChoice(on = true, preset = null, custom = Rule(listOf(
            Condition.TimeWindow(9 * 60, 17 * 60), Condition.Days(setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY)),
            Condition.Asleep(Mode.NOT_WHEN), Condition.InArea("area:w"),
        ))),
        connected = false, places = places, sourcesOff = listOf(PhoneSource.SLEEP),
        now = Evaluation(true, Reason(ReasonKind.UNKNOWN, listOf(Condition.Asleep(Mode.NOT_WHEN)))))
    private val held = preset.copy(state = RuleState(value = true, hold = ManualHold(true, false, 0)))

    private fun page(vararg uis: WhenUi) = @androidx.compose.runtime.Composable {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { uis.forEach { WhenContent(it) } }
    }

    @Test fun stepReminderLight() = snap("when_step_reminder", false, content = page(off, preset, held))
    @Test fun stepReminderDark() = snap("when_step_reminder", true, content = page(off, preset, held))
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun stepReminderDutch() = snap("when_step_reminder_nl", false, content = page(off, preset, held))
    @Test fun customLight() = snap("when_custom", false, content = page(custom))
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun customDutch() = snap("when_custom_nl", false, content = page(custom))

    private val hourly = WhenUi(WhenFeature.HOURLY_SIGNAL, WhenChoice(on = true, preset = "not_asleep"), connected = false, waiting = false,
        sourcesOff = listOf(PhoneSource.SLEEP))
    private val hourlyCustom = WhenUi(WhenFeature.HOURLY_SIGNAL, WhenChoice(on = true, preset = null, custom = Rule(listOf(
        Condition.TimeWindow(22 * 60, 7 * 60, Mode.NOT_WHEN), Condition.Dnd(Mode.NOT_WHEN)))), connected = true,
        now = Evaluation(false, Reason(ReasonKind.NOT_MET, listOf(Condition.TimeWindow(22 * 60, 7 * 60, Mode.NOT_WHEN)))))

    @Test fun hourlySignalLight() = snap("when_hourly_signal", false, content = page(hourly, hourlyCustom))
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun hourlySignalDutch() = snap("when_hourly_signal_nl", false, content = page(hourly, hourlyCustom))

    @Test fun theStatusSaysWhy() {
        composeRule.setContent { page(preset)() }
        composeRule.onNodeWithText(str(R.string.when_because, str(R.string.when_now_off), str(R.string.when_c_free_day))).assertExists()
    }

    @Test fun turningOnPicksTheFirstPreset() {
        var got: WhenChoice? = null
        composeRule.setContent { WhenContent(off, onChange = { got = it }) }
        composeRule.onNodeWithText(str(R.string.when_switch_step_reminder)).performClick()
        assertEquals(WhenChoice(on = true, preset = "work_hours"), got)
    }
}
