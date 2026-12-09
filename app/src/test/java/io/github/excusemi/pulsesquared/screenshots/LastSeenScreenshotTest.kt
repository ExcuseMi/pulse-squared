package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithText
import io.github.excusemi.pulsesquared.session.EntryReason
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.SessionState
import io.github.excusemi.pulsesquared.session.WatchSnapshot
import io.github.excusemi.pulsesquared.ui.devices.DeviceItem
import io.github.excusemi.pulsesquared.ui.devices.DevicesActions
import io.github.excusemi.pulsesquared.ui.devices.DevicesContent
import io.github.excusemi.pulsesquared.ui.devices.DevicesUi
import io.github.excusemi.pulsesquared.ui.devices.WatchSummary
import io.github.excusemi.pulsesquared.watch.LastSeenPoint
import org.junit.Test

/** "Last seen" on the Devices page: a watch not connected, with a place and Map, and with the time only (no permission). */
class LastSeenScreenshotTest : ScreenshotTest() {
    private val now = 1_795_551_600_000L
    private val gbx = DeviceItem("GBX-H5600", "AA:BB:CC:DD:EE:01", isLastUsed = true, isAlwaysConnected = true, modelName = "CASIO GBX-H5600")
    private val dw = DeviceItem("Running watch", "AA:BB:CC:DD:EE:02", isLastUsed = false, isAlwaysConnected = true, modelName = "CASIO DW-H5600")

    private fun ui(seen: LastSeenPoint) = DevicesUi(
        devices = listOf(gbx, dw),
        summaries = mapOf(
            gbx.address to WatchSummary(battery = 83, lastSyncMs = now - 4 * 60_000, stepsToday = 6420),
            dw.address to WatchSummary(battery = 61, lastSyncMs = now - 3 * 3_600_000, stepsToday = 2210, lastSeen = seen),
        ),
        session = SessionState(phase = SessionPhase.Ready(EntryReason.BACKGROUND), watch = WatchSnapshot(address = gbx.address)),
        kept = setOf(gbx.address),
        nowMs = now,
    )

    private val place = LastSeenPoint(now - 3 * 3_600_000, 50.8467, 4.3525, 35f, "Brussels")
    private val timeOnly = LastSeenPoint(now - 3 * 3_600_000)

    @Composable private fun Page(p: LastSeenPoint) = DevicesContent(ui(p), DevicesActions())

    @Test fun placeLight() = snap("devices_last_seen", false) { Page(place) }
    @Test fun placeDark() = snap("devices_last_seen", true) { Page(place) }
    @Test fun timeOnlyLight() = snap("devices_last_seen_time_only", false) { Page(timeOnly) }
    @Test fun timeOnlyDark() = snap("devices_last_seen_time_only", true) { Page(timeOnly) }

    @Test fun theConnectedWatchHasNoLastSeenAndTheOtherOneHas() {
        composeRule.setContent { Page(place) }
        composeRule.onNodeWithText("Brussels", substring = true).assertExists()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.device_map)).assertExists()
    }

    @Test fun withoutAPositionTheTimeAndAddPlace() {
        composeRule.setContent { Page(timeOnly) }
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.device_map)).assertDoesNotExist()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.device_add_place)).assertExists()
    }
}
