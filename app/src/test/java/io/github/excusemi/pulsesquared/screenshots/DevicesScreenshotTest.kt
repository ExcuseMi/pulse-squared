package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onNodeWithText
import java.time.LocalDate
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.session.EntryReason
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.SessionState
import io.github.excusemi.pulsesquared.session.WatchSnapshot
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.ui.devices.DeviceItem
import io.github.excusemi.pulsesquared.ui.devices.DeviceOptions
import io.github.excusemi.pulsesquared.ui.devices.DevicesActions
import io.github.excusemi.pulsesquared.ui.devices.DevicesContent
import io.github.excusemi.pulsesquared.ui.devices.DevicesUi
import io.github.excusemi.pulsesquared.ui.devices.PairingHelp
import io.github.excusemi.pulsesquared.ui.devices.WatchChip
import io.github.excusemi.pulsesquared.ui.devices.WatchSummary
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import io.github.excusemi.pulsesquared.ui.health.HealthState
import org.junit.Test

/** The Devices page (landing): first start, the pairing help, two known watches, the options; Today while not connected. */
class DevicesScreenshotTest : ScreenshotTest() {
    private val now = 1_795_551_600_000L
    private val gbx = DeviceItem("GBX-H5600", "AA:BB:CC:DD:EE:01", isLastUsed = true, isAlwaysConnected = true, keepConnected = true, modelName = "CASIO GBX-H5600")
    private val dw = DeviceItem("Running watch", "AA:BB:CC:DD:EE:02", isLastUsed = false, isAlwaysConnected = true, keepConnected = true, modelName = "CASIO DW-H5600")
    private val two = DevicesUi(
        devices = listOf(gbx, dw),
        summaries = mapOf(
            gbx.address to WatchSummary(battery = 83, lastSyncMs = now - 4 * 60_000, stepsToday = 6420),
            dw.address to WatchSummary(battery = 17, lastSyncMs = now - 26 * 3_600_000, stepsToday = null),
        ),
        session = SessionState(phase = SessionPhase.Ready(EntryReason.BACKGROUND), watch = WatchSnapshot(address = gbx.address)),
        kept = setOf(gbx.address, dw.address),
        nowMs = now,
    )
    private val icons: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        IconButton(onClick = {}) { Icon(Icons.Filled.Extension, "Integrations") }
        IconButton(onClick = {}) { Icon(Icons.Filled.Settings, "Settings") }
    }

    @Composable private fun Page(ui: DevicesUi) = DevicesContent(ui, DevicesActions(), icons)

    @Test fun welcomeLight() = snap("devices_welcome", false) { Page(DevicesUi()) }
    @Test fun welcomeDark() = snap("devices_welcome", true) { Page(DevicesUi()) }
    // After the first connection: the card reads by itself.
    private val firstRead = DevicesUi(devices = listOf(gbx), session = two.session, reading = setOf(gbx.address), nowMs = now)
    @Test fun firstReadLight() = snap("devices_first_read", false) { Page(firstRead) }
    @Test fun firstReadDark() = snap("devices_first_read", true) { Page(firstRead) }
    // The "?" sheet's content: a known GBX-H5600 (guide, prefilled module) and no known watch (the field only).
    @Composable private fun Help(name: String) = Column(Modifier.fillMaxWidth().padding(16.dp)) { PairingHelp(watchName = name) }
    @Test fun helpLight() = snap("devices_pairing_help", false) { Help("CASIO GBX-H5600") }
    @Test fun helpDark() = snap("devices_pairing_help", true) { Help("CASIO GBX-H5600") }
    @Test fun helpUnknownLight() = snap("devices_pairing_help_unknown", false) { Help("") }
    @Test fun helpUnknownDark() = snap("devices_pairing_help_unknown", true) { Help("") }
    // The connection notification is under a kept watch's menu, not on the page; the card's tip only after many drops today.
    @Composable private fun WithConnection() = Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        DeviceOptions(gbx, onKeepConnected = {}, onRename = {}, onRemove = {}, connection = {
            io.github.excusemi.pulsesquared.ui.settings.ConnectionNotificationContent(false, false, io.github.excusemi.pulsesquared.R.string.conn_reason_off, {}, {})
        })
        io.github.excusemi.pulsesquared.ui.device.LinkTipContent(4, Modifier.padding(16.dp)) {}
    }
    @Test fun connectionLight() = snap("devices_connection", false) { WithConnection() }
    @Test fun connectionDark() = snap("devices_connection", true) { WithConnection() }
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun connectionNl() = snap("devices_connection_nl", false) { WithConnection() }

    @Test fun theTipShowsOnlyAfterManyDropsWithTheNotificationOff() {
        org.junit.Assert.assertFalse(io.github.excusemi.pulsesquared.ui.device.LinkTips.show(2, notificationOn = false))
        org.junit.Assert.assertTrue(io.github.excusemi.pulsesquared.ui.device.LinkTips.show(3, notificationOn = false))
        org.junit.Assert.assertFalse(io.github.excusemi.pulsesquared.ui.device.LinkTips.show(5, notificationOn = true))
    }

    /** The Watches page has no Connection section; a watch that connects only when asked has no connection rows in its menu. */
    @Test fun noConnectionSectionOnThePageAndOnlyForKeptWatches() {
        composeRule.setContent { Page(two) }
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.settings2_conn_notif)).assertDoesNotExist()
    }

    @Test fun aWatchThatDoesNotKeepConnectedHasNoConnectionRows() {
        composeRule.setContent {
            DeviceOptions(DeviceItem("ECB-2000", "AA:BB:CC:DD:EE:03", isLastUsed = false, isAlwaysConnected = true, keepConnected = false, modelName = "CASIO ECB-2000"),
                onKeepConnected = {}, onRename = {}, onRemove = {}, connection = { androidx.compose.material3.Text("connection rows") })
        }
        composeRule.onNodeWithText("connection rows").assertDoesNotExist()
    }

    @Test fun aKeptWatchHasTheConnectionRows() {
        composeRule.setContent { DeviceOptions(gbx, onKeepConnected = {}, onRename = {}, onRemove = {}, connection = { androidx.compose.material3.Text("connection rows") }) }
        composeRule.onNodeWithText("connection rows").assertExists()
    }
    @Test fun twoLight() = snap("devices_two_watches", false) { Page(two) }
    @Test fun twoDark() = snap("devices_two_watches", true) { Page(two) }

    @Composable private fun Options() = Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        DeviceOptions(gbx, onKeepConnected = {}, onRename = {}, onRemove = {})
        // The H5600 family above has no switch (always on); another always-connected model keeps it.
        DeviceOptions(DeviceItem("ECB-2000", "AA:BB:CC:DD:EE:03", isLastUsed = false, isAlwaysConnected = true, keepConnected = false, modelName = "CASIO ECB-2000"),
            onKeepConnected = {}, onRename = {}, onRemove = {})
    }
    @Test fun optionsLight() = snap("devices_options", false) { Options() }
    @Test fun optionsDark() = snap("devices_options", true) { Options() }

    // Today of the opened watch while it is not connected: the stored day, the chip in the top bar.
    private val today = LocalDate.of(2026, 11, 24)
    private val stored = TodayModel.of(
        HealthState(), 83, emptyList(), null,
        (0 until 14).map { b -> DayRow(today.minusDays(b.toLong()).toString(), steps = 4000 + (b * 1373) % 7000, distanceM = 4700, kcal = 312, activeMin = 48, hrRest = 52 + b % 6, hrMin = 47, hrMax = 120 + (b * 7) % 40) },
        today.atTime(15, 0),
    )
    @Composable private fun Today(status: WatchStatus) =
        androidx.compose.runtime.CompositionLocalProvider(io.github.excusemi.pulsesquared.ui.design.LocalTopStatus provides { WatchChip(status, onClick = {}) }) {
            TodayContent(stored, today = today, actions = icons)
        }
    @Test fun todayOfflineLight() = snap("today_not_connected", false) { Today(WatchStatus.NOT_CONNECTED) }
    @Test fun todayOfflineDark() = snap("today_not_connected", true) { Today(WatchStatus.NOT_CONNECTED) }
    @Test fun todayWaitingLight() = snap("today_waiting", false) { Today(WatchStatus.WAITING) }
    @Test fun todayWaitingDark() = snap("today_waiting", true) { Today(WatchStatus.WAITING) }
}
