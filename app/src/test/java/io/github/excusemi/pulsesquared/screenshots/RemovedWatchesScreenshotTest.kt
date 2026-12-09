package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.devices.DeleteDataDialog
import io.github.excusemi.pulsesquared.ui.devices.DeviceItem
import io.github.excusemi.pulsesquared.ui.devices.DevicesActions
import io.github.excusemi.pulsesquared.ui.devices.DevicesContent
import io.github.excusemi.pulsesquared.ui.devices.DevicesUi
import io.github.excusemi.pulsesquared.ui.devices.REMOVED_GROUP_TAG
import io.github.excusemi.pulsesquared.ui.devices.RemoveDialog
import io.github.excusemi.pulsesquared.ui.devices.WatchSummary
import io.github.excusemi.pulsesquared.watch.RemovedWatchData
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** Watches page: the Removed watches group, its "Delete data" dialog, and the remove dialog's choice of the data. */
class RemovedWatchesScreenshotTest : ScreenshotTest() {
    private val now = 1_795_551_600_000L
    private val gbx = DeviceItem("GBX-H5600", "AA:BB:CC:DD:EE:01", isLastUsed = true, isAlwaysConnected = true, keepConnected = true, modelName = "CASIO GBX-H5600")
    private val removed = listOf(
        RemovedWatchData.Entry("gshock-aabbccddee02", "Running watch", "AA:BB:CC:DD:EE:02", removedAtMs = now - 3 * 86_400_000L, lastSeenMs = now - 4 * 86_400_000L),
        RemovedWatchData.Entry("gshock-aabbccddee03", "CASIO DW-H5600", "AA:BB:CC:DD:EE:03", removedAtMs = null, lastSeenMs = now - 60 * 86_400_000L),
        RemovedWatchData.Entry("gshock-aabbccddee04", "", "AA:BB:CC:DD:EE:04", removedAtMs = null, lastSeenMs = null),
    )
    private val ui = DevicesUi(devices = listOf(gbx), summaries = mapOf(gbx.address to WatchSummary(battery = 83, lastSyncMs = now - 4 * 60_000, stepsToday = 6420)),
        nowMs = now, removed = removed, homeAssistant = true)

    private fun page(dark: Boolean, name: String = "devices_removed_watches") =
        snap(name, dark, before = { composeRule.onNodeWithTag(REMOVED_GROUP_TAG).performScrollTo() }) { DevicesContent(ui, DevicesActions()) }

    @Test fun pageLight() = page(false)
    @Test fun pageDark() = page(true)
    @Test @Config(qualifiers = "+nl") fun pageNl() = page(false, "devices_removed_watches_nl")

    private fun dialog(name: String, dark: Boolean, deleteChosen: Boolean = false, content: @Composable () -> Unit) {
        composeRule.setContent { PulseSquaredTheme(darkTheme = dark) { Surface(color = MaterialTheme.colorScheme.background) { DevicesContent(ui, DevicesActions()); content() } } }
        if (deleteChosen) composeRule.onNodeWithTag("remove-delete").performClick()
        composeRule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_${if (dark) "dark" else "light"}.png")
    }

    @Test fun deleteLight() = dialog("devices_delete_data_dialog", false) { DeleteDataDialog("Running watch", homeAssistant = true) {} }
    @Test fun deleteDark() = dialog("devices_delete_data_dialog", true) { DeleteDataDialog("Running watch", homeAssistant = true) {} }
    @Test @Config(qualifiers = "+nl") fun deleteNl() = dialog("devices_delete_data_dialog_nl", false) { DeleteDataDialog("Running watch", homeAssistant = true) {} }

    @Test fun removeKeepLight() = dialog("devices_remove_dialog", false) { RemoveDialog("GBX-H5600", homeAssistant = true) {} }
    @Test fun removeKeepDark() = dialog("devices_remove_dialog", true) { RemoveDialog("GBX-H5600", homeAssistant = true) {} }
    @Test @Config(qualifiers = "+nl") fun removeKeepNl() = dialog("devices_remove_dialog_nl", false) { RemoveDialog("GBX-H5600", homeAssistant = true) {} }
    @Test fun removeDeleteLight() = dialog("devices_remove_delete_dialog", false, deleteChosen = true) { RemoveDialog("GBX-H5600", homeAssistant = true) {} }
    @Test fun removeDeleteDark() = dialog("devices_remove_delete_dialog", true, deleteChosen = true) { RemoveDialog("GBX-H5600", homeAssistant = true) {} }
    @Test @Config(qualifiers = "+nl") fun removeDeleteNl() = dialog("devices_remove_delete_dialog_nl", false, deleteChosen = true) { RemoveDialog("GBX-H5600", homeAssistant = true) {} }

    /** Remove keeps the data unless the person picks the other choice; Cancel is no answer. */
    @Test fun removeKeepsTheDataByDefault() {
        var got: Boolean? = null
        composeRule.setContent { PulseSquaredTheme { RemoveDialog("GBX-H5600") { got = it } } }
        composeRule.onNodeWithText(str(R.string.device_remove)).performClick()
        assertEquals(false, got)
    }

    @Test fun removeAndDeleteAsksForTheData() {
        var got: Boolean? = null
        composeRule.setContent { PulseSquaredTheme { RemoveDialog("GBX-H5600") { got = it } } }
        composeRule.onNodeWithTag("remove-delete").performClick()
        composeRule.onNodeWithText(str(R.string.device_delete_history)).assertExists()
        composeRule.onNodeWithText(str(R.string.device_delete_ha)).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.device_remove)).performClick()
        assertEquals(true, got)
    }

    @Test fun noGroupWithoutRemovedWatches() {
        composeRule.setContent { PulseSquaredTheme { DevicesContent(ui.copy(removed = emptyList()), DevicesActions()) } }
        composeRule.onNodeWithTag(REMOVED_GROUP_TAG).assertDoesNotExist()
    }

    @Test fun deleteDataAsksFirst() {
        val deleted = mutableListOf<String>()
        composeRule.setContent { PulseSquaredTheme { DevicesContent(ui, DevicesActions(deleteData = { deleted += it.id })) } }
        composeRule.onNodeWithText("Running watch").performScrollTo()
        composeRule.onAllNodesWithText(str(R.string.device_delete_data))[0].performClick()
        assertEquals(emptyList<String>(), deleted)
        composeRule.onNodeWithText(str(R.string.device_delete)).performClick()
        assertEquals(listOf("gshock-aabbccddee02"), deleted)
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithText(t: String) =
        onAllNodes(androidx.compose.ui.test.hasText(t))
}
