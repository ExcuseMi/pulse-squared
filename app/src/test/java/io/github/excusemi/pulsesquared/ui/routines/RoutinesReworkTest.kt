package io.github.excusemi.pulsesquared.ui.routines

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.providers.core.Binding
import io.github.excusemi.pulsesquared.providers.core.SlotKind
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.providers.ui.ActionGroups
import io.github.excusemi.pulsesquared.providers.ui.AddItem
import io.github.excusemi.pulsesquared.providers.ui.NotifyGroup
import io.github.excusemi.pulsesquared.providers.ui.OtherSource
import io.github.excusemi.pulsesquared.providers.ui.SourcesContent
import io.github.excusemi.pulsesquared.providers.ui.SourcesUi
import io.github.excusemi.pulsesquared.providers.ui.notifyGroup
import io.github.excusemi.pulsesquared.ui.device.AutoKind
import io.github.excusemi.pulsesquared.ui.device.AutoRow
import io.github.excusemi.pulsesquared.ui.device.AutoStatus
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.device.WATCH_SETTINGS_ROW_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Routines tab and the pages around it: the counts of each row, the live
 * "Changing by itself" line, Notifications grouped (Weather, Mail and ntfy only once they exist, the connections never
 * as plugins), the trimmed Watch tab, and the words of the action list.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class RoutinesReworkTest {
    @get:Rule
    val rule = createComposeRule()

    private fun binding(id: String, on: Boolean = true, watch: String = "_all") = Binding(id, Trigger(TriggerKind.HOME_ENTERED), watch = watch, on = on)

    @Test fun routinesCountTheOnesOnForThisWatchAndTheButton() {
        val all = listOf(binding("a"), binding("b", on = false), binding("c", watch = "w1"), binding("d", watch = "w2"), binding(Binding.BUTTON))
        assertEquals(2, RoutinesCounts.routinesOn(all, "w1", button = false))
        assertEquals("the watch button is one", 3, RoutinesCounts.routinesOn(all, "w1", button = true))
        assertEquals(1, RoutinesCounts.routinesOn(all, "w3", button = false))
    }

    @Test fun notificationsCountPhoneAppsAsOne() {
        assertEquals(0, RoutinesCounts().notificationsOn)
        assertEquals(1 + 2 + 3, RoutinesCounts(phoneApps = 7, calendarsOn = 2, othersOn = 3).notificationsOn)
        assertEquals(2, RoutinesCounts(phoneApps = null, calendarsOn = 2).notificationsOn)
    }

    @Test fun changingNowListsOnlyWhatIsOn() {
        val rows = listOf(
            AutoRow(AutoKind.FACE, AutoStatus.Face(on = false)),
            AutoRow(AutoKind.HEART_RATE, AutoStatus.Heart(io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode.AUTO)),
            AutoRow(AutoKind.STEP_REMINDER, AutoStatus.Rule(on = true, value = false)),
            AutoRow(AutoKind.HOURLY_SIGNAL, AutoStatus.Rule(on = false)),
        )
        assertEquals(listOf(AutoKind.HEART_RATE, AutoKind.STEP_REMINDER), ChangingNow.active(rows).map { it.kind })
    }

    @Test fun eachSourceHasItsGroupAndConnectionsAreNeverPlugins() {
        fun src(provider: String, plugin: Boolean = false) = OtherSource("$provider/x", "X", "P", false, null, providerId = provider, plugin = plugin)
        assertEquals(NotifyGroup.HEALTH, notifyGroup(src("app:health")))
        // The weather is a plugin now: under From plugins like any other.
        assertEquals(NotifyGroup.PLUGIN, notifyGroup(src("js:weather", plugin = true)))
        assertEquals(NotifyGroup.MAIL, notifyGroup(src("app:email")))
        assertEquals(NotifyGroup.NTFY, notifyGroup(src("app:ntfy")))
        assertEquals(NotifyGroup.ROUTINES, notifyGroup(src("app:automations")))
        assertEquals(NotifyGroup.CONNECTION, notifyGroup(src("plugin:home_assistant_mqtt", plugin = true)))
        assertEquals(NotifyGroup.CONNECTION, notifyGroup(src("plugin:tasker", plugin = true)))
        assertEquals(NotifyGroup.PLUGIN, notifyGroup(src("js:github", plugin = true)))
    }

    @Test fun aGroupWithOneActionOfItsOwnNameSaysTheNameOnce() {
        val tasker = listOf(AddItem("plugin:tasker", "Tasker", "Tasker"))
        assertNull(ActionGroups.heading("plugin:tasker", tasker, "Watch and phone"))
        val ha = listOf(AddItem("plugin:ha", "Home Assistant", "Turn on a scene"))
        assertEquals("Home Assistant", ActionGroups.heading("plugin:ha", ha, "Watch and phone"))
        val two = listOf(AddItem("plugin:x", "X", "X"), AddItem("plugin:x", "X", "Other"))
        assertEquals("X", ActionGroups.heading("plugin:x", two, "Watch and phone"))
        assertEquals("Watch and phone", ActionGroups.heading(ActionGroups.APP, listOf(AddItem("app", "", "Buzz the watch")), "Watch and phone"))
    }

    private val ui = RoutinesUi(
        model = "GBX-H5600", watchName = "CASIO GBX-H5600",
        counts = RoutinesCounts(phoneApps = 3, calendarsOn = 2, othersOn = 1, routinesOn = 2, slotKinds = listOf(SlotKind.FACE, SlotKind.TIDE_PORT), phoneEventsOn = 0),
        changing = listOf(AutoRow(AutoKind.STEP_REMINDER, AutoStatus.Rule(on = true, value = true)), AutoRow(AutoKind.HOURLY_SIGNAL, AutoStatus.Rule(on = true, value = false))),
    )

    /** Watch sound, what fills the watch and the test notification are on the Watch tab, not here. */
    @Test fun watchThingsAreNotOnRoutines() {
        rule.setContent { RoutinesContent(ui) }
        rule.onNodeWithText("Watch sound and vibration").assertDoesNotExist()
        rule.onNodeWithText("Watch face, tide ports").assertDoesNotExist()
    }

    /** #3: the Routines tab has the routines and the ideas only; the rest is on the Watch tab and in App settings. */
    @Test fun routinesShowsTheRoutinesOnly() {
        val opened = mutableListOf<String>()
        rule.setContent {
            RoutinesContent(ui, RoutinesLinks(auto = { opened += "changing" }), list = io.github.excusemi.pulsesquared.providers.ui.BindingsUi(button = "Press: find my phone"),
                listLinks = io.github.excusemi.pulsesquared.providers.ui.RoutineListLinks(button = { opened += "button" }))
        }
        for (tag in listOf(io.github.excusemi.pulsesquared.providers.ui.BUTTON_ROW_TAG, "${io.github.excusemi.pulsesquared.ui.device.AUTOMATIC_ROW_TAG}-step_reminder")) {
            rule.onNodeWithTag(tag).performScrollTo().performClick()
        }
        assertEquals(listOf("button", "changing"), opened)
        for (w in listOf("Notifications", "Alert patterns", "Places and phone", "Connections", "Plugins", "Morning readiness")) rule.onNodeWithText(w).assertDoesNotExist()
        // No developer words.
        for (w in listOf("Automation", "Provider", "Source", "Fact", "Trigger")) rule.onNodeWithText(w, substring = true).assertDoesNotExist()
    }

    @Test fun theWatchTabHasNotificationsAndAlertPatterns() {
        val opened = mutableListOf<String>()
        rule.setContent {
            io.github.excusemi.pulsesquared.ui.device.DeviceContent(io.github.excusemi.pulsesquared.ui.device.DeviceUi("CASIO GBX-H5600", 80, notificationsOn = 4),
                io.github.excusemi.pulsesquared.ui.device.DeviceLinks(sources = { opened += "notifications" }, patterns = { opened += "patterns" }),
                insights = { io.github.excusemi.pulsesquared.ui.settings.InsightsSettingsContent(io.github.excusemi.pulsesquared.notifications.BuzzPattern.NONE, io.github.excusemi.pulsesquared.notifications.BuzzPattern.NONE) })
        }
        rule.onNodeWithText("4 on").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.device.WATCH_NOTIFICATIONS_ROW_TAG).performScrollTo().performClick()
        rule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.device.WATCH_PATTERNS_ROW_TAG).performScrollTo().performClick()
        assertEquals(listOf("notifications", "patterns"), opened)
        rule.onNodeWithText("Morning readiness", substring = true).performScrollTo().assertExists()
    }

    @Test fun appSettingsHasPlacesConnectionsAndPlugins() {
        val opened = mutableListOf<String>()
        rule.setContent {
            io.github.excusemi.pulsesquared.ui.settings.SettingsContent(io.github.excusemi.pulsesquared.ui.settings.SettingsUi(uses = io.github.excusemi.pulsesquared.ui.settings.UsesUi(2, 1, 0, 0, 0)),
                links = io.github.excusemi.pulsesquared.ui.settings.SettingsLinks(phoneEvents = { opened += "places" }, connections = { opened += "connections" }, myPlugins = { opened += "plugins" }))
        }
        for (tag in listOf(io.github.excusemi.pulsesquared.ui.settings.SETTINGS_PLACES_TAG, io.github.excusemi.pulsesquared.ui.settings.SETTINGS_CONNECTIONS_TAG,
            io.github.excusemi.pulsesquared.ui.settings.SETTINGS_PLUGINS_TAG)) rule.onNodeWithTag(tag).performScrollTo().performClick()
        assertEquals(listOf("places", "connections", "plugins"), opened)
        rule.onNodeWithText("2 on").assertExists()
        rule.onNodeWithText("1 on").assertExists()
        rule.onNodeWithText("None yet").assertExists()
    }

    @Test fun withoutSlotsOrChangingFeaturesThoseRowsAreHidden() {
        rule.setContent { RoutinesContent(RoutinesUi(model = "GMW-B5000")) }
        rule.onNodeWithTag("${io.github.excusemi.pulsesquared.ui.device.AUTOMATIC_ROW_TAG}-step_reminder").assertDoesNotExist()
    }

    @Test fun notificationsShowMailAndNtfyOnlyOnceTheyExist() {
        val off = SourcesUi(others = listOf(
            OtherSource("app:health/battery", "Watch battery low", "Health alerts", false, null, providerId = "app:health"),
            OtherSource("plugin:home_assistant_mqtt/notify", "Notify", "Home Assistant", false, null, providerId = "plugin:home_assistant_mqtt", plugin = true),
            OtherSource("js:gh/ci", "CI failed", "GitHub", false, null, providerId = "js:gh", plugin = true),
        ))
        rule.setContent { SourcesContent(off) }
        rule.onNodeWithText("Rain ahead").assertDoesNotExist()
        rule.onNodeWithText("Add weather").assertDoesNotExist()
        rule.onNodeWithText("Add a mail account").performScrollTo().assertExists()
        rule.onNodeWithText("Add push messages").assertExists()
        rule.onNodeWithText("Watch battery low").performScrollTo().assertExists()
        rule.onNodeWithTag(io.github.excusemi.pulsesquared.providers.ui.FROM_PLUGINS_TAG).performScrollTo().assertExists()
        rule.onNodeWithText("CI failed").performScrollTo().assertExists()
        // Home Assistant's own group is above From plugins.
        val ha = rule.onNodeWithText("Notify").performScrollTo().fetchSemanticsNode().positionInRoot.y
        val from = rule.onNodeWithTag(io.github.excusemi.pulsesquared.providers.ui.FROM_PLUGINS_TAG).fetchSemanticsNode().positionInRoot.y
        org.junit.Assert.assertTrue(ha < from)
        rule.onNodeWithText("Sources").assertDoesNotExist()
    }

    @Test fun theWeatherPluginsMessagesShowUnderFromPlugins() {
        rule.setContent { SourcesContent(SourcesUi(others = listOf(OtherSource("js:weather/rain_ahead", "Rain ahead", "Weather", true, null, providerId = "js:weather", plugin = true)), emailAccounts = listOf("a" to "Work"))) }
        rule.onNodeWithTag(io.github.excusemi.pulsesquared.providers.ui.FROM_PLUGINS_TAG).performScrollTo().assertExists()
        rule.onNodeWithText("Rain ahead").performScrollTo().assertExists()
        rule.onNodeWithText("Work").performScrollTo().assertExists()
    }

    /** The Watch tab keeps the watch, Alarms and Watch settings; the rest moved to Routines, Workouts and App settings. */
    @Test fun theWatchTabHasOnlyTheWatchAlarmsAndWatchSettings() {
        var settings = 0
        rule.setContent { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true, caps = TabCaps()), DeviceLinks(watchSettings = { settings++ })) }
        rule.onNodeWithText("Alarms").assertExists()
        rule.onNodeWithTag(WATCH_SETTINGS_ROW_TAG).performClick()
        assertEquals(1, settings)
        for (gone in listOf("NOTIFICATIONS", "AUTOMATIC", "AUTOMATIONS", "RECENT", "YOU", "Sources", "Triggers and actions", "Profile and goals", "Workouts on the watch")) {
            rule.onNodeWithText(gone).assertDoesNotExist()
        }
        // About this watch always shows, without a Show/Hide fold.
        rule.onNodeWithText("ABOUT THIS WATCH").performScrollTo().assertExists()
        rule.onNodeWithText("Show").assertDoesNotExist()
    }
}
