package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.messages.LocalSendTest
import io.github.excusemi.pulsesquared.messages.SendOutcome
import io.github.excusemi.pulsesquared.messages.SendResult
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerChoice
import io.github.excusemi.pulsesquared.providers.core.ActionRef
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import io.github.excusemi.pulsesquared.providers.core.Binding
import io.github.excusemi.pulsesquared.providers.core.BindingRun
import io.github.excusemi.pulsesquared.providers.core.FieldSpec
import io.github.excusemi.pulsesquared.providers.core.RunEnd
import io.github.excusemi.pulsesquared.providers.core.StepRecord
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.providers.ui.ActionChoice
import io.github.excusemi.pulsesquared.providers.ui.BindingContent
import io.github.excusemi.pulsesquared.providers.ui.BindingUi
import io.github.excusemi.pulsesquared.suggestions.Need
import io.github.excusemi.pulsesquared.suggestions.Suggestion
import io.github.excusemi.pulsesquared.suggestions.SuggestionRow
import io.github.excusemi.pulsesquared.suggestions.Suggestions
import io.github.excusemi.pulsesquared.ui.routines.NewRoutineContent
import io.github.excusemi.pulsesquared.ui.routines.LocalSendChoices
import io.github.excusemi.pulsesquared.ui.routines.SuggestionsUi
import io.github.excusemi.pulsesquared.ui.routines.suggestionTag
import org.junit.Test
import org.robolectric.annotation.Config

/** Phone-only routines: the ideas Arrived safely and Home Assistant at bedtime with their picks, and a phone-only routine's page. */
class PhoneOnlyRoutineScreenshotTest : ScreenshotTest() {
    private val places = listOf(Trigger(TriggerKind.HOME_ENTERED), Trigger(TriggerKind.AREA_ENTERED, "Parents"))
    private val ideas = SuggestionsUi(listOf(SuggestionRow(Suggestion.ARRIVED_SAFELY, emptyList()), SuggestionRow(Suggestion.HA_BEDTIME, emptyList()),
        SuggestionRow(Suggestion.LOW_TIDE_WALK, listOf(Need.LOCATION))), places = places)
    private val ways = listOf("sms" to "SMS", "email:a1" to "Email (Work)")
    private val ideasPage = @Composable { CompositionLocalProvider(LocalSendChoices provides { ways }) { NewRoutineContent(ideas) } }
    private val needsPlace = @Composable {
        NewRoutineContent(SuggestionsUi(listOf(SuggestionRow(Suggestion.ARRIVED_SAFELY, listOf(Need.PLACE)), SuggestionRow(Suggestion.HA_BEDTIME, listOf(Need.SLEEP)))))
    }

    private val send: ActionChoice by lazy {
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        val p = AutomationsProvider.provider(AutomationsProvider.ResWords(res), channels = ways)
        ActionChoice.of(ActionRef(p, p.actions.first { it.id == AutomationsProvider.SEND }))
    }
    private val scene = ActionChoice(Suggestions.HA_SCENE, "Turn on a scene", "Home Assistant", listOf(FieldSpec("entity", "Scene (scene.evening)")))
    private val t0 = 1_764_684_000_000L
    private val arrived = @Composable {
        CompositionLocalProvider(LocalSendTest provides { _ -> SendOutcome(SendResult.Sent, 1) }) {
            BindingContent(BindingUi(
                Binding("b1", Trigger(TriggerKind.AREA_ENTERED, "Parents"), listOf(ActionStep(send.key, mapOf("channel" to "sms", "to" to "+32 470 12 34 56",
                    "text" to "Arrived safely.", "location" to "false", "tell_sent" to "false", "tell_failed" to "true")))),
                "Arrived at Parents", listOf(TriggerChoice(Trigger(TriggerKind.AREA_ENTERED), "Arrive at a place")), listOf(send), listOf(send, scene),
                areas = listOf("Parents", "Work"),
                lastRun = BindingRun(t0, "Arrived at Parents", "W1", RunEnd.RAN, "all 1 done", listOf(StepRecord(send.key, send.name, true, "sent to 1 recipient"))),
            ), onBack = {})
        }
    }
    private val bedtime = @Composable {
        BindingContent(BindingUi(
            Binding("b2", Trigger(TriggerKind.FELL_ASLEEP), listOf(ActionStep(scene.key, mapOf("entity" to "scene.night")))),
            "Fell asleep", listOf(TriggerChoice(Trigger(TriggerKind.FELL_ASLEEP), "Fell asleep")), listOf(scene), listOf(send, scene),
        ), onBack = {})
    }

    @Test fun ideasLight() = snap("phone_only_ideas", false, before = { composeRule.onNodeWithTag(suggestionTag(Suggestion.HA_BEDTIME)).performScrollTo(); Unit }, content = ideasPage)
    @Test fun ideasDark() = snap("phone_only_ideas", true, content = ideasPage)
    @Test @Config(qualifiers = "+nl") fun ideasDutch() = snap("phone_only_ideas_nl", false, content = ideasPage)
    @Test fun ideasNeedsLight() = snap("phone_only_ideas_needs", false, content = needsPlace)
    private val arrivedPick = @Composable { CompositionLocalProvider(LocalSendChoices provides { ways }) { io.github.excusemi.pulsesquared.ui.routines.ArrivedPick(places, {}) {} } }
    /** A pick dialog: its text field keeps Compose busy, so the clock is stepped by hand and the whole screen recorded. */
    private fun dialog(name: String, content: @Composable () -> Unit) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) { androidx.compose.material3.Surface { content() } } }
        composeRule.mainClock.advanceTimeBy(1_000)
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_light.png")
    }
    @Test fun arrivedPickLight() = dialog("phone_only_arrived_pick", arrivedPick)
    @Test @Config(qualifiers = "+nl") fun arrivedPickDutch() = dialog("phone_only_arrived_pick_nl", arrivedPick)
    @Test fun arrivedPageLight() = snap("phone_only_routine", false, content = arrived)
    @Test fun arrivedPageDark() = snap("phone_only_routine", true, content = arrived)
    @Test @Config(qualifiers = "+nl") fun arrivedPageDutch() = snap("phone_only_routine_nl", false, content = arrived)
    @Test fun bedtimePageLight() = snap("phone_only_routine_ha", false, content = bedtime)
}
