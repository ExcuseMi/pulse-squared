package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.MainTopActions
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.PluginKind
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.providers.core.Layer
import io.github.excusemi.pulsesquared.providers.core.Outcome
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.suggestions.Suggestion
import io.github.excusemi.pulsesquared.suggestions.SuggestionRow
import io.github.excusemi.pulsesquared.ui.activity.ActivityContent
import io.github.excusemi.pulsesquared.ui.activity.ActivityEntry
import io.github.excusemi.pulsesquared.ui.activity.ActivityFeed
import io.github.excusemi.pulsesquared.ui.design.LocalHostedBack
import io.github.excusemi.pulsesquared.ui.design.LocalTopStatus
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.devices.WatchChip
import io.github.excusemi.pulsesquared.ui.routines.SuggestionsContent
import io.github.excusemi.pulsesquared.ui.routines.SuggestionsUi
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The fixes before release: Activity with each connection's own icon (only a plugin the puzzle) and the waiting words;
 * the bins idea for a feed of to-dos; the top bar of a small phone at a large font size, You and App settings in More.
 */
class ReleaseFixesScreenshotTest : ScreenshotTest() {
    private val now = System.currentTimeMillis()
    private fun ev(ago: Long, kind: EventKind, actor: Actor, fields: Map<String, EventField> = emptyMap()) =
        Event("e$ago", kind, actor, now - ago, "UTC", watch = "w", fields = fields)
    private fun error(text: String) = mapOf(EventText.MESSAGE to EventField(text))
    private val entries = ActivityFeed.build(
        listOf(
            ev(600_000, EventKind.PLUGIN_ERROR_RECEIVED, Actor.plugin("home_assistant_mqtt", "Home Assistant", null), error("Server not reachable")),
            ev(900_000, EventKind.PLUGIN_ERROR_RECEIVED, Actor.plugin("tasker", "Tasker", null), error("Tasker is not installed")),
            ev(1_200_000, EventKind.PLUGIN_ERROR_RECEIVED, Actor.plugin("trmnl", "TRMNL", null), error("Device key missing")),
            ev(1_500_000, EventKind.PLUGIN_ERROR_RECEIVED, Actor.plugin("health_connect", "Health Connect", null), error("No permission")),
            ev(1_800_000, EventKind.PLUGIN_ERROR_RECEIVED, Actor.plugin("gh", "GitHub notifications", null, PluginKind.USER), error("GitHub sign-in expired")),
        ),
        listOf(
            ActivityEntry.Delivery("app:calendar/link:bins", "Afval", Outcome(now - 300_000, "w", Layer.WAITING, "not in home")),
            ActivityEntry.Delivery("app:calendar/phone:1", "Personal", Outcome(now - 400_000, "w", Layer.WHEN, "asleep")),
        ),
    )
    private val activity = @androidx.compose.runtime.Composable { ActivityContent(entries) }

    @Test fun activityLight() = snap("fix_activity", false, content = activity)
    @Test fun activityDark() = snap("fix_activity", true, content = activity)
    @Test @Config(qualifiers = "+nl") fun activityDutch() = snap("fix_activity_nl", false, content = activity)

    private val bins = @androidx.compose.runtime.Composable {
        SuggestionsContent(SuggestionsUi(listOf(SuggestionRow(Suggestion.BINS, emptyList()), SuggestionRow(Suggestion.CALENDAR, emptyList())), todos = true), fresh = true)
    }

    @Test fun binsToDosLight() = snap("fix_bins_todo", false, content = bins)
    @Test fun binsToDosDark() = snap("fix_bins_todo", true, content = bins)
    @Test @Config(qualifiers = "+nl") fun binsToDosDutch() = snap("fix_bins_todo_nl", false, content = bins)

    private val bar = @androidx.compose.runtime.Composable {
        CompositionLocalProvider(LocalHostedBack provides true, LocalTopStatus provides { WatchChip(WatchStatus.CONNECTED, onClick = {}) }) {
            SwScreen("CASIO GBX-H5600", onRefresh = {}, actions = { MainTopActions {} }) {}
        }
    }

    @Test @Config(qualifiers = "w360dp-h740dp-420dpi", fontScale = 1.3f) fun topBarNarrowLight() = snap("fix_topbar_narrow", false, content = bar)
    @Test @Config(qualifiers = "w360dp-h740dp-420dpi", fontScale = 1.3f) fun topBarNarrowDark() = snap("fix_topbar_narrow", true, content = bar)
    @Test fun topBarWideLight() = snap("fix_topbar_wide", false, content = bar)
}
