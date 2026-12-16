package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.ui.settings.INSIGHTS_WEEKLY_TAG
import io.github.excusemi.pulsesquared.ui.settings.InsightsSettingsContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** Pattern choices with None first: the insights and the pick dialog. */
@Config(qualifiers = "+nl")
class PatternNoneScreenshotTest : ScreenshotTest() {
    @Test fun insightsDutch() = snap("pattern_none_insights", false) {
        Column(Modifier.padding(16.dp)) { InsightsSettingsContent(BuzzPattern.NORMAL, BuzzPattern.NONE) }
    }

    private fun dialog(name: String, open: () -> Unit, content: @androidx.compose.runtime.Composable () -> Unit) {
        composeRule.setContent {
            io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) { androidx.compose.material3.Surface(Modifier.fillMaxSize()) { content() } }
        }
        open()
        composeRule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_light_nl.png")
    }

    @Test fun insightsPickDutch() = dialog("pattern_none_insights_pick", { composeRule.onNodeWithTag(INSIGHTS_WEEKLY_TAG).performClick() }) {
        Column(Modifier.padding(16.dp)) { InsightsSettingsContent(BuzzPattern.NORMAL, BuzzPattern.NONE) }
    }
}
