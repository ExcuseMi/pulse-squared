package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionPicker
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ConditionCall
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.ui.routine.ArgPath
import io.github.excusemi.pulsesquared.ui.routine.ROUTINES_NEW_TAG
import io.github.excusemi.pulsesquared.ui.routine.ROUTINE_ADD_CONDITION_TAG
import io.github.excusemi.pulsesquared.ui.routine.RoutineFixtures
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageContent
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageUi
import io.github.excusemi.pulsesquared.ui.routine.routineChipTag
import io.github.excusemi.pulsesquared.ui.routines.RoutinesContent
import io.github.excusemi.pulsesquared.ui.routines.RoutinesUi
import io.github.excusemi.pulsesquared.ui.routines.WHILE_ADD_CASE_TAG
import io.github.excusemi.pulsesquared.ui.routines.WhileRoutineContent
import io.github.excusemi.pulsesquared.ui.routines.WhileRoutineUi
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The routine editors after the usability review, in Dutch: the trigger picker, the event condition picker (and a
 * search for "weekend"), the While condition picker, an event routine with conditions, a While routine's new rule and
 * a sheet where several are ticked.
 */
@Config(qualifiers = "+nl")
class RoutineEditorUxScreenshotTest : ScreenshotTest() {
    private val f = RoutineFixtures

    /** [content] with sheets and dialogs, after tapping [tap] in turn and typing [type] into the tag given. */
    private fun screen(name: String, vararg tap: String, type: Pair<String, String>? = null, content: @Composable () -> Unit) {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) {
            androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize()) { content() } } }
        composeRule.waitForIdle()
        tap.forEach { t ->
            val node = composeRule.onNodeWithTag(t, useUnmergedTree = true)
            runCatching { node.performScrollTo() }
            node.performClick()
            composeRule.waitForIdle()
        }
        type?.let { (tag, text) ->
            composeRule.onNodeWithTag(tag).performTextInput(text)
            // A focused text field blinks for ever: the clock moves by hand.
            composeRule.mainClock.autoAdvance = false
            repeat(10) { composeRule.mainClock.advanceTimeBy(100); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }
        }
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_light_nl.png")
    }

    private val withConditions get() = f.calendar.copy(conditions = listOf(
        ConditionCall(Call(B.ASLEEP), not = true),
        ConditionCall(Call(B.DARK), not = true),
        ConditionCall(Call(B.DAYS_C, mapOf(B.DAYS to Arg.Ids(B.DAY_IDS.take(5))))),
        ConditionCall(Call(B.AT, mapOf(B.PLACES to Arg.Refs(listOf(f.home))))),
    ))

    private fun page(r: io.github.excusemi.pulsesquared.routine.model.Routine) = @Composable {
        var routine by androidx.compose.runtime.remember { mutableStateOf(r) }
        val env = f.env()
        RoutinePageContent(RoutinePageUi(routine, RoutineHealth.of(routine, env.catalog, env.refs)), env, onChange = { routine = it })
    }

    private val list = @Composable { RoutinesContent(RoutinesUi(), rows = f.rows(System.currentTimeMillis()), env = f.env) }

    @Test fun triggerPicker() = screen("ux1218_trigger_picker", ROUTINES_NEW_TAG, content = list)

    @Test fun eventConditionPicker() = screen("ux1218_event_condition_picker", ROUTINE_ADD_CONDITION_TAG, content = page(f.calendar.copy(conditions = emptyList())))

    @Test fun eventConditionPickerWeekend() = screen("ux1218_event_condition_picker_weekend", ROUTINE_ADD_CONDITION_TAG,
        type = "routine-conditions-search" to "weekend", content = page(f.calendar.copy(conditions = emptyList())))

    @Test fun whileConditionPicker() = snap("ux1218_while_condition_picker_nl", false) {
        ConditionPicker(WhenUi(WhenFeature.ROUTINE, WhenChoice(on = true), connected = true), Rule(emptyList()))
    }

    @Test fun eventRoutinePage() = snap("ux1218_event_routine_page_nl", false, before = {
        composeRule.onNodeWithTag(ROUTINE_ADD_CONDITION_TAG).performScrollTo(); Unit
    }, content = page(withConditions))

    private val light = WhileRoutine("w1", "Horlogelicht", listOf("auto_light"), ValueRules(listOf(
        ValueRule(mapOf("auto_light" to "off"), Rule(listOf(Condition.Asleep()))),
    ), mapOf("auto_light" to "on")), on = true)

    @Test fun whileNewRule() = screen("ux1218_while_new_rule", WHILE_ADD_CASE_TAG, content = @Composable {
        var r by androidx.compose.runtime.remember { mutableStateOf(light) }
        WhileRoutineContent(WhileRoutineUi(r), onChange = { r = it })
    })

    @Test fun multiSelect() = screen("ux1218_multi_select", routineChipTag(ArgPath(Part.Condition(2), B.DAYS)), content = page(withConditions))
}
