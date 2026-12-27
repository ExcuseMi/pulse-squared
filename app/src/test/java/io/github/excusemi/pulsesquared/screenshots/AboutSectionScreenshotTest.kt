package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.plugin.api.UserPluginRow
import io.github.excusemi.pulsesquared.plugins.FakePlugin
import io.github.excusemi.pulsesquared.plugins.ui.PluginsContent
import io.github.excusemi.pulsesquared.plugins.ui.ConnectionsCard
import io.github.excusemi.pulsesquared.plugins.ui.PluginRow
import io.github.excusemi.pulsesquared.plugins.ui.UserRow
import io.github.excusemi.pulsesquared.ui.settings.AboutContent
import io.github.excusemi.pulsesquared.ui.settings.SettingsContent
import io.github.excusemi.pulsesquared.ui.settings.SettingsLinks
import io.github.excusemi.pulsesquared.ui.settings.SettingsUi
import io.github.excusemi.pulsesquared.ui.settings.TroubleshootingContent
import org.junit.Assert.assertEquals
import io.github.excusemi.pulsesquared.plugin.jsruntime.RuntimePage
import org.junit.Test

/**
 * App settings and the pages it leads to: Units, Clock, Language; Background sync; Days off; You; Your data; About and
 * updates with Troubleshooting; the About page (versions and licences; the update rows of the builds with the
 * built-in updater are in AboutUpdatesScreenshotTest),
 * Troubleshooting (App log, sending logs), and the Connections and Plugins pages (now under Routines).
 */
class AboutSectionScreenshotTest : ScreenshotTest() {
    private val ha = io.github.excusemi.pulsesquared.plugin.homeassistant.HomeAssistantPlugin()
    private val missing = io.github.excusemi.pulsesquared.plugins.Unmet(
        "Needs Tasker, MacroDroid or Automate", io.github.excusemi.pulsesquared.plugins.DependencyAction.Install("https://play.google.com/store/apps/details?id=x"),
    )
    private val rows = listOf(
        PluginRow("home_assistant_mqtt", ha, "On, connected", on = true),
        PluginRow("hc", FakePlugin(id = "hc", name = "Health Connect"), "Off", on = false),
        PluginRow("tasker", FakePlugin(id = "tasker", name = "Tasker"), missing.reason, on = false, unmet = missing),
    )
    private val users = listOf(UserRow("jsruntime", UserPluginRow("trmnl", "TRMNL", "On", true), official = true))

    /** The About section without its update rows. */
    private val about = @androidx.compose.runtime.Composable {
        AboutContent("42.9.30", "1.4.2", pluginApi = "0.4.0")
    }

    private val settings = @androidx.compose.runtime.Composable {
        SettingsContent(SettingsUi(15, listOf("Home Assistant", "Health Connect"), false, "2 on"),
            links = SettingsLinks(profile = {}),
            data = { io.github.excusemi.pulsesquared.ui.settings.DataTransferRows({}, {}, {}, {}) },
            freeDays = { io.github.excusemi.pulsesquared.ui.settings.FreeDaysRow(io.github.excusemi.pulsesquared.notifications.WeekendWindow(), true, null, java.time.LocalDate.of(2026, 11, 27)) {} })
    }

    private val troubleshooting = @androidx.compose.runtime.Composable {
        TroubleshootingContent()
    }

    @Test fun settingsLight() = snap("settings_screen", false, content = settings)
    @Test fun settingsDark() = snap("settings_screen", true, content = settings)
    @Test fun aboutLight() = snap("settings_about_no_updater", false, content = about)
    @Test fun troubleshootingLight() = snap("settings_troubleshooting", false, content = troubleshooting)
    @Test fun troubleshootingDark() = snap("settings_troubleshooting", true, content = troubleshooting)
    @Test fun pluginsToolsLight() = snap("plugins_tools", false) { PluginsContent(rows, host = "jsruntime") }
    @Test fun pluginsToolsDark() = snap("plugins_tools", true) { PluginsContent(rows, host = "jsruntime") }

    @Test fun aboutShowsTheVersionAndTheCredits() {
        englishOnly()
        composeRule.setContent { about() }
        listOf("App version", "42.9.30", "Licences and credits", "Tide data")
            .forEach { composeRule.onNodeWithText(it, ignoreCase = true).assertExists() }
        composeRule.onNodeWithText("TICON-4", substring = true).assertExists()
        // One tier: the watches the app works with, and where to go for the rest.
        listOf("Watches", "Supported", "DW-H5600, GBX-H5600, GM-H5600", "Other models").forEach { composeRule.onNodeWithText(it, ignoreCase = true).assertExists() }
        listOf("Fully supported", "Probably works").forEach { composeRule.onNodeWithText(it, ignoreCase = true).assertDoesNotExist() }
        composeRule.onNodeWithText("Use G-Shock Smart Sync", substring = true).assertExists()
        // The library's version is a row of its own (no "Details" fold); the plugin interface's beside it, for plugin makers.
        composeRule.onNodeWithTag("about-details").assertDoesNotExist()
        listOf("Library version", "1.4.2", "Plugin interface", "0.4.0").forEach { composeRule.onNodeWithText(it).assertExists() }
        // The App log is under Troubleshooting.
        listOf("App log", "Troubleshooting", "Back up", "Connection notification").forEach { composeRule.onNodeWithText(it).assertDoesNotExist() }
    }

