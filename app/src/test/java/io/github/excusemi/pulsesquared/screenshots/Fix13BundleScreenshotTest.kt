package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.MainTopActions
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.PluginKind
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.plugin.jsruntime.CatalogEntry
import io.github.excusemi.pulsesquared.plugin.jsruntime.CatalogState
import io.github.excusemi.pulsesquared.plugin.jsruntime.FolderView
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestParser
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginFiles
import io.github.excusemi.pulsesquared.plugin.jsruntime.RuntimePage
import io.github.excusemi.pulsesquared.plugin.jsruntime.RuntimePagePreview
import io.github.excusemi.pulsesquared.providers.core.BindingRun
import io.github.excusemi.pulsesquared.providers.core.Layer
import io.github.excusemi.pulsesquared.providers.core.Outcome
import io.github.excusemi.pulsesquared.providers.core.RunEnd
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.ui.activity.ActivityContent
import io.github.excusemi.pulsesquared.ui.activity.ActivityEntry
import io.github.excusemi.pulsesquared.ui.activity.ActivityFeed
import io.github.excusemi.pulsesquared.ui.alarms.SET_BY_WAKEUP_TAG
import io.github.excusemi.pulsesquared.ui.alarms.WatchAlarmsPageContent
import io.github.excusemi.pulsesquared.ui.alarms.WatchAlarmsUi
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.design.LocalHostedBack
import io.github.excusemi.pulsesquared.ui.design.LocalTopStatus
import io.github.excusemi.pulsesquared.ui.design.RESTRICTED_EMAIL_TAG
import io.github.excusemi.pulsesquared.ui.design.RestrictedSettingsDialog
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.devices.WatchChip
import io.github.excusemi.pulsesquared.ui.settings.SettingsContent
import io.github.excusemi.pulsesquared.ui.settings.SettingsLinks
import io.github.excusemi.pulsesquared.ui.settings.SettingsUi
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutListUi
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutSettingsListContent
import org.avmedia.gshockapi.model.Alarm
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The small usability fixes #11, #13, #14, #15, #17, #18 and P1 in Dutch at 360 dp (made-up data): top bar, App
 * settings, Activity, the GitHub add page, the restricted settings dialog, the watch's alarm slots, Set up workouts.
 */
@Config(qualifiers = "nl-w360dp-h1100dp-420dpi")
class Fix13BundleScreenshotTest : ScreenshotTest() {
    // #11: sync, Search and App settings only.
    @Test fun topBar() = snap("after11_topbar_nl_360", false) {
        CompositionLocalProvider(LocalHostedBack provides true, LocalTopStatus provides { WatchChip(WatchStatus.CONNECTED, onClick = {}) }) {
            SwScreen("CASIO GBX-H5600", onRefresh = {}, actions = { MainTopActions {} }) {}
        }
    }

    // #11: Activity first in App settings, Profile and goals under You.
    @Test fun settings() = snap("after11_settings_nl_360", false, allowCut = setOf("Laat een AI het schrijven: deel docs/IMPORT.md")) {
        SettingsContent(SettingsUi(uses = io.github.excusemi.pulsesquared.ui.settings.UsesUi(2, 1, 2, 3, 0)), links = SettingsLinks(profile = {}), freeDays = {})
    }

    private val now = System.currentTimeMillis()
    private fun ev(ago: Long, kind: EventKind, actor: Actor, fields: Map<String, EventField> = emptyMap(), reason: String? = null) =
        Event("e$ago", kind, actor, now - ago, "UTC", watch = "w", reason = reason, fields = fields)
    private val entries = ActivityFeed.build(
        listOf(
            ev(120_000, EventKind.WATCH_CONNECTION_CHANGED, Actor.watch("w"), mapOf(EventText.CONNECTED to EventField(true))),
            ev(600_000, EventKind.PHONE_NOTIFICATION_RECEIVED, Actor.phone(), mapOf(EventText.APP to EventField("Signal"), EventText.ROUTED to EventField(EventText.SENT))),
            // A failure the app found in a plugin: the app's language on screen.
            ev(3_600_000, EventKind.PLUGIN_ERROR_RECEIVED, Actor.plugin("gh", "GitHub notifications", null, PluginKind.USER),
                mapOf(EventText.MESSAGE to EventField("app call failed (IllegalStateException)"), EventText.LOG to EventField("app call failed (IllegalStateException)"),
                    EventText.HOST_FAILED to EventField(true))),
        ),
        listOf(ActivityEntry.Delivery("js:weather/rain_ahead", "Regen op komst", Outcome(now - 300_000, "w", Layer.SENT_WATCH, "no rule"))),
        listOf(ActivityEntry.Ran("b1", "Regen binnen 15 min", BindingRun(now - 900_000, "Regen binnen 15 min", "w", RunEnd.RAN))),
    )

