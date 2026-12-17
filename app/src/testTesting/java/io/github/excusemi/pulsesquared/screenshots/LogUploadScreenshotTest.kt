package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.logupload.SharingState
import io.github.excusemi.pulsesquared.ui.settings.LogUploadContent
import io.github.excusemi.pulsesquared.ui.settings.Share
import io.github.excusemi.pulsesquared.ui.settings.ShareDialog
import io.github.excusemi.pulsesquared.ui.settings.TroubleshootingUi
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Settings > Troubleshooting: the three switches, their last results and the Support ID. A run with
 * -PshotsLocale=nl records Dutch.
 */
class LogUploadScreenshotTest : ScreenshotTest() {
    private val off = TroubleshootingUi(SharingState(false, false, false))
    private val on
        get() = TroubleshootingUi(
            SharingState(log = true, data = true, remote = true),
            logLast = str(R.string.log_upload_last_sent, "21:04"),
            dataLast = str(R.string.log_upload_failed_net, "21:05"),
            remoteLast = str(R.string.remote_help_last, "state ok", "21:06"),
            supportId = "a1b2c3d4",
        )

    @Composable private fun Section(ui: TroubleshootingUi) =
        Box(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { LogUploadContent(ui) }

    @Test fun offLight() = snap("troubleshooting_share_off", false) { Section(off) }
    @Test fun offDark() = snap("troubleshooting_share_off", true) { Section(off) }
    @Test fun onLight() = snap("troubleshooting_share_on", false) { Section(on) }
    @Test fun onDark() = snap("troubleshooting_share_on", true) { Section(on) }
    /** Only the log, and a build without the upload token. */
    @Test fun logOnlyNoServerLight() = snap("troubleshooting_share_no_server", false) {
        Section(TroubleshootingUi(SharingState(true, false, false), supportId = "a1b2c3d4", canSend = false))
    }

    /** Without a server the section says so, and a row opens the address and token; with one the row is gone. */
    @Test fun withoutAServerARowOpensTheServerSettings() {
        val ui = androidx.compose.runtime.mutableStateOf(TroubleshootingUi(SharingState(false, false, false), canSend = false))
        var opened = 0
        composeRule.setContent { LogUploadContent(ui.value, onAdvanced = { opened++ }) }
        composeRule.onNodeWithText(str(R.string.share_no_server)).assertExists()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.settings.UPLOAD_SERVER_TAG, useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        assertEquals(1, opened)
        ui.value = TroubleshootingUi(SharingState(false, false, false), canSend = true)
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag(io.github.excusemi.pulsesquared.ui.settings.UPLOAD_SERVER_TAG, useUnmergedTree = true).assertCountEquals(0)
    }

    /** The ID shows only while something is shared. */
    @Test fun theIdShowsOnlyWhileSharing() {
        val ui = androidx.compose.runtime.mutableStateOf(off)
        composeRule.setContent { LogUploadContent(ui.value) }
        composeRule.onAllNodesWithTag("support-id-value", useUnmergedTree = true).assertCountEquals(0)
        ui.value = on
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("support-id-value", useUnmergedTree = true).assertExists()
    }

    /** Turning a switch on asks first: the section only reports the wish, the dialog turns it on. */
    @Test fun turningOnAsksTurningOffDoesNot() {
        val asked = mutableListOf<Pair<Share, Boolean>>()
        composeRule.setContent { LogUploadContent(off, onSwitch = { k, v -> asked += k to v }) }
        composeRule.onAllNodesWithTag("support-id-copy").assertCountEquals(0)
        composeRule.onNodeWithText(str(R.string.share_data_title)).performClick()
        assertEquals(listOf(Share.Data to true), asked)
    }

    private fun dialog(kind: Share, name: String, dark: Boolean) {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = dark) { androidx.compose.material3.Surface { ShareDialog(kind, {}, {}) } } }
        composeRule.onNodeWithText(str(R.string.share_turn_on)).assertExists()
        val locale = System.getProperty("shots.locale").orEmpty()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_${if (dark) "dark" else "light"}${if (locale.isEmpty()) "" else "_$locale"}.png")
    }

    @Test fun logDialogLight() = dialog(Share.Log, "troubleshooting_dialog_log", false)
    @Test fun logDialogDark() = dialog(Share.Log, "troubleshooting_dialog_log", true)
    @Test fun dataDialogLight() = dialog(Share.Data, "troubleshooting_dialog_data", false)
    @Test fun remoteDialogLight() = dialog(Share.Remote, "troubleshooting_dialog_remote", false)
}
