package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.devices.DeviceItem
import io.github.excusemi.pulsesquared.ui.devices.DevicesActions
import io.github.excusemi.pulsesquared.ui.devices.DevicesContent
import io.github.excusemi.pulsesquared.ui.devices.DevicesUi
import io.github.excusemi.pulsesquared.ui.devices.REPAIR_CANDIDATE_TAG
import io.github.excusemi.pulsesquared.ui.devices.REPAIR_DETAILS_TAG
import io.github.excusemi.pulsesquared.ui.devices.REPAIR_LIKELY_TAG
import io.github.excusemi.pulsesquared.ui.devices.RePairCandidate
import io.github.excusemi.pulsesquared.ui.devices.RePairDetails
import io.github.excusemi.pulsesquared.ui.devices.RePairDialog
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** "Same watch as X?" after a pairing: each old watch with its history, last connection, battery and backup mark. */
class RePairDialogScreenshotTest : ScreenshotTest() {
    private val now = 1_796_904_000_000L
    private val day = 86_400_000L
    private val restored = RePairCandidate("AA:BB:CC:DD:06:3D", "GBX-H5600KI-5-1", model = "GBX-H5600KI-5", details = RePairDetails(
        lastSeenMs = now - day, firstDate = "2026-11-28", lastDate = "2026-12-10", days = 13, nights = 12, workouts = 3, battery = 80, restored = true))
    private val empty = RePairCandidate("AA:BB:CC:DD:06:3E", "GBX-H5600KI-5-2", model = "GBX-H5600KI-5", details = RePairDetails())
    private val removed = RePairCandidate("AA:BB:CC:DD:06:3F", "Desk", removedAtMs = now - 20 * day, model = "GBX-H5600KI-5", details = RePairDetails(
        lastSeenMs = now - 21 * day, firstDate = "2026-10-02", lastDate = "2026-11-19", days = 48, nights = 45, workouts = 9))
    private val page = DevicesUi(devices = listOf(DeviceItem("GBX-H5600KI-5", "11:22:33:44:EA:86", isLastUsed = true, modelName = "CASIO GBX-H5600")))

    private fun dialog(name: String, dark: Boolean, content: @Composable () -> Unit) {
        composeRule.setContent { PulseSquaredTheme(darkTheme = dark) { Surface(color = MaterialTheme.colorScheme.background) { DevicesContent(page, DevicesActions()); content() } } }
        composeRule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_${if (dark) "dark" else "light"}.png")
    }

    @Composable private fun One() = RePairDialog(listOf(restored), onSame = {}, onKeepBoth = {})
    @Composable private fun Several() = RePairDialog(listOf(empty, removed, restored), onSame = {}, onKeepBoth = {})

    @Test fun oneLight() = dialog("devices_repair_one", false) { One() }
    @Test fun oneDark() = dialog("devices_repair_one", true) { One() }
    @Test @Config(qualifiers = "+nl") fun oneNl() = dialog("devices_repair_one_nl", false) { One() }

    @Test fun severalLight() = dialog("devices_repair_several", false) { Several() }
    @Test fun severalDark() = dialog("devices_repair_several", true) { Several() }
    @Test @Config(qualifiers = "+nl") fun severalNl() = dialog("devices_repair_several_nl", false) { Several() }

    /** The latest history is first and marked; every old watch is offered. */
    @Test fun theMostLikelyWatchIsFirstAndMarked() {
        composeRule.setContent { PulseSquaredTheme { Several() } }
        composeRule.onNodeWithTag(REPAIR_LIKELY_TAG, useUnmergedTree = true).assertIsDisplayed()
        assertEquals(3, composeRule.onAllNodesWithTag(REPAIR_CANDIDATE_TAG).fetchSemanticsNodes().size)
    }

    /** Joining two watches is never one tap on the advice: a tap picks, the button joins. */
    @Test fun ofSeveralATapOnlyPicks() {
        val same = mutableListOf<RePairCandidate>()
        composeRule.setContent { PulseSquaredTheme { RePairDialog(listOf(empty, removed, restored), onSame = { same += it }, onKeepBoth = {}) } }
        val button = composeRule.onNodeWithText("Same watch")
        button.assertIsNotEnabled()
        composeRule.onAllNodesWithTag(REPAIR_CANDIDATE_TAG)[0].performClick()
        assertEquals(emptyList<RePairCandidate>(), same)
        button.performClick()
        assertEquals(listOf(restored), same)
    }

    @Test fun oneWatchShowsItsDetails() {
        composeRule.setContent { PulseSquaredTheme { One() } }
        composeRule.onNodeWithTag(REPAIR_DETAILS_TAG, useUnmergedTree = true).assertIsDisplayed()
    }
}
