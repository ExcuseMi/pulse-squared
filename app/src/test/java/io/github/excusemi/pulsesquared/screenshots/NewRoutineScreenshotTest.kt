package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerChoice
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.providers.ui.ActionChoice
import io.github.excusemi.pulsesquared.providers.ui.BindingsUi
import io.github.excusemi.pulsesquared.routines.SettingChoices
import io.github.excusemi.pulsesquared.suggestions.Suggestion
import io.github.excusemi.pulsesquared.ui.routines.NEW_ACTION_TAG
import io.github.excusemi.pulsesquared.ui.routines.NEW_WHEN_TAGS
import io.github.excusemi.pulsesquared.ui.routines.NewRoutineContent
import io.github.excusemi.pulsesquared.ui.routines.NewRoutineMake
import io.github.excusemi.pulsesquared.ui.routines.NewWhat
import io.github.excusemi.pulsesquared.suggestions.SuggestionRow
import io.github.excusemi.pulsesquared.ui.routines.SuggestionsUi
import io.github.excusemi.pulsesquared.ui.routines.newSettingTag
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** "New routine": ready-made first, then what and when; a setting and a condition make a routine that keeps it. */
class NewRoutineScreenshotTest : ScreenshotTest() {
    private val choices = SettingChoices.of(TestCaps.H5600_PLAIN)
    private val light = choices.first { it.setting.id.endsWith("auto_light") }.setting.id
    private val list = BindingsUi(triggers = listOf(TriggerChoice(Trigger(TriggerKind.HOME_ENTERED), "Arrive home"), TriggerChoice(Trigger(TriggerKind.FELL_ASLEEP), "Fall asleep")),
        choices = choices, coded = choices.map { it.setting.id }.toSet(), conditions = WhenUi(WhenFeature.ROUTINE),
        actions = listOf(ActionChoice("app:automations/buzz_watch", "Buzz the watch", "Automations"), ActionChoice("app:automations/watch_message", "Send a message to the watch", "Automations")))
    private val ideas = SuggestionsUi(listOf(Suggestion.STEP_WORK_HOURS, Suggestion.CALENDAR, Suggestion.QUIET_DND, Suggestion.LOW_TIDE_WALK).map { SuggestionRow(it, emptyList()) })
    private fun page(make: NewRoutineMake = NewRoutineMake()) = @Composable { NewRoutineContent(ideas, list, make = make) }

    @Test fun pageLight() = snap("new_routine", false, content = page())
    @Test fun pageDark() = snap("new_routine", true, content = page())
    @Test @Config(qualifiers = "+nl") fun pageDutch() = snap("new_routine_nl", false, content = page())

    private fun over(name: String, tag: String) {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme { androidx.compose.material3.Surface { page()() } } }
        composeRule.onNodeWithTag(tag).performScrollTo().performClick()
        composeRule.waitForIdle()
        val locale = System.getProperty("shots.locale").orEmpty()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_light${if (locale.isEmpty()) "" else "_$locale"}.png")
    }
    @Test fun whenLight() = over("new_routine_when", newSettingTag(light))
    @Test fun whenActionLight() = over("new_routine_when_action", NEW_ACTION_TAG)

    /** Watch light, then Dark: a routine that keeps the light as long as it is dark; Arrive home: one at that moment. */
    @Test fun aSettingAndAConditionOrAMoment() {
        val made = mutableListOf<Any>()
        val make = NewRoutineMake(whileOf = { sets, c -> made += sets to c }, atMoment = { t, w -> made += t to w })
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme { page(make)() } }
        composeRule.onNodeWithTag(newSettingTag(light)).performScrollTo().performClick()
        composeRule.onNodeWithTag(NEW_WHEN_TAGS.pick + "while:kind:DARK").performScrollTo().performClick()
        composeRule.onNodeWithTag(newSettingTag(light)).performScrollTo().performClick()
        composeRule.onNodeWithTag(NEW_WHEN_TAGS.pick + "moment:" + TriggerKind.FELL_ASLEEP.key).performScrollTo().performClick()
        assertEquals(listOf<Any>(listOf(light) to Condition.Dark(), Trigger(TriggerKind.FELL_ASLEEP) to NewWhat.Settings(listOf(light))), made)
    }
}
