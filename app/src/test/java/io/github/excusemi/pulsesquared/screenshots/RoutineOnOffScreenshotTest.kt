package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import io.github.excusemi.pulsesquared.providers.core.Binding
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.providers.ui.ActionChoice
import io.github.excusemi.pulsesquared.providers.ui.BindingContent
import io.github.excusemi.pulsesquared.providers.ui.BindingRow
import io.github.excusemi.pulsesquared.providers.ui.BindingUi
import io.github.excusemi.pulsesquared.providers.ui.RoutineListHost
import io.github.excusemi.pulsesquared.providers.ui.BindingsUi
import io.github.excusemi.pulsesquared.providers.ui.WhileRow
import io.github.excusemi.pulsesquared.providers.ui.routineSwitchTag
import io.github.excusemi.pulsesquared.routines.SettingValue
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.ui.routines.WhileRoutineContent
import io.github.excusemi.pulsesquared.ui.routines.WhileRoutineUi
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** My routines with a switch per routine (one on, two off), and a routine's page that is off: its switch on top, all else kept. */
class RoutineOnOffScreenshotTest : ScreenshotTest() {
    private val dark = Rule(listOf(Condition.Dark()))
    private val light = WhileRoutine("w1", "Watch light", listOf("auto_light", "light_duration"), ValueRules(listOf(
        ValueRule(mapOf("auto_light" to "on", "light_duration" to "long"), dark),
    ), mapOf("auto_light" to "off", "light_duration" to SettingValue.LEAVE)), on = true)
    private val hourly = WhileRoutine("w2", "Hourly signal", listOf("hourly_signal"), ValueRules(listOf(
        ValueRule(mapOf("hourly_signal" to "off"), Rule(listOf(Condition.Asleep()))),
    ), mapOf("hourly_signal" to "on")), on = false)
    // The step's name in the test's language, as the app's built-in actions give it.
    private val buzzName get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(io.github.excusemi.pulsesquared.R.string.bind_act_buzz)
    private val ui get() = BindingsUi(null, listOf(BindingRow("b1", "Arrived home", listOf(buzzName), on = false)),
        whiles = listOf(WhileRow(light, met = true), WhileRow(hourly)))
    private val list = @Composable { RoutineListHost(ui) }
    private val buzz get() = ActionChoice("app:automations/buzz_watch", buzzName, "Automations", watch = true)
    private val bindingPage = @Composable {
        BindingContent(BindingUi(Binding("b1", Trigger(TriggerKind.HOME_ENTERED), listOf(ActionStep(buzz.key)), on = false),
            "Arrived home", emptyList(), listOf(buzz), emptyList()), onBack = {})
    }
    private val whilePage = @Composable { WhileRoutineContent(WhileRoutineUi(hourly, "w1")) }

    @Test fun listLight() = snap("routines_on_off", false, content = list)
    @Test fun listDark() = snap("routines_on_off", true, content = list)
    @Test @Config(qualifiers = "+nl") fun listDutch() = snap("routines_on_off_nl", false, content = list)
    @Test @Config(qualifiers = "+nl") fun whilePageDutch() = snap("routine_off_page_nl", false, content = whilePage)
    @Test @Config(qualifiers = "+nl") fun bindingPageDutch() = snap("routine_off_binding_nl", false, content = bindingPage)
    @Test fun whilePageLight() = snap("routine_off_page", false, content = whilePage)

    /** The switch on a row turns that routine alone on or off; the row still opens the routine. */
    @Test fun aRowsSwitchTurnsItsRoutineOnOrOff() {
        val switched = mutableListOf<Pair<String, Boolean>>()
        val opened = mutableListOf<String>()
        composeRule.setContent {
            var u by remember { mutableStateOf(ui) }
            RoutineListHost(u, onOpenWhile = { opened += it }, onWhileOn = { id, on ->
                switched += id to on
                u = u.copy(whiles = u.whiles.map { if (it.routine.id == id) it.copy(routine = it.routine.copy(on = on)) else it })
            }, onBindingOn = { id, on -> switched += id to on; u = u.copy(rows = u.rows.map { if (it.id == id) it.copy(on = on) else it }) })
        }
        composeRule.onNodeWithTag(routineSwitchTag("w1")).assertIsOn().performClick()
        composeRule.onNodeWithTag(routineSwitchTag("w1")).assertIsOff()
        composeRule.onNodeWithTag(routineSwitchTag("b1")).assertIsOff().performClick()
        composeRule.onNodeWithTag(routineSwitchTag("b1")).assertIsOn()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.providers.ui.whileRowTag("w2")).performClick()
        assertEquals(listOf("w1" to false, "b1" to true), switched)
        assertEquals(listOf("w2"), opened)
    }
}
