package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.mainTabs
import io.github.excusemi.pulsesquared.MainBottomBar
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource
import io.github.excusemi.pulsesquared.plugins.FakePlugin
import io.github.excusemi.pulsesquared.plugins.ui.ConnectionsContent
import io.github.excusemi.pulsesquared.plugins.ui.PluginRow
import io.github.excusemi.pulsesquared.plugins.ui.PluginsContent
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarRemindersUi
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarSetup
import io.github.excusemi.pulsesquared.providers.core.SlotKind
import io.github.excusemi.pulsesquared.providers.ui.OtherSource
import io.github.excusemi.pulsesquared.providers.ui.SourcesContent
import io.github.excusemi.pulsesquared.providers.ui.SourcesUi
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.ui.device.AutoKind
import io.github.excusemi.pulsesquared.ui.device.AutoRow
import io.github.excusemi.pulsesquared.ui.device.AutoStatus
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.device.WatchSettingsContent
import io.github.excusemi.pulsesquared.ui.routines.RoutinesContent
import io.github.excusemi.pulsesquared.ui.routines.RoutinesCounts
import io.github.excusemi.pulsesquared.ui.routines.RoutinesUi
import io.github.excusemi.pulsesquared.ui.settings.SettingsContent
import io.github.excusemi.pulsesquared.ui.settings.SettingsLinks
import io.github.excusemi.pulsesquared.ui.settings.SettingsUi
import io.github.excusemi.pulsesquared.ui.tide.TideTodayContent
import io.github.excusemi.pulsesquared.tide.Extreme
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The main pages, light and dark; with
 * `-PshotsLocale=nl` in Dutch: the Routines tab, Changing by itself, Notifications, Connections, Plugins, the Watch tab,
 * Watch settings, App settings, the Tide card and the bottom bars of a watch with and without health data.
 */
class ReworkScreenshotTest : ScreenshotTest() {
    private val routines = RoutinesUi(
        model = "GBX-H5600", watchName = "CASIO GBX-H5600",
        counts = RoutinesCounts(phoneApps = 3, calendarsOn = 2, othersOn = 1, routinesOn = 2, slotKinds = listOf(SlotKind.FACE, SlotKind.TIDE_PORT, SlotKind.WORLD_CITY), phoneEventsOn = 2),
        changing = listOf(
            AutoRow(AutoKind.FACE, AutoStatus.Face(on = false)),
            AutoRow(AutoKind.HEART_RATE, AutoStatus.Heart(io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode.WORKOUTS)),
            AutoRow(AutoKind.STEP_REMINDER, AutoStatus.Rule(on = true, value = true)),
            AutoRow(AutoKind.HOURLY_SIGNAL, AutoStatus.Rule(on = true, value = false)),
        ),
    )
    private val routinesFresh = RoutinesUi(model = "GBX-H5600", watchName = "CASIO GBX-H5600",
        counts = RoutinesCounts(slotKinds = listOf(SlotKind.FACE)), changing = listOf(AutoRow(AutoKind.FACE, AutoStatus.Face(on = false))))

    private val calendars = CalendarRemindersUi(
        shared = listOf(CalendarInfo("phone:1", "Personal", CalendarSource.PHONE), CalendarInfo("link:fam", "Family", CalendarSource.LINK)),
        setups = mapOf("phone:1" to CalendarSetup(on = true, leads = listOf(10))),
    )
    private val notifications = SourcesUi(calendars, listOf(
        OtherSource("app:health/battery", "Watch battery low", "Health alerts", true, null, providerId = "app:health"),
        OtherSource("app:health/still", "No movement", "Health alerts", false, null, providerId = "app:health"),
        OtherSource("app:health/goal", "Step goal reached", "Health alerts", false, null, providerId = "app:health"),
        OtherSource("js:weather/rain", "Rain ahead", "Weather", false, null, providerId = "js:weather"),
        OtherSource("app:ntfy/pulse", "pulse-squared", "ntfy", true, null, providerId = "app:ntfy"),
        OtherSource("plugin:home_assistant_mqtt/notify", "Notify", "Home Assistant", false, null, providerId = "plugin:home_assistant_mqtt", plugin = true),
        OtherSource("js:gh/ci", "CI failed", "GitHub notifications", false, null, providerId = "js:gh", plugin = true),
    ), phoneApps = 3)

    private val ha = io.github.excusemi.pulsesquared.plugin.homeassistant.HomeAssistantPlugin()
    private val plugins = listOf(
        PluginRow("home_assistant_mqtt", ha, "On, connected", on = true),
        PluginRow("tasker", FakePlugin(id = "tasker", name = "Tasker"), "Off", on = false),
        PluginRow("trmnl", FakePlugin(id = "trmnl", name = "TRMNL"), "Off", on = false),
    )

    private val light = CategoryUi(SettingsCatalog.WATCH, SaverState(shown = mapOf("auto_light" to true, "light_duration" to "long", "length_unit" to "km").let { it }, confirmed = mapOf("auto_light" to true, "light_duration" to "long", "length_unit" to "km")),
        TestCaps.H5600_PLAIN, connected = true, read = true)
    private val face = CategoryUi(SettingsCatalog.FACES, SaverState(shown = mapOf("watch_face" to "time_only"), confirmed = mapOf("watch_face" to "time_only")), TestCaps.H5600_PLAIN, connected = true, read = true)

