package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithText
import io.github.excusemi.pulsesquared.ui.settings.AboutContent
import io.github.excusemi.pulsesquared.update.UpdateGroupContent
import org.junit.Test

/** The About page of the builds with the built-in updater (beta, github): the update rows, never a channel row or an install by itself. */
class AboutUpdatesScreenshotTest : ScreenshotTest() {
    private val about = @androidx.compose.runtime.Composable {
        AboutContent("42.9.30", "1.4.2", pluginApi = "0.4.0", updates = {
            UpdateGroupContent("https://cloud.example/s/abc/download?path=/&files=update.json",
                "Up to date (12:04)", ready = true, onSetChannel = {}, onCheckNow = {}, onInstall = {})
        })
    }
    private val aboutStable = @androidx.compose.runtime.Composable {
        AboutContent("42.9.30", "1.4.2", updates = {
            UpdateGroupContent("https://stable.example/update.json", "Up to date (12:04)", ready = false,
                onSetChannel = {}, onCheckNow = {}, onInstall = {})
        })
    }
    /** The github build: a fixed source, no channel row. */
    private val aboutFixed = @androidx.compose.runtime.Composable {
        AboutContent("42.9.30", "1.4.2", updates = {
            UpdateGroupContent("https://api.github.com/repos/ExcuseMi/pulse-squared/releases/latest", "Up to date (12:04)", ready = false,
                onSetChannel = {}, onCheckNow = {}, onInstall = {})
        })
    }

    /** A waiting build with its version and one what's new line of its notes. */
    private val aboutWhatsNew = @androidx.compose.runtime.Composable {
        AboutContent("0.1.8", "1.4.2", updates = {
            UpdateGroupContent("https://api.github.com/repos/ExcuseMi/pulse-squared/releases/latest", "Update 0.1.9 ready", ready = true,
                onSetChannel = {}, onCheckNow = {}, onInstall = {}, version = "0.1.9", whatsNew = "Watch alarms sync faster.")
        })
    }

    @Test(timeout = 120_000) fun aboutWhatsNewLight() = snap("update_hint_about_row", false, content = aboutWhatsNew)
    @Test(timeout = 120_000) @org.robolectric.annotation.Config(qualifiers = "+nl") fun aboutWhatsNewDutch() = snap("update_hint_about_row_nl", false, content = aboutWhatsNew)

    @Test(timeout = 60_000) fun aWaitingBuildShowsItsVersionAndWhatsNew() {
        englishOnly()
        composeRule.setContent { aboutWhatsNew() }
        composeRule.onNodeWithText("Install update 0.1.9").assertExists()
        composeRule.onNodeWithText("New: Watch alarms sync faster.").assertExists()
    }

    @Test fun aboutLight() = snap("settings_about", false, content = about)
    @Test fun aboutDark() = snap("settings_about", true, content = about)
    @Test fun aboutStableLight() = snap("settings_about_stable", false, content = aboutStable)
    @Test fun aboutFixedLight() = snap("settings_about_github", false, content = aboutFixed)
    /** This build's Updates part with a waiting download, named after the build (settings_updates_beta, _github). */
    @Test fun updatesOfThisBuildLight() = snap("settings_updates_${io.github.excusemi.pulsesquared.flavor.Flavor.NAME}", false, content = about)

    @Test fun aboutShowsTheUpdates() {
        englishOnly()
        composeRule.setContent { about() }
        listOf("App version", "42.9.30", "Licences and credits",
            "Check for updates", "Up to date (12:04)", "Install update")
            .forEach { composeRule.onNodeWithText(it, ignoreCase = true).assertExists() }
        // No channel row or address: the channel keeps its value, Remote help can change it.
        composeRule.onNodeWithText("Update channel").assertDoesNotExist()
        composeRule.onNodeWithText("cloud.example", substring = true).assertDoesNotExist()
        // Only a tap installs: no switch for installing by itself.
        composeRule.onNodeWithText("Install updates automatically").assertDoesNotExist()
        composeRule.onNode(androidx.compose.ui.test.isToggleable()).assertDoesNotExist()
    }

    @Test fun noUpdateChannelRowOnTheAppsOwnChannel() {
        englishOnly()
        composeRule.setContent { aboutStable() }
        composeRule.onNodeWithText("Update channel").assertDoesNotExist()
        composeRule.onNodeWithText("Check for updates").assertExists()
    }

    @Test fun aFixedSourceHasNoChannelRow() {
        englishOnly()
        composeRule.setContent { aboutFixed() }
        composeRule.onNodeWithText("Update channel").assertDoesNotExist()
        composeRule.onNodeWithText("Check for updates").assertExists()
        // Where updates come from, per build.
        val from = if (io.github.excusemi.pulsesquared.flavor.Flavor.NAME == "github") "From GitHub releases of this app" else "From the testing channel of this app"
        composeRule.onNodeWithText(from).assertExists()
    }

    private fun englishOnly() = org.junit.Assume.assumeTrue(System.getProperty("shots.locale").isNullOrEmpty())
}
