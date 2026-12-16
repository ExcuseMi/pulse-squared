package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.MainTopActions
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.SETTINGS_ACTION_TAG
import io.github.excusemi.pulsesquared.flavor.DevicesUpdate
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.ui.design.LocalHostedBack
import io.github.excusemi.pulsesquared.ui.design.LocalTopStatus
import io.github.excusemi.pulsesquared.ui.design.NEW_DOT_TAG
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.devices.DeviceItem
import io.github.excusemi.pulsesquared.ui.devices.DevicesActions
import io.github.excusemi.pulsesquared.ui.devices.DevicesContent
import io.github.excusemi.pulsesquared.ui.devices.DevicesUi
import io.github.excusemi.pulsesquared.ui.devices.WatchChip
import io.github.excusemi.pulsesquared.ui.settings.SettingsContent
import io.github.excusemi.pulsesquared.ui.settings.SettingsUi
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The quiet hint of a new version: a small accent dot on App settings in the top bar and on its About row (no
 * notification, dialog or banner), and the update row with its version and one what's new line.
 */
class UpdateHintScreenshotTest : ScreenshotTest() {
    private fun bar(newUpdate: Boolean) = @androidx.compose.runtime.Composable {
        CompositionLocalProvider(LocalHostedBack provides true, LocalTopStatus provides { WatchChip(WatchStatus.CONNECTED, onClick = {}) }) {
            SwScreen("CASIO GBX-H5600", onRefresh = {}, actions = { MainTopActions(newUpdate = newUpdate) {} }) {}
        }
    }
    private val settings = @androidx.compose.runtime.Composable { SettingsContent(SettingsUi(pluginSummary = "2 on"), newUpdate = true) }
    private val toAbout: () -> Unit = { composeRule.onNodeWithTag("settings-about").performScrollTo() }

    private val gmw = DeviceItem("GMW-B5000", "AA:BB:CC:DD:EE:09", isLastUsed = true, modelName = "CASIO GMW-B5000", supported = false)
    private val devices = @androidx.compose.runtime.Composable {
        DevicesContent(DevicesUi(devices = listOf(gmw), nowMs = 1_795_551_600_000L,
            update = DevicesUpdate("0.1.9", "Update 0.1.9 ready", "Watch alarms sync faster.")), DevicesActions(openAbout = {}))
    }

    @Test(timeout = 120_000) fun topBarDotLight() = snap("update_hint_topbar", false, content = bar(true))
    @Test(timeout = 120_000) fun topBarDotDark() = snap("update_hint_topbar", true, content = bar(true))
    @Test(timeout = 120_000) @Config(qualifiers = "+nl") fun topBarDotDutch() = snap("update_hint_topbar_nl", false, content = bar(true))
    @Test(timeout = 120_000) fun settingsAboutDotLight() = snap("update_hint_settings_about", false, before = toAbout, content = settings)
    @Test(timeout = 120_000) @Config(qualifiers = "+nl") fun settingsAboutDotDutch() = snap("update_hint_settings_about_nl", false, before = toAbout, content = settings)
    @Test(timeout = 120_000) fun devicesWhatsNewLight() = snap("update_hint_devices_row", false, content = devices)
    @Test(timeout = 120_000) @Config(qualifiers = "+nl") fun devicesWhatsNewDutch() = snap("update_hint_devices_row_nl", false, content = devices)

    @Test(timeout = 60_000) fun theDotShowsOnlyForAnUnseenVersion() {
        var unseen by androidx.compose.runtime.mutableStateOf(true)
        composeRule.setContent { CompositionLocalProvider(LocalHostedBack provides true) { SwScreen("x", actions = { MainTopActions(newUpdate = unseen) {} }) {} } }
        composeRule.onNodeWithTag(NEW_DOT_TAG, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag(SETTINGS_ACTION_TAG).assertExists()
        unseen = false
        composeRule.onNodeWithTag(NEW_DOT_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    /** With the dot App settings opens About (its Version group with the update on top); without it the settings list. */
    @Test(timeout = 60_000) fun theGearOpensAboutWhileTheDotShows() {
        var unseen by androidx.compose.runtime.mutableStateOf(true)
        val opened = mutableListOf<String>()
        composeRule.setContent { CompositionLocalProvider(LocalHostedBack provides true) { SwScreen("x", actions = { MainTopActions(newUpdate = unseen) { opened += it } }) {} } }
        composeRule.onNodeWithTag(SETTINGS_ACTION_TAG).performClick()
        unseen = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SETTINGS_ACTION_TAG).performClick()
        org.junit.Assert.assertEquals(listOf(io.github.excusemi.pulsesquared.Screens.About.route, io.github.excusemi.pulsesquared.Screens.Settings.route), opened)
    }

    @Test(timeout = 60_000) fun theRowShowsWhatsNew() {
        composeRule.setContent { devices() }
        composeRule.onNodeWithText(str(R.string.device_update_ready, "0.1.9")).assertExists()
        composeRule.onNodeWithText(str(R.string.update_whats_new, "Watch alarms sync faster.")).assertExists()
    }
}