    // #17 and #13: four chips; the plugin failure in Dutch.
    @Test fun activity() = snap("after17_activity_nl_360", false, before = {
        composeRule.onNodeWithText("Er ging iets mis in deze plug-in").assertExists(); Unit
    }) { ActivityContent(entries) }

    private fun entry(id: String, name: String) =
        (ManifestParser.parse("id: $id\nname: $name\nversion: 0.2.1\nspi: ${io.github.excusemi.pulsesquared.plugin.api.PluginApi.VERSION}\ndescription: $name on the watch.\n") as ManifestResult.Ok).manifest
            .let { CatalogEntry(id, it, PluginFiles(emptyMap()), id) }
    private val catalog = CatalogState(entries = listOf(entry("github_notifications", "GitHub notifications")), ready = true)

    // #14: the GitHub fields behind one row; opened.
    @Test fun addPlugin() = snap("after14_add_plugin_nl_360", false) { RuntimePagePreview(FolderView(), RuntimePage.ADD, catalog = catalog) }
    @Test fun addPluginOpen() = snap("after14_add_plugin_open_nl_360", false, before = {
        composeRule.onNodeWithTag("github-open").performScrollTo().performClick(); composeRule.waitForIdle()
    }) { RuntimePagePreview(FolderView(), RuntimePage.ADD, catalog = catalog) }

    // #15: one line why, the steps, and Send by email instead.
    @Test fun restrictedSms() {
        var email = 0
        snap("after15_restricted_sms_nl_360", false) { RestrictedSettingsDialog({}, {}, sms = true, onEmail = { email++ }) }
        composeRule.onNodeWithTag(RESTRICTED_EMAIL_TAG).performClick()
        assertEquals(1, email)
    }

    // #18: the smart alarm set by a wake-up alarm as one line; the timer not read yet.
    private val alarms = listOf(Alarm(6, 45, true, name = "Werk"), Alarm(8, 0, false, false), Alarm(12, 30, false, false), Alarm(7, 3, true, false))
    private val smart = CategoryUi(SettingsCatalog.ALARMS,
        SaverState(shown = mapOf("smart_alarm" to true, "smart_alarm_time" to "07:00", "smart_alarm_window_min" to 30, "smart_alarm_snooze" to true)),
        TestCaps.H5600_PLAIN, connected = true)
    @Test fun watchAlarms() = snap("after18_watch_alarms_nl_360", false) {
        WatchAlarmsPageContent(WatchAlarmsUi(alarms, smart = smart, managed = true, backupSlot = 3))
    }
    @Test fun watchAlarmsOpen() = snap("after18_watch_alarms_open_nl_360", false, before = {
        composeRule.onNodeWithTag(SET_BY_WAKEUP_TAG).performClick(); composeRule.waitForIdle()
    }) { WatchAlarmsPageContent(WatchAlarmsUi(alarms, smart = smart, managed = true, backupSlot = 3)) }

    // P1 and #13: off until turned on (Hardlopen in the list); turned on without the permission: the shorter reason.
    @Test fun workoutsOff() = snap("afterP1_workouts_off_nl_360", false) {
        WorkoutSettingsListContent(WorkoutListUi(activities = listOf(1, 2, 6, 14), phoneLocation = false), {}, {}, {})
    }
    @Test fun workoutsAsk() = snap("afterP1_workouts_ask_nl_360", false, before = {
        composeRule.onNodeWithText("Zodat het horloge een training kan starten als de app dicht is").performScrollTo(); Unit
    }) {
        WorkoutSettingsListContent(WorkoutListUi(activities = listOf(1, 2, 6, 14), phoneLocation = true), {}, {}, {}, askLocation = true)
    }
}
