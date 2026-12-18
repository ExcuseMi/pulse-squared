package io.github.excusemi.pulsesquared.ui.activity

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.MainRoutes
import io.github.excusemi.pulsesquared.MainTabsHost
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.TabNav
import io.github.excusemi.pulsesquared.conditions.WhenRunner
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.PluginKind
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogLine
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.mainTabs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Activity: what each chip keeps, an item's filter, and its route. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class ActivityTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = 1_764_680_000_000L
    private fun ev(ago: Long, kind: EventKind, actor: Actor, fields: Map<String, EventField> = emptyMap(), reason: String? = null) =
        Event("e$ago", kind, actor, now - ago, "UTC", watch = "w", reason = reason, fields = fields)

    private val connected = ev(1_000, EventKind.WATCH_CONNECTION_CHANGED, Actor.watch("w"), mapOf(EventText.CONNECTED to EventField(true)))
    private val haError = ev(2_000, EventKind.PLUGIN_ERROR_RECEIVED, Actor.plugin("homeassistant", "Home Assistant", null), mapOf(EventText.MESSAGE to EventField("Server not reachable")))
    private val jsError = ev(3_000, EventKind.PLUGIN_ERROR_RECEIVED, Actor.plugin("gh", "GitHub notifications", null, PluginKind.USER), mapOf(EventText.MESSAGE to EventField("GitHub sign-in expired")))
    private val byRule = ev(4_000, EventKind.WATCH_SETTING_CHANGE_REQUESTED, Actor.app(WhenRunner.ACTOR), reason = WhenRunner.REASON)
    private val byRoutine = ev(5_000, EventKind.WATCH_COMMAND_REQUESTED, Actor.app(), reason = "Automations: rain starts")
    private val phoneApp = ev(6_000, EventKind.PHONE_NOTIFICATION_RECEIVED, Actor.phone(), mapOf(EventText.APP to EventField("Signal"), EventText.ROUTED to EventField(EventText.SENT)))
    private val dnd = ev(7_000, EventKind.DND_CHANGED, Actor.phone())
    private val all = ActivityFeed.build(listOf(connected, haError, jsError, byRule, byRoutine, phoneApp, dnd))

    private fun kept(f: ActivityFilter) = all.filter(f::keeps)

    @Test fun eachChipKeepsItsOwn() {
        assertEquals("newest first", all.sortedByDescending { it.at }, all)
        assertEquals(7, kept(ActivityFilter()).size)
        assertEquals(listOf(connected), kept(ActivityFilter(ActivityKind.WATCH)).map { (it as ActivityEntry.Happened).event })
        assertEquals(listOf("e6000"), kept(ActivityFilter(ActivityKind.NOTIFICATIONS)).map { (it as ActivityEntry.Happened).event.id })
        // What the app changes by itself counts as Routines.
        assertEquals(2, kept(ActivityFilter(ActivityKind.ROUTINES)).size)
        assertTrue(kept(ActivityFilter(ActivityKind.ROUTINES)).any { (it as? ActivityEntry.Happened)?.event == byRule })
        // The phone's own facts and the plugins belong to no chip: only All shows them.
        for (e in listOf(dnd, jsError, haError)) assertTrue(ActivityKind.entries.none { k -> kept(ActivityFilter(k)).any { (it as? ActivityEntry.Happened)?.event == e } })
        assertEquals(listOf(ActivityKind.WATCH, ActivityKind.NOTIFICATIONS, ActivityKind.ROUTINES), ActivityKind.entries - ActivityKind.APP_LOG)
        assertTrue(kept(ActivityFilter(ActivityKind.APP_LOG)).isEmpty())
    }

    @Test fun anItemKeepsOnlyWhatItDid() {
        assertEquals(listOf(haError), kept(ActivityFilter.plugin("homeassistant")).map { (it as ActivityEntry.Happened).event })
        assertEquals(haError, (ActivityFeed.last(all, ActivityFilter.plugin("homeassistant")) as ActivityEntry.Happened).event)
        assertNull(ActivityFeed.last(all, ActivityFilter.plugin("none")))
    }

    @Test fun theRouteCarriesTheFilter() {
        val r = Screens.Activity.route(ActivityFilter.plugin("homeassistant"))
        assertEquals("Activity?item=plugin%3Ahomeassistant", r)
        assertTrue(MainRoutes.isAppPage(r))
        assertEquals("Activity", Screens.Activity.route())
    }

    @Test fun chipsFilterTheList() {
        rule.setContent { ActivityContent(all, kinds = ActivityKind.entries) }
        rule.onNodeWithText("Server not reachable", substring = true).assertIsDisplayed()
        rule.onNodeWithTag(activityChipTag(ActivityKind.WATCH)).performScrollTo().performClick()
        rule.onNodeWithText("Server not reachable", substring = true).assertDoesNotExist()
    }

    @Test fun theAppLogChipShowsTheLogAndOpensItInFull() {
        var opened = 0
        rule.setContent {
            ActivityContent(all, initial = ActivityFilter(ActivityKind.APP_LOG), log = {
                ActivityLogContent(listOf(LogLine("12-02 14:05:00.000", LogSource.App, "Phone notification from Signal: sent")), onOpenAppLog = { opened++ })
            }, kinds = ActivityKind.entries)
        }
        rule.onNodeWithText("Phone notification from Signal: sent").assertIsDisplayed()
        rule.onNodeWithText("Every line, with filters, Share and Clear").performClick()
        assertEquals(1, opened)
    }

    @Test fun openedForAnItemShowsItsChipAndOnlyIt() {
        rule.setContent { ActivityContent(all, initial = ActivityFilter.plugin("homeassistant")) }
        rule.onNodeWithTag(ACTIVITY_ITEM_CHIP_TAG).assertIsDisplayed()
        rule.onNodeWithText("GitHub sign-in expired", substring = true).assertDoesNotExist()
        // All again.
        rule.onNodeWithTag(activityChipTag(null)).performScrollTo().performClick()
        rule.onNodeWithText("GitHub sign-in expired", substring = true).assertIsDisplayed()
    }

    /** A connection's row (Home Assistant, Tasker, TRMNL, Health Connect) shows its own icon; only a real plugin the puzzle. */
    @Test fun connectionsHaveTheirOwnIconsPluginsThePuzzle() {
        assertEquals("homeassistant", io.github.excusemi.pulsesquared.ui.recent.RecentText.connectionOf(haError))
        assertNull(io.github.excusemi.pulsesquared.ui.recent.RecentText.connectionOf(jsError))
        assertNull(io.github.excusemi.pulsesquared.ui.recent.RecentText.connectionOf(connected))
        rule.setContent { ActivityContent(all) }
        rule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.recent.recentIconTag("connection"), useUnmergedTree = true).assertExists()
        assertEquals(1, rule.onAllNodesWithTag(io.github.excusemi.pulsesquared.ui.recent.recentIconTag("plugin"), useUnmergedTree = true).fetchSemanticsNodes().size)
        // The icon says nothing to a screen reader (an English word on a Dutch phone before): the row's text does.
        rule.onNodeWithContentDescription("connection").assertDoesNotExist()
    }

    /** The real tab host: the route of a "Last:" line opens the Activity page above the tabs with its filter. */
    @Test fun theHostOpensActivityWithTheFilter() {
        lateinit var nav: TabNav
        rule.setContent {
            MainTabsHost(mainTabs(TabCaps())) { p, n ->
                nav = n
                Text("page ${p.screen.route} item=${p.entry.arguments?.getString("item")} kind=${p.entry.arguments?.getString("kind")}")
            }
        }
        rule.waitForIdle()
        rule.runOnUiThread { nav.open(Screens.Activity.route(ActivityFilter.plugin("homeassistant"))) }
        rule.waitForIdle()
        rule.onNodeWithText("page ${Screens.Activity.route} item=plugin:homeassistant kind=null").assertIsDisplayed()
    }
}
