package io.github.excusemi.pulsesquared.ui.watchhealth

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** While the read waits for a health transfer, Activity details says so instead of "did not answer". */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class WaitingForWatchUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun activityDetailsSaysItWaits() {
        rule.setContent { PulseSquaredTheme { WorkoutSettingsListContent(WorkoutListUi(working = true), {}, {}, {}, waiting = true) } }
        rule.onNodeWithText("Waiting for the watch... It is sending health data.").assertExists()
        rule.onNodeWithText("did not answer", substring = true).assertDoesNotExist()
    }
}
