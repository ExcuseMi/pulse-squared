package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.PluginKind
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogLine
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource
import io.github.excusemi.pulsesquared.providers.core.BindingRun
import io.github.excusemi.pulsesquared.providers.core.Layer
import io.github.excusemi.pulsesquared.providers.core.Outcome
import io.github.excusemi.pulsesquared.providers.core.RunEnd
import io.github.excusemi.pulsesquared.providers.core.SlotKind
import io.github.excusemi.pulsesquared.search.SearchCondition
import io.github.excusemi.pulsesquared.search.SearchContent
import io.github.excusemi.pulsesquared.search.SearchContext
import io.github.excusemi.pulsesquared.search.SearchData
import io.github.excusemi.pulsesquared.search.SearchPlugin
import io.github.excusemi.pulsesquared.search.SearchRegistry
import io.github.excusemi.pulsesquared.search.SearchSource
import io.github.excusemi.pulsesquared.search.SearchWatch
import io.github.excusemi.pulsesquared.suggestions.Need
import io.github.excusemi.pulsesquared.suggestions.Suggestion
import io.github.excusemi.pulsesquared.suggestions.SuggestionRow
import io.github.excusemi.pulsesquared.ui.activity.ActivityContent
import io.github.excusemi.pulsesquared.ui.activity.ActivityEntry
import io.github.excusemi.pulsesquared.ui.activity.ActivityFeed
import io.github.excusemi.pulsesquared.ui.activity.ActivityFilter
import io.github.excusemi.pulsesquared.ui.activity.ActivityKind
import io.github.excusemi.pulsesquared.ui.activity.ActivityLogContent
import io.github.excusemi.pulsesquared.ui.routines.RoutinesContent
import io.github.excusemi.pulsesquared.ui.routines.RoutinesCounts
import io.github.excusemi.pulsesquared.ui.routines.RoutinesUi
import io.github.excusemi.pulsesquared.ui.routines.SuggestionsContent
import io.github.excusemi.pulsesquared.ui.routines.SuggestionsUi
import org.junit.Test

/**
 * Part 2 of the current layout, light and dark (with `-PshotsLocale=nl` in Dutch): the Routines tab with
 * ready-made routines (fresh), Activity with its chips, and search results.
 */
class Rework2ScreenshotTest : ScreenshotTest() {
    private val fresh = RoutinesUi(model = "GBX-H5600", watchName = "CASIO GBX-H5600", button = true,
        counts = RoutinesCounts(routinesOn = 1, slotKinds = listOf(SlotKind.FACE)))
    private val setUp = RoutinesUi(model = "GBX-H5600", watchName = "CASIO GBX-H5600", button = true,
        counts = RoutinesCounts(phoneApps = 3, calendarsOn = 1, othersOn = 1, routinesOn = 2, slotKinds = listOf(SlotKind.FACE, SlotKind.TIDE_PORT), phoneEventsOn = 2))
    private val freshRows = SuggestionsUi(listOf(
        SuggestionRow(Suggestion.CALENDAR, emptyList()),
        SuggestionRow(Suggestion.BINS, listOf(Need.HOME)),
        SuggestionRow(Suggestion.LIGHT_USEFUL, listOf(Need.LOCATION)),
        SuggestionRow(Suggestion.FIND_PHONE, emptyList()),
        SuggestionRow(Suggestion.BATTERY_LOW, emptyList()),
        SuggestionRow(Suggestion.QUIET_DND, listOf(Need.DND)),
    ), calendars = listOf(CalendarInfo("phone:1", "Personal", CalendarSource.PHONE)))

    @Test fun freshLight() = snap("rework2_routines_fresh", false) { RoutinesContent(fresh, suggestions = { SuggestionsContent(freshRows, it) }) }
    @Test fun freshDark() = snap("rework2_routines_fresh", true) { RoutinesContent(fresh, suggestions = { SuggestionsContent(freshRows, it) }) }
    @Test fun freshMoreLight() = snap("rework2_routines_fresh_more", false, before = toLast) { RoutinesContent(fresh, suggestions = { SuggestionsContent(freshRows, it) }) }