    @Test fun routinesLight() = snap("rework_routines", false) { RoutinesContent(routines) }
    @Test fun routinesDark() = snap("rework_routines", true) { RoutinesContent(routines) }
    @Test @Config(qualifiers = "+nl") fun routinesDutch() = snap("rework_routines_nl", false) { RoutinesContent(routines) }
    @Test fun routinesFreshLight() = snap("rework_routines_fresh", false) { RoutinesContent(routinesFresh) }
    @Test fun notificationsLight() = snap("rework_notifications", false) { SourcesContent(notifications) }
    @Test fun notificationsDark() = snap("rework_notifications", true) { SourcesContent(notifications) }
    @Test fun notificationsEndLight() = snap("rework_notifications_end", false, before = { composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.providers.ui.ADD_GROUP_TAG).performScrollTo() }) { SourcesContent(notifications) }
    @Test fun connectionsLight() = snap("rework_connections", false) { ConnectionsContent(plugins) }
    @Test fun connectionsDark() = snap("rework_connections", true) { ConnectionsContent(plugins) }
    @Test fun pluginsLight() = snap("rework_plugins", false) { PluginsContent(plugins, host = "jsruntime") }
    @Test fun pluginsDark() = snap("rework_plugins", true) { PluginsContent(plugins, host = "jsruntime") }
    @Test fun watchTabLight() = snap("rework_watch_tab", false) { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks(), button = io.github.excusemi.pulsesquared.ui.device.WatchButtonUi(listOf(io.github.excusemi.pulsesquared.watchbutton.ButtonStep.Ring))) }
    @Test fun watchTabDark() = snap("rework_watch_tab", true) { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks(), button = io.github.excusemi.pulsesquared.ui.device.WatchButtonUi(listOf(io.github.excusemi.pulsesquared.watchbutton.ButtonStep.Ring))) }
    @Test fun watchTabClassicLight() = snap("rework_watch_tab_classic", false) { DeviceContent(DeviceUi("CASIO GMW-B5000", 70, true, caps = TabCaps(health = false, worldCities = true, alarmCount = 5)), DeviceLinks()) }
    @Test fun watchSettingsLight() = snap("rework_watch_settings", false) { WithRoutineButtons { WatchSettingsContent(light, face, time = "From the phone, last set 1:40 PM", button = "Press: find my phone") } }
    @Test fun watchSettingsDark() = snap("rework_watch_settings", true) { WithRoutineButtons { WatchSettingsContent(light, face, time = "From the phone, last set 1:40 PM", button = "Press: find my phone") } }
    @Test fun watchSettingsEndLight() = snap("rework_watch_settings_end", false, before = { composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.device.TIME_ROW_TAG).performScrollTo() }) {
        WatchSettingsContent(light, face, time = "From the phone, last set 1:40 PM", button = "Press: find my phone")
    }
    private val settings = @androidx.compose.runtime.Composable {
        SettingsContent(SettingsUi(15, listOf("Home Assistant"), false), links = SettingsLinks(profile = {}),
            data = { io.github.excusemi.pulsesquared.ui.settings.DataTransferRows({}, {}, {}, {}) },
            freeDays = { io.github.excusemi.pulsesquared.ui.settings.FreeDaysRow(io.github.excusemi.pulsesquared.notifications.WeekendWindow(), true, null, java.time.LocalDate.of(2026, 11, 27)) {} })
    }
    @Test fun appSettingsLight() = snap("rework_app_settings", false, content = settings)
    @Test fun appSettingsDark() = snap("rework_app_settings", true, content = settings)
    private val tide = @androidx.compose.runtime.Composable {
        io.github.excusemi.pulsesquared.ui.design.SwScreen("Today") {
            TideTodayContent(listOf(Extreme(1_764_650_000, 1.62, true), Extreme(1_764_672_000, -1.41, false), Extreme(1_764_695_000, 1.55, true), Extreme(1_764_717_000, -1.38, false)),
                3600, "Scheveningen", hour24 = true)
        }
    }
    @Test fun tideCardLight() = snap("rework_tide_card", false, content = tide)
    @Test fun tideCardDark() = snap("rework_tide_card", true, content = tide)
    @Test fun barHealthLight() = snap("rework_bar_health", false) { MainBottomBar(mainTabs(TabCaps(tide = true)), Screens.Routines.route) {} }
    @Test fun barHealthDark() = snap("rework_bar_health", true) { MainBottomBar(mainTabs(TabCaps(tide = true)), Screens.Routines.route) {} }
    @Test fun barClassicLight() = snap("rework_bar_classic", false) { MainBottomBar(mainTabs(TabCaps(health = false, worldCities = true, alarmCount = 5)), Screens.Routines.route) {} }
    @Test fun barClassicDark() = snap("rework_bar_classic", true) { MainBottomBar(mainTabs(TabCaps(health = false, worldCities = true, alarmCount = 5)), Screens.Routines.route) {} }
}
