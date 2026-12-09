package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.autoface.AutoFaceSettings
import io.github.excusemi.pulsesquared.autoface.FaceRules
import io.github.excusemi.pulsesquared.autolight.AutoLightControls
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.providers.builtin.automations.BindingWords
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.providers.ui.BindingRow
import io.github.excusemi.pulsesquared.providers.ui.RoutineListHost
import io.github.excusemi.pulsesquared.providers.ui.BindingsUi
import io.github.excusemi.pulsesquared.providers.ui.WhileRow
import io.github.excusemi.pulsesquared.routines.FaceRoutine
import io.github.excusemi.pulsesquared.routines.LightRoutine
import io.github.excusemi.pulsesquared.routines.RoutineIcons
import io.github.excusemi.pulsesquared.routines.SubjectRoutines
import io.github.excusemi.pulsesquared.routines.SubjectRoutines.Template
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.suggestions.Need
import io.github.excusemi.pulsesquared.suggestions.Suggestion
import io.github.excusemi.pulsesquared.suggestions.SuggestionRow
import io.github.excusemi.pulsesquared.ui.routines.NewRoutineContent
import io.github.excusemi.pulsesquared.ui.routines.RoutinesContent
import io.github.excusemi.pulsesquared.ui.routines.RoutinesUi
import io.github.excusemi.pulsesquared.ui.routines.SUGGESTIONS_MORE_TAG
import io.github.excusemi.pulsesquared.ui.routines.SuggestionsContent
import io.github.excusemi.pulsesquared.ui.routines.SuggestionsUi
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * My routines with an icon per routine (what a While routine sets, what starts a When routine) and "Off" after the name
 * of one that is off; the Routines tab's first three ideas with "More ideas"; the New routine page with them.
 */
class RoutineIconsScreenshotTest : ScreenshotTest() {
    private fun context() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun words(t: Trigger) = BindingWords.of(context().resources, t)

    private val myRoutines = @Composable {
        val light = WhileRoutine(WhileRoutine.LIGHT, str(R.string.wr_light_name), LightRoutine.sets(AutoLightControls.of(TestCaps.H5600_PLAIN)!!), ValueRules(listOf(
            ValueRule(mapOf("auto_light" to "off", "light_duration" to "short"), Rule(listOf(Condition.Asleep()))),
            ValueRule(mapOf("auto_light" to "on", "light_duration" to "long"), Rule(listOf(Condition.Dark(offsetMin = 15)))),
        ), mapOf("auto_light" to "off", "light_duration" to "short")), on = true)
        val face = io.github.excusemi.pulsesquared.routines.RoutineFixtures.faceRoutine(str(R.string.wr_face_name))
        val sound = SubjectRoutines.apply(Template.SOUND_QUIET_ASLEEP, emptyList(), emptyMap(), str(R.string.wr_sound_name)).routine.copy(on = false)
        val step = SubjectRoutines.apply(Template.STEP_WORK_HOURS, emptyList(), emptyMap(), str(R.string.wr_step_name)).routine
        val triggers = listOf(
            Trigger(TriggerKind.HOME_ENTERED) to listOf(str(R.string.bind_act_buzz)),
            Trigger(TriggerKind.FACT_TRUE, "js:weather/rain_within_15") to listOf(str(R.string.bind_act_buzz)),
            Trigger(TriggerKind.FELL_ASLEEP) to listOf(str(R.string.bind_act_message)),
            Trigger(TriggerKind.PROVIDER, "plugin:home_assistant/doorbell") to listOf(str(R.string.bind_act_message)),
        )
        // The button's line says what a press does now, as the app's summary does; never its name again.
        RoutineListHost(BindingsUi(str(R.string.button_press_more, str(R.string.button_ring_short), 2), triggers.mapIndexed { i, (t, actions) ->
            // A plugin's trigger is named by the plugin ("Doorbell"); without plugins here, its name is given.
            BindingRow("b$i", when (t.kind) {
                TriggerKind.PROVIDER -> "Doorbell"
                TriggerKind.FACT_TRUE -> "Rain within 15 min: yes"
                else -> words(t)
            }, actions, on = i != 2, icon = RoutineIcons.ofTrigger(t))
        }, whiles = listOf(WhileRow(light, met = true), WhileRow(face), WhileRow(sound), WhileRow(step))))
    }

    private val all = listOf(Suggestion.FIND_PHONE, Suggestion.BATTERY_LOW, Suggestion.QUIET_DND, Suggestion.LIGHT_USEFUL,
        Suggestion.LOW_TIDE_WALK, Suggestion.HOURLY_OFF_ASLEEP, Suggestion.STEP_WORK_HOURS, Suggestion.HR_NIGHT)
        .map { SuggestionRow(it, if (it == Suggestion.HOURLY_OFF_ASLEEP) listOf(Need.SLEEP) else emptyList()) }
    // Little set up yet: the ideas on the tab, three and More.
    private val tab = @Composable { RoutinesContent(RoutinesUi(model = "GBX-H5600", watchName = "CASIO GBX-H5600", button = true), suggestions = { SuggestionsContent(SuggestionsUi(all), it) }) }
    private val toMore = { composeRule.onNodeWithTag(SUGGESTIONS_MORE_TAG).performScrollTo(); Unit }
    private val page = @Composable { NewRoutineContent(SuggestionsUi(all)) }

    @Test fun myRoutinesLight() = snap("routine_icons_list", false, content = myRoutines)
    @Test fun myRoutinesDark() = snap("routine_icons_list", true, content = myRoutines)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun myRoutinesDutchNarrow() = snap("routine_icons_list_nl_360", false, content = myRoutines)
    @Test fun ideasLight() = snap("routine_ideas_tab", false, before = toMore, content = tab)
    @Test fun ideasDark() = snap("routine_ideas_tab", true, before = toMore, content = tab)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun ideasDutchNarrow() = snap("routine_ideas_tab_nl_360", false, before = toMore, content = tab)
    @Test fun pageLight() = snap("routine_ideas_page", false, content = page)
    @Test fun pageDark() = snap("routine_ideas_page", true, content = page)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun pageDutchNarrow() = snap("routine_ideas_page_nl_360", false, content = page)
}