    private val toLast = { composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routines.SUGGESTIONS_MORE_TAG).performScrollTo(); Unit }

    private val now = System.currentTimeMillis()
    private fun ev(ago: Long, kind: EventKind, actor: Actor, fields: Map<String, EventField> = emptyMap(), reason: String? = null) =
        Event("e$ago", kind, actor, now - ago, "UTC", watch = "w", reason = reason, fields = fields)
    private val entries = ActivityFeed.build(
        listOf(
            ev(120_000, EventKind.WATCH_CONNECTION_CHANGED, Actor.watch("w"), mapOf(EventText.CONNECTED to EventField(true))),
            ev(600_000, EventKind.PHONE_NOTIFICATION_RECEIVED, Actor.phone(), mapOf(EventText.APP to EventField("Signal"), EventText.ROUTED to EventField(EventText.SENT))),
            ev(1_800_000, EventKind.WATCH_SETTING_CHANGE_DONE, Actor.app(io.github.excusemi.pulsesquared.conditions.WhenRunner.ACTOR),
                io.github.excusemi.pulsesquared.log.RecentWords.settingFields(mapOf("light_duration" to "long")), reason = io.github.excusemi.pulsesquared.conditions.WhenRunner.REASON),
            ev(3_600_000, EventKind.PLUGIN_ERROR_RECEIVED, Actor.plugin("home_assistant", "Home Assistant", null), mapOf(EventText.MESSAGE to EventField("Server not reachable"))),
            ev(5_400_000, EventKind.PLUGIN_ERROR_RECEIVED, Actor.plugin("gh", "GitHub notifications", null, PluginKind.USER), mapOf(EventText.MESSAGE to EventField("GitHub sign-in expired"))),
        ),
        listOf(ActivityEntry.Delivery("js:weather/rain_ahead", "Rain ahead", Outcome(now - 300_000, "w", Layer.SENT_WATCH, "no rule")),
            ActivityEntry.Delivery("app:calendar/phone:1", "Personal", Outcome(now - 2_400_000, "w", Layer.WAITING, "asleep"))),
        listOf(ActivityEntry.Ran("b1", "Rain within 15 min", BindingRun(now - 900_000, "Rain within 15 min", "w", RunEnd.RAN))),
    )
    private val log = listOf(
        LogLine("12-02 14:05:00.000", LogSource.App, "Phone notification from Signal: sent"),
        LogLine("12-02 14:01:12.000", LogSource.Watch, "Connected, reading the watch"),
    )

    @Test fun activityLight() = snap("rework2_activity", false) { ActivityContent(entries) }
    @Test fun activityDark() = snap("rework2_activity", true) { ActivityContent(entries) }
    @Test fun activityRoutinesLight() = snap("rework2_activity_routines", false) { ActivityContent(entries, initial = ActivityFilter(ActivityKind.ROUTINES)) }
    @Test fun activityItemLight() = snap("rework2_activity_item", false) { ActivityContent(entries, initial = ActivityFilter.source("js:weather/rain_ahead")) }
    @Test fun activityLogLight() = snap("rework2_activity_log", false) { ActivityContent(entries, initial = ActivityFilter(ActivityKind.APP_LOG), log = { ActivityLogContent(log) {} }, kinds = ActivityKind.entries) }

    private fun index() = SearchRegistry.build(SearchContext(androidx.test.core.app.ApplicationProvider.getApplicationContext(),
        SearchWatch("GBX-H5600", 2, TabCaps(tide = true), TestCaps.H5600_PLAIN, button = true),
        SearchData(
            sources = listOf(SearchSource("app:calendar/phone:1", "Personal", "Calendars", "app:calendar", calendar = true),
                SearchSource("js:weather/rain_ahead", "Rain ahead", "Weather", "js:weather")),
            routines = listOf("b1" to "Rain within 15 min"),
            conditions = listOf(SearchCondition("js:weather/rain_within_30", "Rain within 30 min", "Weather", "js:weather")),
            plugins = listOf(SearchPlugin("home_assistant", "Home Assistant", connection = true)),
            places = listOf("home" to "Home", "a1" to "Gym"),
        )))

    @Test fun searchLight() = snap("rework2_search", false) { SearchContent(index(), initial = "light", focus = false) }
    @Test fun searchDark() = snap("rework2_search", true) { SearchContent(index(), initial = "light", focus = false) }
    @Test fun searchSynonymLight() = snap("rework2_search_synonym", false) { SearchContent(index(), initial = "trillen", focus = false) }
    @Test fun searchRainLight() = snap("rework2_search_rain", false) { SearchContent(index(), initial = "rain", focus = false) }
}
