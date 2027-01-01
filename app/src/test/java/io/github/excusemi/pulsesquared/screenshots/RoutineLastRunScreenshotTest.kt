package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.conditions.Pick
import io.github.excusemi.pulsesquared.routines.SettingChoices
import io.github.excusemi.pulsesquared.routines.SubjectRoutines
import io.github.excusemi.pulsesquared.routines.WhileSaid
import io.github.excusemi.pulsesquared.routines.WhileState
import io.github.excusemi.pulsesquared.ui.routines.WhileRoutineContent
import io.github.excusemi.pulsesquared.ui.routines.WhileRoutineUi
import org.junit.Test
import org.robolectric.annotation.Config

/** The Watch sound routine's "Last" row: what it last set, in words, for a state kept with and without its data. */
class RoutineLastRunScreenshotTest : ScreenshotTest() {
    private val now = mapOf("notification_sound_mode" to "custom_per_event", "notification_vibration_mode" to "custom_per_event")
    private val sound = SubjectRoutines.apply(SubjectRoutines.Template.SOUND_QUIET_DND, emptyList(), now, "Watch sound").routine
    private val at = java.time.LocalDateTime.now().withHour(17).withMinute(28).minusDays(1)
        .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** A state kept with only its English log line (the case and what it wrote stay). */
    private val oldState = WhileState(-1, sound.cases.otherwise, at,
        "notification_sound_mode custom_per_event, notification_vibration_mode custom_per_event (no case holds)")
    private val newState = oldState.copy(said = WhileSaid(sound.cases.otherwise))

    private fun page(last: WhileState) = @androidx.compose.runtime.Composable {
        WhileRoutineContent(WhileRoutineUi(sound, "w1", now = Pick(sound.cases.otherwise, -1), last = last,
            choices = SettingChoices.of(TestCaps.H5600_PLAIN), tellsWorn = false))
    }

    private fun toBottom() { composeRule.onNodeWithText(str(R.string.bind_remove)).performScrollTo() }

    @Test @Config(qualifiers = "+nl") fun oldStateDutch() = snap("routine_last_old_nl", false, before = ::toBottom, content = page(oldState))
    @Test @Config(qualifiers = "+nl") fun newStateDutch() = snap("routine_last_new_nl", false, before = ::toBottom, content = page(newState))
    @Test fun newStateLight() = snap("routine_last_new", false, before = ::toBottom, content = page(newState))

    /** A state kept with only its log line reads as the rule rows do: the rule, then the values by their labels. */
    @Test @Config(qualifiers = "+nl") fun theLastRowSaysTheRuleAndValuesInWords() {
        composeRule.setContent { page(oldState)() }
        toBottom()
        composeRule.onNodeWithText("Anders: Geluid per gebeurtenis, Trillen per gebeurtenis").assertExists()
        composeRule.onAllNodesWithText("notification_", substring = true).assertCountEquals(0)
        // The log's raw date ("2026-12-31") never shows; a day of last year may be named with its year.
        val year = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).year
        composeRule.onAllNodesWithText("$year-", substring = true).assertCountEquals(0)
    }
}
