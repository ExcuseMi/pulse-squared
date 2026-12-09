package io.github.excusemi.pulsesquared.ui.routines

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.providers.ui.BindingRow
import io.github.excusemi.pulsesquared.providers.ui.RoutineListHost
import io.github.excusemi.pulsesquared.providers.ui.BindingsUi
import io.github.excusemi.pulsesquared.providers.ui.WhileRow
import io.github.excusemi.pulsesquared.routines.RoutineIcons
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.suggestions.Suggestion
import io.github.excusemi.pulsesquared.suggestions.SuggestionRow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Routines tab's first three ideas and "More ideas", the Ideas page with all, and "Off" on My routines. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class IdeasAndIconsUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val five = listOf(Suggestion.BATTERY_LOW, Suggestion.FIND_PHONE, Suggestion.LOW_TIDE_WALK, Suggestion.STEP_WORK_HOURS, Suggestion.HOURLY_OFF_ASLEEP)
        .map { SuggestionRow(it, emptyList()) }

    @Test fun theTabShowsThreeThenMoreIdeas() {
        var more = 0
        rule.setContent { SuggestionsContent(SuggestionsUi(five, made = listOf(Suggestion.CALENDAR)), fresh = false, onMore = { more++ }) }
        five.take(3).forEach { rule.onNodeWithTag(suggestionTag(it.suggestion)).assertExists() }
        five.drop(3).forEach { rule.onNodeWithTag(suggestionTag(it.suggestion)).assertDoesNotExist() }
        // One just turned on stays with Undo, on top of the three.
        rule.onNodeWithTag(suggestionUndoTag(Suggestion.CALENDAR)).assertExists()
        rule.onAllNodesWithText("More ideas (2)").assertCountEquals(1)
        rule.onNodeWithTag(SUGGESTIONS_MORE_TAG).performClick()
        assertEquals(1, more)
    }

    @Test fun noMoreRowForThreeOrFewer() {
        rule.setContent { SuggestionsContent(SuggestionsUi(five.take(3)), fresh = true) }
        rule.onNodeWithTag(SUGGESTIONS_MORE_TAG).assertDoesNotExist()
    }

    @Test fun theIdeasPageHasAllWithTheSameButtons() {
        val turned = mutableListOf<Suggestion>()
        rule.setContent { NewRoutineContent(SuggestionsUi(five), onTurnOn = { s, _ -> turned += s }) }
        rule.onNodeWithTag(NEW_ROUTINE_TAG).assertIsDisplayed()
        // The first three, then More shows the others in place.
        five.drop(3).forEach { rule.onNodeWithTag(suggestionTag(it.suggestion)).assertDoesNotExist() }
        rule.onNodeWithTag(SUGGESTIONS_MORE_TAG).performScrollTo().performClick()
        five.forEach { rule.onNodeWithTag(suggestionTag(it.suggestion)).assertExists() }
        rule.onNodeWithTag(SUGGESTIONS_MORE_TAG).assertDoesNotExist()
        rule.onNodeWithTag(suggestionButtonTag(Suggestion.STEP_WORK_HOURS)).performScrollTo().performClick()
        assertEquals(listOf(Suggestion.STEP_WORK_HOURS), turned)
        rule.onAllNodesWithText("On on weekdays from ", substring = true).assertCountEquals(1)
    }

    @Test fun offRoutinesSayOffAndOnesThatAreOnNothing() {
        val on = WhileRoutine("step", "Step reminder", listOf("step_reminder"), ValueRules(emptyList(), mapOf("step_reminder" to "off")), on = true)
        val off = WhileRoutine("light", "Watch light", listOf("auto_light"), ValueRules(emptyList(), mapOf("auto_light" to "off")), on = false)
        rule.setContent {
            RoutineListHost(BindingsUi(null, listOf(BindingRow("b1", "Arrived home", listOf("Buzz the watch"), icon = RoutineIcons.ofTrigger(Trigger(TriggerKind.HOME_ENTERED)))),
                whiles = listOf(WhileRow(on), WhileRow(off))))
        }
        rule.onAllNodesWithText("Off").assertCountEquals(1)
    }
}
