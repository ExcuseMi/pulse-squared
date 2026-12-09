package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import io.github.excusemi.pulsesquared.session.EntryReason
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.LinkOutages
import io.github.excusemi.pulsesquared.session.Outage
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.SessionState
import io.github.excusemi.pulsesquared.session.WatchSnapshot
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.device.LINK_DAY_TAG
import io.github.excusemi.pulsesquared.ui.devices.DeviceItem
import io.github.excusemi.pulsesquared.ui.devices.DevicesActions
import io.github.excusemi.pulsesquared.ui.devices.DevicesContent
import io.github.excusemi.pulsesquared.ui.devices.DevicesUi
import io.github.excusemi.pulsesquared.ui.devices.WatchSummary
import java.time.LocalDate
import java.time.ZoneId
import org.junit.After
import org.junit.Before
import org.junit.Test

/** The link health: the Watch tab's header while the app reconnects, and the Watches page's line of today's outages. */
class LinkHealthScreenshotTest : ScreenshotTest() {
    private val zone = ZoneId.systemDefault()
    private fun today(h: Int, m: Int) = LocalDate.now().atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private val address = "AA:BB:CC:DD:EE:01"
    private val gbx = DeviceItem("GBX-H5600", address, isLastUsed = true, isAlwaysConnected = true, keepConnected = true, modelName = "CASIO GBX-H5600")
    private val now = today(10, 0)

    @Before fun kept() {
        KeepConnected.resetForTest(address)
        // Bluetooth on and a 24-hour clock, as on a typical phone.
        org.robolectric.Shadows.shadowOf(android.bluetooth.BluetoothAdapter.getDefaultAdapter()).setState(android.bluetooth.BluetoothAdapter.STATE_ON)
        val c = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        android.provider.Settings.System.putString(c.contentResolver, android.provider.Settings.System.TIME_12_24, "24")
    }
    @After fun clear() { LinkOutages.showForTest(emptyList()); KeepConnected.resetForTest() }

    private val down = listOf(Outage(today(0, 40), today(0, 50)), Outage(today(2, 59)))
    private val night = listOf(Outage(today(0, 40), today(0, 50)), Outage(today(2, 59), today(9, 36)), Outage(today(9, 40), today(9, 40) + 3_000))

    private fun header(dark: Boolean) = snap("link_header_reconnecting", dark) {
        LinkOutages.showForTest(down)
        DeviceContent(DeviceUi("CASIO GBX-H5600", 83, connected = false), DeviceLinks())
    }

    private fun watches(dark: Boolean) = snap("link_watches_day", dark) {
        LinkOutages.showForTest(night)
        DevicesContent(DevicesUi(
            devices = listOf(gbx),
            summaries = mapOf(address to WatchSummary(battery = 83, lastSyncMs = now - 4 * 60_000, stepsToday = 6420)),
            session = SessionState(phase = SessionPhase.Ready(EntryReason.BACKGROUND), watch = WatchSnapshot(address = address)),
            kept = setOf(address),
            nowMs = now,
        ), DevicesActions())
    }

    @Test fun headerLight() = header(false)
    @Test fun headerDark() = header(true)
    @Test fun watchesLight() = watches(false)
    @Test fun watchesDark() = watches(true)

    @Test fun theHeaderSaysSinceWhenItReconnects() {
        LinkOutages.showForTest(down)
        composeRule.setContent { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, connected = false), DeviceLinks()) }
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.link_status_reconnecting, "02:59")).assertExists()
    }

    @Test fun theWatchesPageCountsTheLongOutagesOnly() {
        LinkOutages.showForTest(night)
        composeRule.setContent {
            DevicesContent(DevicesUi(devices = listOf(gbx), kept = setOf(address), nowMs = now), DevicesActions())
        }
        composeRule.onNodeWithTag(LINK_DAY_TAG, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.link_duration_h_min, 6, 37), substring = true, useUnmergedTree = true).assertExists()
    }
}
