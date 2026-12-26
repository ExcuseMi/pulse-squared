package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.flavor.AppUpdates
import io.github.excusemi.pulsesquared.flavor.DevicesUpdate
import io.github.excusemi.pulsesquared.ui.devices.DEVICES_MENU_ABOUT_TAG
import io.github.excusemi.pulsesquared.ui.devices.DEVICES_MENU_CHECK_TAG
import io.github.excusemi.pulsesquared.ui.devices.DEVICES_MENU_TAG
import io.github.excusemi.pulsesquared.ui.devices.DEVICES_UPDATE_INSTALL_TAG
import io.github.excusemi.pulsesquared.ui.devices.DEVICES_UPDATE_TAG
import io.github.excusemi.pulsesquared.ui.devices.DeviceItem
import io.github.excusemi.pulsesquared.ui.devices.DevicesActions
import io.github.excusemi.pulsesquared.ui.devices.DevicesContent
import io.github.excusemi.pulsesquared.ui.devices.DevicesUi
import io.github.excusemi.pulsesquared.ui.devices.UNSUPPORTED_UPDATE_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The Devices page without a supported watch still reaches the app's updates: a waiting build as "Update ready" with
 * Install, the menu's Check for updates with its result, About; a refused watch's card says a newer version waits.
 */
class DevicesUpdateScreenshotTest : ScreenshotTest() {
    private val now = 1_795_551_600_000L
    private val gmw = DeviceItem("GMW-B5000", "AA:BB:CC:DD:EE:09", isLastUsed = true, modelName = "CASIO GMW-B5000", supported = false)
    private val ready = DevicesUpdate("0.1.9", "Update 0.1.9 ready")
    private val upToDate = DevicesUpdate(null, "Up to date (12:04)")
    private fun ui(update: DevicesUpdate?, checked: Boolean = false) = DevicesUi(devices = listOf(gmw), nowMs = now, update = update, updateChecked = checked)

    @Test @Config(qualifiers = "nl-w412dp-h915dp-420dpi") fun unsupportedReadyNlLight() =
        snap("devices_update_ready_nl", false) { DevicesContent(ui(ready), DevicesActions(openAbout = {})) }
    @Test fun unsupportedReadyLight() = snap("devices_update_ready", false) { DevicesContent(ui(ready), DevicesActions(openAbout = {})) }
    @Test fun unsupportedReadyDark() = snap("devices_update_ready", true) { DevicesContent(ui(ready), DevicesActions(openAbout = {})) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun upToDateNl360() =
        snap("devices_update_checked_nl_360", false) { DevicesContent(ui(upToDate, checked = true), DevicesActions(openAbout = {})) }

    @Test fun aReadyBuildShowsItsVersionAndInstallsOnATap() {
        var installs = 0
        composeRule.setContent { DevicesContent(ui(ready), DevicesActions(installUpdate = { installs++ })) }
        composeRule.onNodeWithText(str(R.string.device_update_ready, "0.1.9")).assertExists()
        composeRule.onNodeWithTag(DEVICES_UPDATE_INSTALL_TAG).performClick()
        assertEquals(1, installs)
        composeRule.onNodeWithTag(UNSUPPORTED_UPDATE_TAG, useUnmergedTree = true).assertExists()
    }

    /** After the tap: the row says what happens, with a turning circle in place of Install. */
    @Test fun aRunningInstallSaysSo() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { DevicesContent(ui(ready.copy(whatsNew = "Faster.", installing = "Installing...")), DevicesActions()) }
        composeRule.onNodeWithText("Installing...").assertExists()
        composeRule.onNodeWithTag("row-busy", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag(DEVICES_UPDATE_INSTALL_TAG).assertDoesNotExist()
    }

    @Test fun upToDateShowsAfterACheckOnly() {
        composeRule.setContent { DevicesContent(ui(upToDate), DevicesActions()) }
        composeRule.onNodeWithTag(DEVICES_UPDATE_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(UNSUPPORTED_UPDATE_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun theMenuChecksAndTheResultShows() {
        var checks = 0
        var checked by androidx.compose.runtime.mutableStateOf(false)
        composeRule.setContent { DevicesContent(ui(upToDate, checked), DevicesActions(checkUpdate = { checks++; checked = true }, openAbout = {})) }
        composeRule.onNodeWithTag(DEVICES_MENU_TAG).performClick()
        composeRule.onNodeWithTag(DEVICES_MENU_CHECK_TAG).performClick()
        assertEquals(1, checks)
        composeRule.onNodeWithTag(DEVICES_UPDATE_TAG).assertExists()
        composeRule.onNodeWithText("Up to date (12:04)").assertExists()
    }

    @Test fun theMenuOpensAbout() {
        var abouts = 0
        composeRule.setContent { DevicesContent(ui(null), DevicesActions(openAbout = { abouts++ })) }
        composeRule.onNodeWithTag(DEVICES_MENU_TAG).performClick()
        composeRule.onNodeWithTag(DEVICES_MENU_CHECK_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(DEVICES_MENU_ABOUT_TAG).performClick()
        assertEquals(1, abouts)
    }

    /** A build without the updater: no row, no line, no Check for updates; its AppUpdates says nothing. */
    @Test fun noUpdaterBuildShowsNothing() {
        val none = object : AppUpdates {
            override fun start(context: android.content.Context) {}
            override fun onUpdated(context: android.content.Context) {}
        }
        var state: DevicesUpdate? = DevicesUpdate("x", "")
        composeRule.setContent {
            state = none.devicesUpdate()
            DevicesContent(ui(state, checked = true), DevicesActions())
        }
        composeRule.waitForIdle()
        assertNull(state)
        composeRule.onNodeWithTag(DEVICES_UPDATE_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(UNSUPPORTED_UPDATE_TAG, useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag(DEVICES_MENU_TAG).assertDoesNotExist()
    }
}