    /** The public builds: the App log only (the testing build adds its sharing rows, TroubleshootingUploadScreenshotTest). */
    @Test fun troubleshootingHasTheLog() {
        englishOnly()
        composeRule.setContent { TroubleshootingContent() }
        composeRule.onNodeWithTag("troubleshooting-app-log").assertExists()
        composeRule.onNodeWithText("Update channel").assertDoesNotExist()
    }

    private val preview = @androidx.compose.runtime.Composable {
        val m = io.github.excusemi.pulsesquared.backup.ArchiveManifest(1, "0.1.42", 1_764_096_000_000L, listOf(
            io.github.excusemi.pulsesquared.backup.ArchiveWatch("gshock-aabbccddeeff", "Orange", 212, 180, 14, "2026-04-27", "2026-11-24"),
            io.github.excusemi.pulsesquared.backup.ArchiveWatch("gshock-112233445566", null, 3, 0, 0, "2026-11-20", "2026-11-22"),
        ), 148, 1, listOf("home_assistant_mqtt: ha.token", "jsruntime: calendar.link.l1.secret_url", "jsruntime: calendar.link.l2.secret_url", "trmnl: url", "message_secrets: talk.password"))
        io.github.excusemi.pulsesquared.ui.settings.ImportPreviewDialog(io.github.excusemi.pulsesquared.backup.AppDataContent(m, emptyMap(), emptyMap()), {}, {})
    }
    @Test fun importPreviewLight() = snap("settings_import_preview", false, content = preview)
    @Test @org.robolectric.annotation.Config(qualifiers = "de-w360dp-h900dp-420dpi") fun importPreviewGerman() = snap("settings_import_preview_de", false, content = preview)
    @Test fun importPreviewDark() = snap("settings_import_preview", true, content = preview)

    /** The sections in their order; the connection notification and the battery are not here (Watches, Battery). */
    @Test fun settingsHasItsSectionsInOrder() {
        englishOnly()
        composeRule.setContent { settings() }
        val order = listOf("Units", "Background sync", "DAYS OFF", "YOU", "YOUR DATA", "ABOUT AND UPDATES", "Troubleshooting")
        val top = order.associateWith { composeRule.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(order, order.sortedBy { top.getValue(it) })
        listOf("Units", "Clock", "Language", "Weekends and holidays", "Profile and goals", "Back up", "Restore", "Export", "About", "Background sync", "Troubleshooting")
            .forEach { composeRule.onNodeWithText(it).performScrollTo().assertExists() }
        // Calendars, places, connections and plugins are under Routines now; the update channel in About only.
        listOf("Connection notification", "Watch battery", "App log", "Manage calendars", "Home Assistant", "Tasker", "My plugins", "Phone events",
            "Build your own", "Export history", "Export workouts", "ADVANCED").forEach { composeRule.onNodeWithText(it).assertDoesNotExist() }
        assertEquals("no switch on Settings", 0, composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
    }

    /** Each connection opens its own page by its id. */
    @Test fun connectionsOpenTheirPages() {
        val opened = mutableListOf<String>()
        composeRule.setContent { ConnectionsCard(rows, { opened += it }) }
        composeRule.onNodeWithTag("plugin:home_assistant_mqtt").performClick()
        composeRule.onNodeWithTag("plugin:tasker").performClick()
        assertEquals(listOf("home_assistant_mqtt", "tasker"), opened)
    }

    /** Plugins: Add a plugin and where plugins come from, plainly; no Advanced and no interface version (that is in About). */
    @Test fun pluginsOpenTheRuntimePages() {
        englishOnly()
        val opened = mutableListOf<String>()
        composeRule.setContent { PluginsContent(rows, users = users, host = "jsruntime", onOpenUser = { _, id -> opened += id }) }
        listOf("ADVANCED", "Show", "Plugin interface").forEach { composeRule.onNodeWithText(it).assertDoesNotExist() }
        listOf("add:jsruntime", "sources:jsruntime").forEach { composeRule.onNodeWithTag(it).performScrollTo().performClick() }
        composeRule.onNodeWithTag("tools:jsruntime").assertDoesNotExist()
        assertEquals(listOf(RuntimePage.ADD.id, RuntimePage.SOURCES.id), opened)
        // The app maker's ready-made JS plugin is a plugin; the connections are not listed here.
        composeRule.onNodeWithTag("user:trmnl").performScrollTo().assertExists()
        composeRule.onNodeWithText("Where plugins come from").assertExists()
    }

    /** These check the English texts; a run in another language (-PshotsLocale) records the screens only. */
    private fun englishOnly() = org.junit.Assume.assumeTrue(System.getProperty("shots.locale").isNullOrEmpty())
}
