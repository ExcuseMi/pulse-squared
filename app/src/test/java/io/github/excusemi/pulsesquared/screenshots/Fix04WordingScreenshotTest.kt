package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.autolight.AutoLightControls
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Evaluation
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Pick
import io.github.excusemi.pulsesquared.conditions.Reason
import io.github.excusemi.pulsesquared.conditions.ReasonKind
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenContent
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.providers.core.ActionRef
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import io.github.excusemi.pulsesquared.providers.core.Binding
import io.github.excusemi.pulsesquared.providers.core.BindingRun
import io.github.excusemi.pulsesquared.providers.core.Layer
import io.github.excusemi.pulsesquared.providers.core.Outcome
import io.github.excusemi.pulsesquared.providers.core.RunEnd
import io.github.excusemi.pulsesquared.providers.core.StepRecord
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.providers.ui.ActionChoice
import io.github.excusemi.pulsesquared.providers.ui.BindingContent
import io.github.excusemi.pulsesquared.providers.ui.BindingRow
import io.github.excusemi.pulsesquared.providers.ui.BindingUi
import io.github.excusemi.pulsesquared.providers.ui.BindingsUi
import io.github.excusemi.pulsesquared.providers.ui.RoutineListHost
import io.github.excusemi.pulsesquared.providers.ui.WhileRow
import io.github.excusemi.pulsesquared.routines.LightRoutine
import io.github.excusemi.pulsesquared.routines.SettingChoices
import io.github.excusemi.pulsesquared.routines.SettingValue
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.ui.activity.ActivityContent
import io.github.excusemi.pulsesquared.ui.activity.ActivityEntry
import io.github.excusemi.pulsesquared.ui.routines.WhileRoutineContent
import io.github.excusemi.pulsesquared.ui.routines.WhileRoutineUi
import io.github.excusemi.pulsesquared.ui.routines.whileCaseTag
import java.time.LocalDateTime
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import org.junit.Test
import org.robolectric.annotation.Config

/** #4: a routine's page with its conditions, the conditions page, Activity, and the Watch light routine, at 360 dp. Made-up data. */
@Config(qualifiers = "w360dp-h1200dp-420dpi")
class Fix04WordingScreenshotTest : ScreenshotTest() {
    private val prefix = "after"
    private val t0 = 1_776_166_800_000L // 14 April 2026, 13:40
    private val res get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
    private val buzz: ActionChoice by lazy {
        val p = AutomationsProvider.provider(AutomationsProvider.ResWords(res))
        ActionChoice.of(ActionRef(p, p.actions.first { it.id == AutomationsProvider.BUZZ }))
    }
    private val rain = Trigger(TriggerKind.FACT_TRUE, "js:weather/rain_within_15")
    private val notAsleep = Rule(listOf(Condition.Asleep(Mode.NOT_WHEN)))
    private val snapshot = ConditionsSnapshot(LocalDateTime.of(2026, 4, 14, 13, 40), asleep = false, driving = false, areas = emptySet(), dnd = false, worn = true)
    private val whenUi = WhenUi(WhenFeature.BINDING, WhenChoice(on = true, preset = null, custom = notAsleep), connected = true, snapshot = snapshot,
        now = Evaluation(true, Reason(ReasonKind.MET, notAsleep.conditions)))
    private fun name() = str(R.string.when_f_rain, str(R.string.when_v_minutes, 15))
    private fun lead() = io.github.excusemi.pulsesquared.providers.builtin.automations.BindingWords.sentence(res, rain, factName = { name() })

    private val routinePage = page(gone = false)
    private fun page(gone: Boolean) = @Composable {
        val facts = if (gone) emptyList() else listOf(io.github.excusemi.pulsesquared.providers.builtin.automations.FactChoice(rain.param, name(), "Weather"))
        BindingContent(BindingUi(Binding("b1", rain, listOf(ActionStep(buzz.key, emptyMap()))), name(), emptyList(), listOf(buzz), listOf(buzz), facts = facts,
            lastRun = BindingRun(t0, name(), "W1", RunEnd.RAN, "all 1 done", listOf(StepRecord(buzz.key, buzz.name, true, "done")))), onBack = {}) {
            WhenContent(whenUi, lead = lead())
        }
    }
    private val conditionsPage = @Composable {
        io.github.excusemi.pulsesquared.ui.design.SwScreen(str(R.string.when_only), onBack = {}) { io.github.excusemi.pulsesquared.conditions.WhenEditor(whenUi, lead = lead()) }
    }
    private fun activity() = listOf(
        ActivityEntry.Ran("b1", name(), BindingRun(t0, name(), "W1", RunEnd.RAN, "", listOf(StepRecord(buzz.key, buzz.name, true, "done")))),
        ActivityEntry.Ran("b1", name(), BindingRun(t0 - 3_600_000, name(), "W1", RunEnd.WHEN)),
        ActivityEntry.Delivery("app:calendar/personal", "Personal", Outcome(t0 - 7_200_000, "W1", Layer.WAITING, "")),
        ActivityEntry.Delivery("app:calendar/personal", "Personal", Outcome(t0 - 9_000_000, "W1", Layer.WHEN, "")),
    )

