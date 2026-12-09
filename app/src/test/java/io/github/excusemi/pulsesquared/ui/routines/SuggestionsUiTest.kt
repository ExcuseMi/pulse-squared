package io.github.excusemi.pulsesquared.ui.routines

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource
import io.github.excusemi.pulsesquared.providers.core.SlotKind
import io.github.excusemi.pulsesquared.suggestions.Need
import io.github.excusemi.pulsesquared.suggestions.Suggestion
import io.github.excusemi.pulsesquared.suggestions.SuggestionRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The ready-made routines on the Routines tab: where they show, what an unmet need says and opens, and that only the tap acts. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class SuggestionsUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val cal = CalendarInfo("phone:1", "Personal", CalendarSource.PHONE)
    private val rows = listOf(
        SuggestionRow(Suggestion.CALENDAR, emptyList()),
        SuggestionRow(Suggestion.LIGHT_USEFUL, listOf(Need.LOCATION)),
        SuggestionRow(Suggestion.BATTERY_LOW, emptyList()),
    )

    @Test fun freshFirstThenIdeasAtTheEnd() {
        val fresh = RoutinesUi(counts = RoutinesCounts(slotKinds = listOf(SlotKind.FACE)))
        assertTrue(fresh.fresh)
        assertFalse(RoutinesUi(counts = RoutinesCounts(phoneApps = 2, calendarsOn = 1, routinesOn = 2), button = true).fresh)
        assertTrue("the button alone is not set up", RoutinesUi(counts = RoutinesCounts(routinesOn = 1), button = true).fresh)
        var shown: Boolean? = null
        rule.setContent { RoutinesContent(fresh, suggestions = { shown = it }) }
        rule.waitForIdle()
        assertEquals(true, shown)
    }

    @Test fun onlyTheTapTurnsOn() {
        val turned = mutableListOf<Pair<Suggestion, String?>>()
        val fixed = mutableListOf<Need>()
        rule.setContent {
            SuggestionsContent(SuggestionsUi(rows, calendars = listOf(cal)), fresh = true, SuggestionLinks(fix = { fixed += it }),
                onTurnOn = { s, p -> turned += s to p })
        }
        rule.onNodeWithTag(SUGGESTIONS_TAG).assertIsDisplayed()
        assertTrue(turned.isEmpty())
        // An unmet need says what and opens where it is set; it never turns the suggestion on.
        rule.onNodeWithText("Needs: location", substring = true).assertIsDisplayed()
        rule.onNodeWithTag(suggestionButtonTag(Suggestion.LIGHT_USEFUL)).performClick()
        assertEquals(listOf(Need.LOCATION), fixed)
        assertTrue(turned.isEmpty())
        rule.onNodeWithTag(suggestionButtonTag(Suggestion.BATTERY_LOW)).performClick()
        assertEquals(listOf(Suggestion.BATTERY_LOW to null), turned)
        // A calendar one asks which calendar first.
        rule.onNodeWithTag(suggestionButtonTag(Suggestion.CALENDAR)).performClick()
        assertEquals(1, turned.size)
        rule.onNodeWithText("Which calendar?").assertIsDisplayed()
        rule.onAllNodesWithText("Turn on").onLast().performClick()
        assertEquals(Suggestion.CALENDAR to cal.id, turned.last())
    }

    /** A met need is not listed: location allowed and Sleep on, no "Needs:" under the idea. */
    @Test fun metNeedsSayNothing() {
        rule.setContent {
            SuggestionsContent(SuggestionsUi(listOf(SuggestionRow(Suggestion.LOW_TIDE_WALK, emptyList()), SuggestionRow(Suggestion.HOURLY_OFF_ASLEEP, emptyList()))),
                fresh = true, SuggestionLinks(), onTurnOn = { _, _ -> })
        }
        rule.onNodeWithText("Needs:", substring = true).assertDoesNotExist()
    }

    @Test fun madeOnesOfferUndoAndOpen() {
        val undone = mutableListOf<Suggestion>()
        val opened = mutableListOf<Suggestion>()
        rule.setContent {
            SuggestionsContent(SuggestionsUi(rows.drop(1), made = listOf(Suggestion.CALENDAR)), fresh = false,
                SuggestionLinks(open = { s, _ -> opened += s }), onUndo = { undone += it })
        }
        rule.onNodeWithText("On now", substring = true).assertIsDisplayed()
        rule.onNodeWithTag(suggestionUndoTag(Suggestion.CALENDAR)).performClick()
        rule.onNodeWithTag(suggestionButtonTag(Suggestion.CALENDAR)).performClick()
        assertEquals(listOf(Suggestion.CALENDAR), undone)
        assertEquals(listOf(Suggestion.CALENDAR), opened)
    }

    @Test fun ideasAreAlwaysShownWithoutAFold() {
        rule.setContent { SuggestionsContent(SuggestionsUi(rows), fresh = false) }
        rule.onNodeWithText("Ideas".uppercase()).assertIsDisplayed()
        rule.onNodeWithText("Hide".uppercase()).assertDoesNotExist()
    }
}
