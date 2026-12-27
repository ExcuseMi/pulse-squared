package io.github.excusemi.pulsesquared.ui.routine

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** New routine and Ideas sit at the top of the Routines list, under the search and above the groups; Sent to the watch stays last. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class RoutinesTopRowsTest {
    @get:Rule val compose = createComposeRule()
    private val now = System.currentTimeMillis()
    private val f = RoutineFixtures

    private fun show(rows: List<RoutineRow>) = compose.setContent {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RoutineRowsSection(rows, f.env, RoutineRowLinks(), now)
        }
    }

    private fun top(tag: String): Dp = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().top

    @Test fun searchThenNewThenIdeasThenGroupsThenSent() {
        val rows = f.rows(now)
        show(rows)
        val first = routineGroupTag(RoutineListing.groups(rows).first().group.id)
        val last = routineGroupTag(RoutineListing.groups(rows).last().group.id)
        val order = listOf(ROUTINES_SEARCH_TAG, ROUTINES_NEW_TAG, first, last, ROUTINES_SENT_TAG).map(::top)
        assertTrue("order $order", order.zipWithNext().all { (a, b) -> a < b })
        // New routine and Ideas are two tiles beside each other: New first.
        assertTrue(top(ROUTINES_NEW_TAG) == top(ROUTINES_IDEAS_TAG))
        assertTrue(compose.onNodeWithTag(ROUTINES_NEW_TAG).getUnclippedBoundsInRoot().left < compose.onNodeWithTag(ROUTINES_IDEAS_TAG).getUnclippedBoundsInRoot().left)
    }

    @Test fun whileSearchingTheyStay() {
        val rows = f.rows(now)
        show(rows)
        compose.onNodeWithTag(ROUTINES_SEARCH_TAG).performTextInput("zzzz-no-match")
        compose.waitForIdle()
        compose.onNodeWithText("Nothing found for zzzz-no-match").assertExists()
        assertTrue(top(ROUTINES_SEARCH_TAG) < top(ROUTINES_NEW_TAG))
        assertTrue(top(ROUTINES_IDEAS_TAG) < top(ROUTINES_SENT_TAG))
    }

    @Test fun withoutTheCardOneLineSaysHowToStart() {
        show(emptyList())
        compose.onNodeWithTag(ROUTINES_SEARCH_TAG).assertDoesNotExist()
        val none = compose.onNodeWithText("Turn on an idea below, or make your own.").getUnclippedBoundsInRoot().top
        assertTrue(none < top(ROUTINES_NEW_TAG))
        assertTrue(top(ROUTINES_IDEAS_TAG) < top(ROUTINES_SENT_TAG))
    }
}
