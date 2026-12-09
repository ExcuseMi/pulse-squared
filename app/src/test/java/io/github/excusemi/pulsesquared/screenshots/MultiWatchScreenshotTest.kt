package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import io.github.excusemi.pulsesquared.MainBottomBar
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.mainTabs
import io.github.excusemi.pulsesquared.session.EntryReason
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.SessionState
import io.github.excusemi.pulsesquared.session.WatchSnapshot
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.ui.design.LocalTopStatus
import io.github.excusemi.pulsesquared.ui.devices.DeviceItem
import io.github.excusemi.pulsesquared.ui.devices.DevicesActions
import io.github.excusemi.pulsesquared.ui.devices.DevicesContent
import io.github.excusemi.pulsesquared.ui.devices.DevicesUi
import io.github.excusemi.pulsesquared.ui.devices.WatchChip
import io.github.excusemi.pulsesquared.ui.devices.WatchSummary
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Several watches: the Devices cards with each watch's own status and role, the header chip with the count of the
 * others, and the bottom bar of a watch without health data (a GMW-B5000: the Watch tab only).
 */
class MultiWatchScreenshotTest : ScreenshotTest() {
    private val now = 1_795_551_600_000L
    private val gbx = DeviceItem("GBX-H5600", "AA:BB:CC:DD:EE:01", isLastUsed = true, isAlwaysConnected = true, keepConnected = true, modelName = "CASIO GBX-H5600")
    private val gmw = DeviceItem("GMW-B5000", "AA:BB:CC:DD:EE:03", isLastUsed = false, isAlwaysConnected = false, keepConnected = false, modelName = "CASIO GMW-B5000")
    private val ui = DevicesUi(
        devices = listOf(gbx, gmw),
        summaries = mapOf(
            gbx.address to WatchSummary(battery = 83, lastSyncMs = now - 4 * 60_000, stepsToday = 6420),
            gmw.address to WatchSummary(battery = 60, lastSyncMs = now - 3 * 3_600_000, stepsToday = null),
        ),
        session = SessionState(phase = SessionPhase.Ready(EntryReason.BACKGROUND), watch = WatchSnapshot(address = gbx.address)),
        kept = setOf(gbx.address),
        nowMs = now,
        sessions = mapOf(gbx.address to SessionState(phase = SessionPhase.Ready(EntryReason.BACKGROUND), watch = WatchSnapshot(address = gbx.address))),
        roles = mapOf(gbx.address to R.string.multi_role_always, gmw.address to R.string.multi_role_when_asked),
    )

    @Composable private fun Page() = CompositionLocalProvider(LocalTopStatus provides { WatchChip(WatchStatus.CONNECTED, onClick = {}, others = 1) }) {
        DevicesContent(ui, DevicesActions())
    }

    @Composable private fun NoHealthBar() = Column { MainBottomBar(mainTabs(io.github.excusemi.pulsesquared.TabCaps(health = false, worldCities = true, alarmCount = 5)), Screens.Device.route) {} }

    @Test fun cardsLight() = snap("multi_devices", false) { Page() }
    @Test fun cardsDark() = snap("multi_devices", true) { Page() }
    @Test @Config(qualifiers = "+nl") fun cardsDutch() = snap("multi_devices_nl", false) { Page() }
    // The chip's watch picker with the GMW-B5000 shown: one tap to the GBX, the Battery page and the Watches page.
    @Composable private fun Picker() = io.github.excusemi.pulsesquared.ui.devices.WatchPicker(listOf(
        io.github.excusemi.pulsesquared.ui.devices.PickerWatch(gbx.address, gbx.name, WatchStatus.CONNECTED, 83),
        io.github.excusemi.pulsesquared.ui.devices.PickerWatch(gmw.address, gmw.name, WatchStatus.NOT_CONNECTED, 12),
    ), gmw.address, onPick = {}, onBattery = {}, onAllWatches = {})
    @Test fun pickerLight() = snap("multi_picker", false) { Picker() }
    @Test fun pickerDark() = snap("multi_picker", true) { Picker() }
    @Test @Config(qualifiers = "+nl") fun pickerDutch() = snap("multi_picker_nl", false) { Picker() }
    @Test fun noHealthBarLight() = snap("multi_bar_no_health", false) { NoHealthBar() }
    @Test @Config(qualifiers = "+nl") fun noHealthBarDutch() = snap("multi_bar_no_health_nl", false) { NoHealthBar() }

    @Composable private fun Features() = io.github.excusemi.pulsesquared.ui.devices.WatchFeatureRows(
        io.github.excusemi.pulsesquared.ui.devices.WatchFeatureIds.ALL.mapIndexed { i, (id, label) -> Triple(id, label, i != 1) },
    ) { _, _ -> }

    @Test fun featuresLight() = snap("multi_features", false) { Features() }
    @Test @Config(qualifiers = "+nl") fun featuresDutch() = snap("multi_features_nl", false) { Features() }
}
