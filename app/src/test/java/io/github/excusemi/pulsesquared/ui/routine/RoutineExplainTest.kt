package io.github.excusemi.pulsesquared.ui.routine

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.MainTopActions
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.screenshots.ScreenshotTest
import io.github.excusemi.pulsesquared.ui.routines.RoutinesContent
import io.github.excusemi.pulsesquared.ui.routines.RoutinesUi
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** "What is a routine?": a card until its cross, a question mark in the top bar always. */
class RoutineExplainTest : ScreenshotTest() {
    private val f = RoutineFixtures
    private val now = 1_760_000_000_000L
    private val app get() = RuntimeEnvironment.getApplication()

    private fun tab(rows: List<RoutineRow>, explain: Boolean = true, onClose: () -> Unit = {}) = @androidx.compose.runtime.Composable {
        RoutinesContent(RoutinesUi(), actions = { MainTopActions(onControls = {}) {} }, rows = rows, env = f.env, explain = explain, onCloseExplain = onClose)
    }

    @Test fun theCardIsThereUntilItsCrossAndNeverComesBack() {
        LocalDataStorage.delete(app, RoutineExplain.KEY)
        assertFalse(RoutineExplain.closed(app))
        var shown by mutableStateOf(true)
        composeRule.setContent { tab(f.rows(now), shown) { RoutineExplain.close(app); shown = false }() }
        composeRule.onNodeWithTag(ROUTINE_EXPLAIN_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag(ROUTINE_EXPLAIN_CLOSE_TAG).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithContentDescription("Close").performClick()
        composeRule.onNodeWithTag(ROUTINE_EXPLAIN_TAG).assertDoesNotExist()
        assertTrue("as stored", RoutineExplain.closed(app))
        assertEquals("in the backup", io.github.excusemi.pulsesquared.backup.ExportRules.Verdict.EXPORT,
            io.github.excusemi.pulsesquared.backup.ExportRules.verdict(RoutineExplain.KEY, "true"))
        // The question mark still explains it.
        composeRule.onNodeWithContentDescription(str(R.string.rp_explain_title)).performClick()
        composeRule.onNodeWithTag(ROUTINE_EXPLAIN_DIALOG_TAG).assertIsDisplayed()
    }

    @Test @Config(qualifiers = Q) fun emptyLight() = snap("routines_explain_empty", false, content = tab(emptyList()))
    @Test @Config(qualifiers = Q) fun emptyDark() = snap("routines_explain_empty", true, content = tab(emptyList()))
    @Test @Config(qualifiers = "nl-$Q") fun emptyNl() = snap("routines_explain_empty_nl", false, content = tab(emptyList()))
    @Test @Config(qualifiers = "de-$Q") fun emptyDe() = snap("routines_explain_empty_de", false, content = tab(emptyList()))
    @Test @Config(qualifiers = Q) fun withRoutines() = snap("routines_explain_rows", false, content = tab(f.rows(now)))
    @Test @Config(qualifiers = Q) fun closed() = snap("routines_explain_closed", false, content = tab(f.rows(now), explain = false))
    @Test @Config(qualifiers = Q) fun closedEmpty() = snap("routines_explain_closed_empty", false, content = tab(emptyList(), explain = false))
    @Test @Config(qualifiers = Q) fun opened() = screen("routines_explain_open", ROUTINE_EXPLAIN_HELP_TAG, content = tab(f.rows(now), explain = false))
    @Test @Config(qualifiers = "nl-$Q") fun openedNl() = screen("routines_explain_open_nl", ROUTINE_EXPLAIN_HELP_TAG, content = tab(f.rows(now), explain = false))
    @Test @Config(qualifiers = "de-$Q") fun openedDe() = screen("routines_explain_open_de", ROUTINE_EXPLAIN_HELP_TAG, content = tab(f.rows(now), explain = false))

    /** The tab with the question mark tapped, dialog and all. */
    private fun screen(name: String, tap: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) { androidx.compose.material3.Surface { content() } } }
        composeRule.onNodeWithTag(tap).performClick()
        composeRule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_light.png")
    }

    private companion object { const val Q = "w360dp-h1000dp-xhdpi" }
}
