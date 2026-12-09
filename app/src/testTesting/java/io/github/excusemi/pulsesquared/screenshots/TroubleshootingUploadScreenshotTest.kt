package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.logupload.SharingState
import io.github.excusemi.pulsesquared.ui.settings.LogUploadContent
import io.github.excusemi.pulsesquared.ui.settings.TroubleshootingContent
import io.github.excusemi.pulsesquared.ui.settings.TroubleshootingUi
import org.junit.Test

/** Settings > Troubleshooting in the testing build: the App log, then sharing the log, the watch data and remote help. */
class TroubleshootingUploadScreenshotTest : ScreenshotTest() {
    private val troubleshooting = @androidx.compose.runtime.Composable {
        TroubleshootingContent(upload = { LogUploadContent(TroubleshootingUi(SharingState(false, false, false))) })
    }

    @Test fun troubleshootingLight() = snap("settings_troubleshooting_testing", false, content = troubleshooting)
    @Test fun troubleshootingDark() = snap("settings_troubleshooting_testing", true, content = troubleshooting)

    @Test fun troubleshootingHasTheLogAndTheUpload() {
        englishOnly()
        composeRule.setContent { troubleshooting() }
        composeRule.onNodeWithTag("troubleshooting-app-log").assertExists()
        composeRule.onNodeWithText("Share the app log", substring = true).performScrollTo().assertExists()
        composeRule.onNodeWithText("Update channel").assertDoesNotExist()
    }

    private fun englishOnly() = org.junit.Assume.assumeTrue(System.getProperty("shots.locale").isNullOrEmpty())
}
