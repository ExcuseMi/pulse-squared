package io.github.excusemi.pulsesquared.ui.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.log.LogLine
import io.github.excusemi.pulsesquared.log.LogSource
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Clear in the App log asks first; Cancel keeps the lines. */
@RunWith(RobolectricTestRunner::class)
class AppLogClearTest {
    @get:Rule val compose = createComposeRule()

    @Test fun clearAsksFirst() {
        var cleared = 0
        val line = LogLine("10:00:00", LogSource.App, "Watch connected")
        compose.setContent { AppLogContent(listOf(line), null, {}, {}, { cleared++ }, {}) }
        compose.onNodeWithTag(APP_LOG_CLEAR_TAG).performClick()
        compose.onNodeWithText("Clear the App log?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(0, cleared)
        compose.onNodeWithTag(APP_LOG_CLEAR_TAG).performClick()
        compose.onNodeWithText("Clear").performClick()
        assertEquals(1, cleared)
    }
}
