package io.github.excusemi.pulsesquared

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlinx.coroutines.launch
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Every page of the main screens is hosted under the tab scaffold: the bottom bar always shows, a watch sub-page opens
 * in the current tab, Back stays within the tab, a tap on the current tab goes back to its root, and each tab keeps
 * its own back stack; an app-wide page (settings, plugins, the activity log) is one page above the tabs that a tab
 * switch closes. The real host ([MainTabsHost]) with a stand-in for each page.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class MainRoutesTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: TabNav

    /** Every tab root on the bar: each can be opened. */
    private val allTabs = mainTabs(TabCaps(tide = true))

    private fun host() {
        rule.setContent {
            MainTabsHost(allTabs) { p, n ->
                nav = n
                Text("page ${p.tab}:${p.screen.route}")
            }
        }
        rule.waitForIdle()
    }

    private fun shows(tab: String, route: String) {
        rule.onNodeWithText("page $tab:$route").assertIsDisplayed()
        // The bottom bar is there on every page.
        rule.onNodeWithText("Watch").assertIsDisplayed()
    }

    private fun onUi(block: () -> Unit) { rule.runOnUiThread(block); rule.waitForIdle() }

    private fun pressBack() = onUi { rule.activity.onBackPressedDispatcher.onBackPressed() }

    /** A tap on a value of the home screen widget: its page as from Today's card, whatever showed before, and Back leads to Today. */
    @Test fun aTapOnTheWidgetOpensThePageOfTheValue() {
        host()
        fun tap(page: io.github.excusemi.pulsesquared.ui.today.TodayOpen.Page) = onUi {
            io.github.excusemi.pulsesquared.ui.today.TodayOpen.onIntent(rule.activity, io.github.excusemi.pulsesquared.ui.today.TodayOpen.intent(rule.activity, page))
        }
        val before = listOf<() -> Unit>({}, { nav.select(Screens.Device.route) }, { nav.open(Screens.Settings.route) }, { nav.openIn(Screens.Sleep.route, Screens.Alarms.route) })
        for (from in before) for (page in io.github.excusemi.pulsesquared.ui.today.TodayOpen.Page.entries) {
            onUi(from)
            tap(page)
            when {
                page.measure != null -> {
                    shows(Screens.Today.route, Screens.Detail.route)
                    assertTrue(nav.route, nav.route == "Today/" + Screens.Detail.route(page.measure) || nav.route!!.startsWith("Today/Detail/${page.measure.name}"))
                }
                page == io.github.excusemi.pulsesquared.ui.today.TodayOpen.Page.SLEEP -> {
                    shows(Screens.Sleep.route, Screens.Sleep.route)
                    assertEquals(io.github.excusemi.pulsesquared.ui.today.TimelineOpen.NEWEST, io.github.excusemi.pulsesquared.ui.today.TimelineOpen.night.value)
                    io.github.excusemi.pulsesquared.ui.today.TimelineOpen.night.value = null
                }
                else -> shows(Screens.Today.route, Screens.Today.route)
            }
            if (page != io.github.excusemi.pulsesquared.ui.today.TodayOpen.Page.TODAY) pressBack()
            shows(Screens.Today.route, Screens.Today.route)
            assertEquals("once", null, io.github.excusemi.pulsesquared.ui.today.TodayOpen.asked.value)
        }
    }

    private fun filled(s: Screens): String = when (s) {
        Screens.Category -> Screens.Category.route("watch")
        Screens.Plugin -> Screens.Plugin.route("homeassistant")
        Screens.HomeWidgetChoice -> Screens.HomeWidgetChoice.route(3)
        Screens.PluginOwn -> Screens.PluginOwn.route("homeassistant")
        Screens.WorkoutActivity -> Screens.WorkoutActivity.route(3)
        Screens.Source -> Screens.Source.route("app:calendar/link:fam")
        Screens.Activity -> Screens.Activity.route()
        else -> s.route
    }

    @Test
    fun everyRouteIsATabRootASubPageOfTheTabsOrAnAppPage() {
        val lists = MainRoutes.tabRoots + MainRoutes.subPages + MainRoutes.appPages
        assertEquals("a route is in one list only", lists.size, lists.toSet().size)
        val outside = Screens.all.filter { it !in lists }.map { it.route }
        assertEquals("routes outside the tab scaffold", emptyList<String>(), outside)
        assertTrue("the routes are found", Screens.all.size >= 18)
    }

    @Test
    fun aLinkFromAnAppPageOpensTheSubPageInItsTabAndClosesTheAppPages() {
        host()
        onUi { nav.open(Screens.Settings.route) }
        onUi { nav.open(Screens.FreeDays.route) }
        shows(MainRoutes.APP, Screens.FreeDays.route)
        onUi { nav.openIn(Screens.Device.route, Screens.Alarms.route) }
        shows(Screens.Device.route, Screens.Alarms.route)
        // Back stays in the tab: the app-wide pages are closed, not under the sub-page.
        pressBack()
        shows(Screens.Device.route, Screens.Device.route)
    }

    @Test
    fun everySubPageOpensInsideEveryTabWithTheBottomBar() {
        host()
        for (tab in MainRoutes.tabRoots) {
            onUi { nav.select(tab.route) }
            shows(tab.route, tab.route)
            for (sub in MainRoutes.subPages) {
                onUi { nav.open(filled(sub)) }
                shows(tab.route, sub.route)
                assertEquals(tab.route, nav.currentTab)
                pressBack()
                shows(tab.route, tab.route)
            }
        }
    }

    @Test
    fun everyAppPageOpensAboveTheTabsFromEveryTab() {
        host()
        for (tab in MainRoutes.tabRoots) {
            onUi { nav.select(tab.route) }
            for (app in MainRoutes.appPages) {
                onUi { nav.open(filled(app)) }
                shows(MainRoutes.APP, app.route)
                assertEquals("the tab under it", tab.route, nav.currentTab)
                pressBack()
                shows(tab.route, tab.route)
            }
        }
    }

    @Test
    fun eachTabKeepsItsOwnBackStackAndATapOnTheCurrentTabGoesToItsRoot() {
        host()
        onUi { nav.open(Screens.Alarms.route) }
        onUi { nav.open(Screens.Category.route("watch")) }
        shows("Today", Screens.Category.route)
        rule.onNodeWithText("Watch").performClick()
        rule.waitForIdle()
        shows("Device", "Device")
        onUi { nav.open(Screens.NotificationSettings.route) }
        shows("Device", Screens.NotificationSettings.route)
        // Back to Today: its pages are as they were left.
        rule.onNodeWithText("Today").performClick()
        rule.waitForIdle()
        shows("Today", Screens.Category.route)
        pressBack()
        shows("Today", Screens.Alarms.route)
        // Device too.
        rule.onNodeWithText("Watch").performClick()
        rule.waitForIdle()
        shows("Device", Screens.NotificationSettings.route)
        // A tap on the tab that shows goes back to its root.
        rule.onNodeWithText("Watch").performClick()
        rule.waitForIdle()
        shows("Device", "Device")
    }

    /** Today shows today again: at once on a tap on its own tab, after the fade when it is left; a page opened from it keeps the day. */
    @Test
    fun theTabsTellTodayToShowTodayAgain() {
        val asks = mutableListOf<Boolean>()
        val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch { io.github.excusemi.pulsesquared.ui.today.TodayAgain.asks.collect { asks += it } }
        try {
            host()
            onUi { nav.open(Screens.Timeline.route) }
            pressBack()
            assertEquals("a page of the tab and back", emptyList<Boolean>(), asks)
            rule.onNodeWithText("Today").performClick()
            rule.waitForIdle()
            assertEquals(listOf(true), asks)
            rule.onNodeWithText("Sleep").performClick()
            rule.waitForIdle()
            assertEquals(listOf(true, false), asks)
        } finally { job.cancel() }
    }

    @Test
    fun backOnAnotherTabsRootGoesToTheStartTab() {
        host()
        rule.onNodeWithText("Sleep").performClick()
        rule.waitForIdle()
        shows("Sleep", "Sleep")
        pressBack()
        shows("Today", "Today")
    }

    private fun hostWithTopBar() {
        rule.setContent {
            MainTabsHost(allTabs) { p, n ->
                nav = n
                io.github.excusemi.pulsesquared.ui.design.SwScreen("page ${p.tab}:${p.screen.route}", actions = { MainTopActions(open = n::open) }) {}
            }
        }
        rule.waitForIdle()
    }

    /** A page for [route] shows, whichever tab or none it is in. */
    private fun onPage(route: String) =
        rule.onAllNodes(androidx.compose.ui.test.hasText(":$route", substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun tap(text: String) { rule.onNodeWithText(text).performClick(); rule.waitForIdle() }

    private val labels = mapOf("Today" to "Today", "Activities" to "Workouts", "Sleep" to "Sleep", "Routines" to "Routines", "Device" to "Watch")

    /** The Search icon of the top bar is on every tab and opens the one Search page above the tabs. */
    @Test
    fun theSearchIconOpensSearchFromEveryTab() {
        hostWithTopBar()
        for (tab in MainRoutes.tabRoots) {
            onUi { nav.select(tab.route) }
            rule.onNodeWithContentDescription("Search").performClick()
            rule.waitForIdle()
            shows(MainRoutes.APP, Screens.Search.route)
            pressBack()
            shows(tab.route, tab.route)
        }
    }

    /**
     * App settings is one tap from every tab and is never kept inside a tab: opened from tab A (and About opened from
     * it), a switch to tab B and back to A shows A's own page, not Settings.
     */
    @Test
    fun settingsIsOneTapFromEveryTabAndNeverStaysInsideOne() {
        hostWithTopBar()
        for (a in MainRoutes.tabRoots) for (b in MainRoutes.tabRoots.filter { it != a }) {
            tap(labels.getValue(a.route))
            tap(labels.getValue(a.route))
            shows(a.route, a.route)
            rule.onNodeWithContentDescription("App settings").performClick()
            rule.waitForIdle()
            assertTrue("Settings opens in one tap from $a", onPage(Screens.Settings.route))
            onUi { nav.open(Screens.About.route) }
            assertTrue(onPage(Screens.About.route))
            tap(labels.getValue(b.route))
            shows(b.route, b.route)
            tap(labels.getValue(a.route))
            assertTrue("Settings stayed in $a", !onPage(Screens.Settings.route))
            assertTrue("About stayed in $a", !onPage(Screens.About.route))
            shows(a.route, a.route)
        }
    }

    /**
     * The current layout: every old route still reaches its page. The Tide tab is a sub-page (the card on
     * Today opens it), Build your own is the Plugins page, the light and face categories are Watch settings, the old
     * calendar pages are Notifications; the dispatcher draws each of them.
     */
    @Test
    fun everyOldRouteReachesItsNewPage() {
        assertEquals(Screens.WatchSettings.route, io.github.excusemi.pulsesquared.ui.catalog.CategoryPages.routeOf("watch"))
        assertEquals(Screens.WatchSettings.route, io.github.excusemi.pulsesquared.ui.catalog.CategoryPages.routeOf("faces"))
        assertEquals("Profile and goals keeps its page", Screens.Category.route("health"), io.github.excusemi.pulsesquared.ui.catalog.CategoryPages.routeOf("health"))
        assertTrue(Screens.Tide in MainRoutes.subPages)
        assertTrue(Screens.Routines in MainRoutes.tabRoots)
        for (s in listOf(Screens.WatchSettings, Screens.OnTheWatch)) {
            assertTrue("$s opens inside a tab", s in MainRoutes.subPages)
        }
        for (s in listOf(Screens.Integrations, Screens.BuildYourOwn, Screens.PhoneEvents, Screens.Connections)) assertTrue("$s is an app page", s in MainRoutes.appPages)
        val nav = java.io.File("src/main/java/io/github/excusemi/pulsesquared/BottomNavigationBarWithPermissions.kt").readText()
        assertTrue("Build your own draws the Plugins page", "Screens.BuildYourOwn -> BuildOwnScreen" in nav)
        val plugins = java.io.File("src/main/java/io/github/excusemi/pulsesquared/plugins/ui/PluginsScreen.kt").readText()
        assertTrue("BuildOwnScreen is the Plugins page", Regex("fun BuildOwnScreen\\(.*\\n\\s*PluginsScreen\\(").containsMatchIn(plugins))
        assertTrue("the tide page has Back", "Screens.Tide -> TidePage(onOpenWatchTide = { open(Screens.TideOnWatch.route) }, onBack = back)" in nav)
        for (s in Screens.all) assertTrue("the dispatcher draws $s", Regex("Screens\\.${s::class.simpleName}\\b[^\\n]*->").containsMatchIn(nav))
    }

    @Test
    fun theTidePageOpensFromTodayWithBack() {
        host()
        onUi { nav.open(Screens.Tide.route) }
        shows("Today", Screens.Tide.route)
        pressBack()
        shows("Today", "Today")
    }

    /** A watch without health data: Today is hidden, the app starts on its first tab and Back on a tab root goes there. */
    @Test
    fun withoutHealthDataTheFirstTabIsTheStartAndBackGoesThere() {
        val tabs = mainTabs(TabCaps(health = false, worldCities = true, alarmCount = 4))
        assertEquals(listOf(Screens.Routines.route, Screens.Device.route), tabs.map { it.route })
        rule.setContent {
            MainTabsHost(tabs) { p, n ->
                nav = n
                Text("page ${p.tab}:${p.screen.route}")
            }
        }
        rule.waitForIdle()
        shows(Screens.Routines.route, Screens.Routines.route)
        rule.onNodeWithText("Today").assertDoesNotExist()
        rule.onNodeWithText("Watch").performClick()
        rule.waitForIdle()
        shows(Screens.Device.route, Screens.Device.route)
        pressBack()
        shows(Screens.Routines.route, Screens.Routines.route)
    }
}
