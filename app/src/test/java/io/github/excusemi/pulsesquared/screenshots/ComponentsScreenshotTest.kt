package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithText
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SaveState
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SettingSliderRow
import io.github.excusemi.pulsesquared.ui.design.SettingStepperRow
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.SettingTextRow
import io.github.excusemi.pulsesquared.ui.design.SettingTimeRow
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import org.junit.Test

/** The design kit on one page: every setting row variant, a disabled one with its reason, a failed save, notes, buttons. */
class ComponentsScreenshotTest : ScreenshotTest() {
    @org.junit.Before fun noWork() = io.github.excusemi.pulsesquared.ui.design.Work.reset()

    private val kit = @Composable {
        SwScreen("Components", onBack = {}, save = SaveState.Saving, saveLabel = "Saving Step goal…") {
            GroupCard(title = "Setting rows", note = "A note under a group says what the group does.", rows = listOf(
                { SettingSwitchRow(RowText("Auto light", "Light on when you turn the wrist"), true) {} },
                { SettingChoiceRow(RowText("Light duration", "How long the light stays on"), listOf("1.5 s", "3 s"), 1) {} },
                { SettingStepperRow(RowText("Step goal", "Steps a day"), 8000, 1000..30000, {}, step = 500) },
                { SettingSliderRow(RowText("Vibration strength"), 3, 1..5, {}) },
                { SettingTimeRow(RowText("Bedtime", "When you usually go to sleep"), 23 to 0) { _, _ -> } },
                { SettingTextRow(RowText("Watch name"), "Orange", {}) },
                { SettingSwitchRow(RowText("Step reminder", "Reminds you to move", disabledReason = "Needs heart rate measurement on"), false) {} },
                { SettingChoiceRow(RowText("Length unit", error = "The watch did not answer. Nothing was changed."), listOf("km", "miles"), 0) {} },
            ))
            InfoNote("A warning note in the signal colour.", signal = true)
            // In-page loading: a card read again keeps its values under a thin line; a row and a button busy with their write.
            GroupCard(title = "Reading", reading = true, rows = listOf(
                { SettingSwitchRow(RowText("Auto light", "Light on when you turn the wrist", busy = true), true) {} },
                { SettingStepperRow(RowText("Step goal", "Steps a day"), 8000, 1000..30000, {}, step = 500) },
            ))
            SwButton("Send to the watch", {}, busy = true)
            Row {
                SwButton("Filled", {}, kind = ButtonKind.FILLED)
                SwButton("Outlined", {})
                SwTextButton("Text", {})
            }
        }
    }

    @Test fun kitLight() = snap("components", false, content = kit)
    @Test fun kitDark() = snap("components", true, content = kit)

    @Test
    fun aDisabledRowShowsItsReasonInsteadOfItsSubtitle() {
        composeRule.setContent { kit() }
        composeRule.onNodeWithText("Needs heart rate measurement on").assertExists()
        composeRule.onNodeWithText("Reminds you to move").assertDoesNotExist()
        composeRule.onNodeWithText("Saving Step goal…", useUnmergedTree = true).assertExists()
    }
}