    private val controls = AutoLightControls.of(TestCaps.H5600_PLAIN)!!
    private val light = WhileRoutine(WhileRoutine.LIGHT, "Watch light", LightRoutine.sets(controls), ValueRules(listOf(
        ValueRule(mapOf("auto_light" to "off", "light_duration" to "short"), Rule(listOf(Condition.Asleep()))),
        ValueRule(mapOf("auto_light" to "on", "light_duration" to "long"), Rule(listOf(Condition.Dark()))),
    ), mapOf("auto_light" to "off", "light_duration" to SettingValue.LEAVE)), on = true)
    private val lightList = @Composable {
        RoutineListHost(BindingsUi(rows = listOf(BindingRow("b1", name(), listOf(buzz.name))),
            whiles = listOf(WhileRow(light, met = true, now = Pick(light.cases.rules[0].value, 0, listOf(Condition.Asleep()))))))
    }
    private val lightPage = @Composable {
        WhileRoutineContent(WhileRoutineUi(light, "w1", now = Pick(light.cases.rules[0].value, 0, listOf(Condition.Asleep())), choices = SettingChoices.of(TestCaps.H5600_PLAIN)))
    }

    /** The case's own page (a dialog over the routine): the whole screen. */
    private fun lightCase(name: String) {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) { androidx.compose.material3.Surface { lightPage() } } }
        composeRule.onNodeWithTag(whileCaseTag(0)).performClick()
        composeRule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_light.png")
    }

    @Test fun routineEnglish() = snap("${prefix}_routine_en_360", false, content = routinePage)
    @Test @Config(qualifiers = "nl-w360dp-h1200dp-420dpi") fun routineDutch() = snap("${prefix}_routine_nl_360", false, content = routinePage)
    /** The top card names the condition ("Rain within 15 min starts"), never its key; a condition gone says so. */
    @Test @Config(qualifiers = "nl-w360dp-h1200dp-420dpi") fun routineGoneDutch() {
        snap("${prefix}_routine_gone_nl_360", false, content = page(gone = true))
        composeRule.onNodeWithText(rain.param, substring = true).assertDoesNotExist()
        composeRule.onAllNodesWithText(str(R.string.when_f_gone_short)).assertCountEquals(2)
    }
    @Test fun routineNamesTheCondition() {
        snap("${prefix}_routine_named_en_360", false, content = routinePage)
        composeRule.onNodeWithText(rain.param, substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.bind_t_fact_true_of, name())).assertExists()
    }
    @Test fun conditionsEnglish() = snap("${prefix}_conditions_en_360", false, content = conditionsPage)
    @Test @Config(qualifiers = "nl-w360dp-h1200dp-420dpi") fun conditionsDutch() =
        snap("${prefix}_conditions_nl_360", false, content = conditionsPage)
    @Test fun activityEnglish() = snap("${prefix}_activity_en_360", false) { ActivityContent(activity()) }
    @Test @Config(qualifiers = "nl-w360dp-h1200dp-420dpi") fun activityDutch() = snap("${prefix}_activity_nl_360", false) { ActivityContent(activity()) }
    @Test fun lightListEnglish() = snap("${prefix}_light_list_en_360", false, content = lightList)
    @Test @Config(qualifiers = "nl-w360dp-h1200dp-420dpi") fun lightListDutch() = snap("${prefix}_light_list_nl_360", false, content = lightList)
    @Test fun lightCaseEnglish() = lightCase("${prefix}_light_case_en_360")
    @Test @Config(qualifiers = "nl-w360dp-h1200dp-420dpi") fun lightCaseDutch() =
        lightCase("${prefix}_light_case_nl_360")
    /** The light routine page: case titles in short words ("Je slaapt", "Nacht"), not sentences. */
    @Test @Config(qualifiers = "nl-w360dp-h1200dp-420dpi") fun lightPageDutch() {
        snap("${prefix}_light_page_nl_360", false, content = lightPage)
        composeRule.onNodeWithText("Nacht").assertExists()
    }
}
