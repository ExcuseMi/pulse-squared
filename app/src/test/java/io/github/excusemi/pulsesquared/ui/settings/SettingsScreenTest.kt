package io.github.excusemi.pulsesquared.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Settings in the shared components: General (Units as one choice for the app and the watch, Language, Background
 * sync), Days off, Plugins (My plugins, Phone events, Build your own), About (About, Troubleshooting). No connection
 * notification (it is on the Watches page), no App log row (Troubleshooting), no plugin named in the texts.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class SettingsScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(ui: SettingsUi) = rule.setContent { PulseSquaredTheme { SettingsContent(ui) } }

    /** For the whole app: units, clock, language, background sync; Troubleshooting beside About. No Advanced fold. */
    @Test
    fun theSectionsAndRowsAreTheSharedOnes() {
        show(SettingsUi(pluginSummary = "2 on"))
        listOf("ABOUT AND UPDATES", "Units", "Kilometres", "Clock", "Language", "About", "Background sync", "15 min", "Troubleshooting")
            .forEach { rule.onNodeWithText(it).performScrollTo().assertExists() }
        listOf("ADVANCED", "Show", "STAYING CONNECTED", "Connection notification", "App log", "Distance in miles", "60 min",
            "My plugins", "Build your own", "Phone events", "PLUGINS", "CONNECTIONS")
            .forEach { rule.onNodeWithText(it).assertDoesNotExist() }
        assertEquals("no switch on Settings", 0, rule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
    }

    /** Calendars are found in App settings too (Places and links), besides Routines > Notifications. */
    @Test
    fun calendarsAreInAppSettings() {
        var opened = 0
        rule.setContent { PulseSquaredTheme { SettingsContent(SettingsUi(), links = SettingsLinks(calendars = { opened++ })) } }
        rule.onNodeWithTag("settings-calendars").performScrollTo().performClick()
        assertEquals(1, opened)
    }

    /** Activity is the first row of App settings (the top bar has no icon for it). */
    @Test
    fun activityIsTheFirstRow() {
        var opened = 0
        rule.setContent { PulseSquaredTheme { SettingsContent(SettingsUi(), links = SettingsLinks(activity = { opened++ })) } }
        rule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.settings.SETTINGS_ACTIVITY_TAG).performClick()
        assertEquals(1, opened)
    }

    /** Profile and goals is under You, only where the watch has health data (the top bar has no icon for it). */
    @Test
    fun profileIsUnderYou() {
        var opened = 0
        rule.setContent { PulseSquaredTheme { SettingsContent(SettingsUi(), links = SettingsLinks(profile = { opened++ })) } }
        rule.onNodeWithText("YOU").assertExists()
        rule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.settings.SETTINGS_PROFILE_TAG).performScrollTo().performClick()
        assertEquals(1, opened)
    }

    @Test
    fun withoutHealthDataThereIsNoProfile() {
        show(SettingsUi())
        rule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.settings.SETTINGS_PROFILE_TAG).assertDoesNotExist()
    }

    /** About and Troubleshooting open their pages. */
    @Test
    fun theLinksOpenTheirPages() {
        val opened = mutableListOf<String>()
        rule.setContent { PulseSquaredTheme { SettingsContent(SettingsUi(), links = SettingsLinks(about = { opened += "about" }, troubleshooting = { opened += "trouble" })) } }
        listOf("settings-about", "settings-troubleshooting").forEach { rule.onNodeWithTag(it).performScrollTo().performClick() }
        assertEquals(listOf("about", "trouble"), opened)
    }

    @Test
    fun theReadSaysWhichPluginsGetTheData() {
        var ui by androidx.compose.runtime.mutableStateOf(SettingsUi(receivers = listOf("Home Assistant", "Health Connect")))
        rule.setContent { PulseSquaredTheme { SettingsContent(ui) } }
        rule.onNodeWithText("Goes to: Home Assistant, Health Connect").assertExists()
        rule.onNodeWithText("Every 15 minutes while the watch is connected. New data is stored in the app and shared with your connections.").assertExists()
        ui = SettingsUi()
        rule.waitForIdle()
        rule.onNodeWithText("No connection uses it").assertExists()
    }

    @Test
    fun theUnitIsAChoiceThatShowsItsValues() {
        var miles: Boolean? = null
        rule.setContent { PulseSquaredTheme { SettingsContent(SettingsUi(), onMiles = { miles = it }) } }
        rule.onNodeWithText("Units").performClick()
        rule.onNodeWithText("Miles").performClick()
        rule.waitForIdle()
        assertEquals(true, miles)
    }

    /** No plugin is named in the settings texts: the plugins that get data come from the plugins that are on. */
    @Test
    fun settingsTextsNameNoPlugin() {
        val names = File("../plugins").walkTopDown().filter { it.extension == "kt" }
            .flatMap { f -> Regex("""override val name = "([^"]+)"""").findAll(f.readText()).map { it.groupValues[1] } }
            .toSet() + "Home Assistant"
        assertTrue("plugin names found: $names", names.size >= 4)
        val dir = File("src/main/java/io/github/excusemi/pulsesquared/ui/settings")
        val found = listOf("SettingsScreen.kt", "BackgroundReadCard.kt", "ConnectionNotificationCard.kt", "WatchUnits.kt").flatMap { f ->
            File(dir, f).readLines().mapIndexedNotNull { i, l -> names.firstOrNull { it in l }?.let { "$f:${i + 1}: $it" } }
        }
        assertEquals("settings texts that name a plugin", emptyList<String>(), found)
    }
}
