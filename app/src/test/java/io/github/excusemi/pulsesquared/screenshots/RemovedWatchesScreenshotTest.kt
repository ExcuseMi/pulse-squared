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
    private val full = RemovedWatchData.Kept(
        RemovedWatchData.History(days = 34, firstDay = "2026-10-12", lastDay = "2026-11-19", nights = 20, workouts = 3, hrDays = 30),
        values = 41, homeAssistant = true,
    )
    private val gbx = DeviceItem("GBX-H5600", "AA:BB:CC:DD:EE:01", isLastUsed = true, isAlwaysConnected = true, keepConnected = true, modelName = "CASIO GBX-H5600")
    private val removed = listOf(
        RemovedWatchData.Entry("gshock-aabbccddee02", "Running watch", "AA:BB:CC:DD:EE:02", removedAtMs = now - 3 * 86_400_000L,
            lastSeenMs = now - 4 * 86_400_000L - 37 * 60_000L, model = "GBX-H5600", kept = full),
        RemovedWatchData.Entry("gshock-aabbccddee03", "CASIO DW-H5600", "AA:BB:CC:DD:EE:03", removedAtMs = null, lastSeenMs = now - 60 * 86_400_000L,
            model = "DW-H5600", kept = RemovedWatchData.Kept(values = 6)),
        RemovedWatchData.Entry("gshock-aabbccddee04", "", "AA:BB:CC:DD:EE:04", removedAtMs = null, lastSeenMs = null, kept = RemovedWatchData.Kept()),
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

    private fun counted(name: String, kept: RemovedWatchData.Kept) =
        dialog(name, false) { DeleteDataDialog("Running watch", homeAssistant = true, kept = kept, nowMs = now) {} }

    @Test fun deleteCounted() = counted("devices_delete_data_counted", full)
    @Test @Config(qualifiers = "+nl") fun deleteCountedNl() = counted("devices_delete_data_counted_nl", full)
    @Test fun deleteNothing() = counted("devices_delete_data_nothing", RemovedWatchData.Kept())
    @Test @Config(qualifiers = "+nl") fun deleteNothingNl() = counted("devices_delete_data_nothing_nl", RemovedWatchData.Kept())

    /** The dialog counts: days and their range, nights, workouts, heart rate days, values, the Home Assistant device. */
    @Test fun theDialogSaysWhatTheWatchKeeps() {
        composeRule.setContent { PulseSquaredTheme { DeleteDataDialog("Running watch", homeAssistant = true, kept = full, nowMs = now) {} } }
        // The dates in the locale's order ("12 Oct" or "Oct 12").
        composeRule.onNode(androidx.compose.ui.test.hasText("health history: 34 days (", substring = true)).assertExists()
        composeRule.onNode(androidx.compose.ui.test.hasText("), 20 nights, 3 workouts, 30 days with heart rate", substring = true)).assertExists()
        composeRule.onNodeWithText("41 saved settings and values").assertExists()
        composeRule.onNodeWithText(str(R.string.device_delete_ha)).assertExists()
        composeRule.onNodeWithText(str(R.string.device_delete_hc)).assertExists()
    }

    @Test fun anEmptyWatchSaysItHasNothingButItsName() {
        composeRule.setContent { PulseSquaredTheme { DeleteDataDialog("Running watch", homeAssistant = true, kept = RemovedWatchData.Kept(), nowMs = now) {} } }
        composeRule.onNodeWithText(str(R.string.device_kept_nothing)).assertExists()
        composeRule.onNodeWithText(str(R.string.device_delete_what)).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.device_delete_ha)).assertDoesNotExist()
    }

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
