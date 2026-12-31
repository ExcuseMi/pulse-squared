package io.github.excusemi.pulsesquared

import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoMode
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.excusemi.pulsesquared.ui.design.LocalHostedBack

/**
 * Every page of the main screens and where it lives: the tab roots; the watch's sub-pages, which each tab hosts on its
 * own back stack ("Device/Alarms"), so Back stays within the tab; and the app-wide pages (settings, plugins, the
 * activity log), which are one page above the tabs and never in a tab's back stack. A route in none of the lists
 * cannot be opened (MainRoutesTest lists [Screens.all] against these).
 */
object MainRoutes {
    val tabRoots: List<Screens> = listOf(Screens.Today, Screens.Activities, Screens.Sleep, Screens.Routines, Screens.Device)

    val subPages: List<Screens> = listOf(
        Screens.Alarms, Screens.WatchAlarms, Screens.WatchTimer, Screens.NotificationSettings, Screens.TideOnWatch,
        Screens.WorkoutSettings, Screens.WorkoutActivity, Screens.HeartZones, Screens.LiveWorkout, Screens.Category, Screens.WatchTime, Screens.Battery, Screens.WatchTemperature,
        Screens.Detail, Screens.Source,
        Screens.WhileRoutine, Screens.Routine, Screens.RoutineRun, Screens.RoutinesSent, Screens.OnTheWatch, Screens.Slot,
        Screens.Tide, Screens.Timeline, Screens.WatchSettings, Screens.WatchModes, Screens.WorldTime,
    )

    val appPages: List<Screens> = listOf(
        Screens.Activity, Screens.Search, Screens.Integrations, Screens.Settings, Screens.About, Screens.Troubleshooting, Screens.Permissions, Screens.BuildYourOwn, Screens.PhoneEvents, Screens.FreeDays, Screens.HomeWidget, Screens.HomeWidgetChoice, Screens.AppLog, Screens.Plugin, Screens.PluginOwn, Screens.UserPlugin,
        Screens.Connections, Screens.Messages, Screens.BuzzPatterns, Screens.TestNotification,
    )

    /** The tab name of an app-wide page ([TabPage.tab]): it belongs to no tab. */
    const val APP = "app"

    /** True for an app-wide page's route, its arguments filled in or not ("Plugin/x", "Plugin/{id}"). */
    fun isAppPage(route: String?): Boolean = route != null && appPages.any { base(it.route) == base(route) }

    /** A route without its arguments: "Plugin" of "Plugin/x", "Activity" of "Activity?kind=watch". */
    private fun base(route: String) = route.substringBefore('/').substringBefore('?')

    /** The nested graph of a tab. */
    fun graph(tab: String) = "tab:$tab"

    /** [route] (a sub-page's, with its arguments filled in) inside [tab]. */
    fun page(tab: String, route: String) = "$tab/$route"

    /** The tab a destination belongs to: its own name for a root, the first part for a sub-page; null for none. */
    fun tabOf(route: String?): String? = route?.substringBefore('/')?.takeIf { r -> tabRoots.any { it.route == r } }

    /** The sub-page a destination route ("Device/Category/{id}") stands for; the tab root for a root. */
    fun screenOf(route: String?): Screens? {
        val r = route ?: return null
        tabRoots.firstOrNull { it.route == r }?.let { return it }
        appPages.firstOrNull { it.route == r }?.let { return it }
        val rest = r.substringAfter('/', "")
        return subPages.firstOrNull { it.route == rest }
    }
}

/** One page on screen: the tab it is in, which page, and its back stack entry (for the arguments). */
data class TabPage(val tab: String, val screen: Screens, val entry: NavBackStackEntry)

/**
 * The navigation of the main screens: open a watch sub-page in the current tab or an app-wide page above the tabs, go
 * back, switch tabs.
 */
class TabNav(private val nav: NavHostController) {
    /** The page on screen, its arguments filled in ("Device/Category/x"); null before the first frame. */
    val route: String? get() {
        val e = nav.currentBackStackEntry ?: return null
        val r = e.destination.route ?: return null
        @Suppress("DEPRECATION")
        return Regex("\\{([^\\}]+)\\}").replace(r) { m -> e.arguments?.get(m.groupValues[1])?.toString() ?: m.value }
    }

    /** The tab of the page on screen, or under the app-wide page on screen (Today before the first frame). */
    val currentTab: String get() =
        nav.currentBackStack.value.asReversed().firstNotNullOfOrNull { MainRoutes.tabOf(it.destination.route) } ?: Screens.Today.route

    /**
     * Opens [route] (arguments filled in: [Screens.Category.route]): an app-wide page above the tabs, a watch sub-page
     * inside the current tab.
     */
    fun open(route: String) = nav.navigate(if (MainRoutes.isAppPage(route)) route else MainRoutes.page(currentTab, route))

    /** Opens the sub-page [route] in [tab], from an app-wide page: those close first (they are never in a tab's back stack). */
    fun openIn(tab: String, route: String) {
        select(tab)
        nav.navigate(MainRoutes.page(tab, route))
    }

    fun back() { nav.popBackStack() }

    /**
     * A tap on a tab closes the app-wide pages that show; then another tab shows with its own back stack as it was
     * left, the current tab goes back to its root. An app-wide page is never saved into a tab's state.
     */
    fun select(tab: String) {
        while (MainRoutes.isAppPage(nav.currentDestination?.route) && nav.popBackStack()) Unit
        io.github.excusemi.pulsesquared.ui.today.TodayAgain.ask(atOnce = tab == Screens.Today.route)
        if (tab == currentTab) {
            nav.popBackStack(tab, inclusive = false)
            return
        }
        nav.navigate(MainRoutes.graph(tab)) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    /** Back to the start tab's root, every other page closed (the inactivity timeout). */
    fun home() {
        io.github.excusemi.pulsesquared.ui.today.TodayAgain.ask(atOnce = true)
        nav.popBackStack(Screens.Today.route, inclusive = false)
    }
}

/**
 * The actions of the top bar, the same on every tab: Watch controls (beside the sync icon, [onControls] opens its
 * sheet; none without it), Search and App settings, each one tap (App settings opens an app-wide page above the tabs).
 * Activity and Profile and goals are rows in App settings, so the bar keeps few icons that read at a glance, and all
 * fit with their 48 dp touch targets on a small phone at a large font size (TopBarFitTest). [newUpdate]: a downloaded
 * version waits that the person has not seen yet; App settings carries a small accent dot ([NewDot]) until its About
 * page showed the update row; while it shows, App settings opens About straight away (its Version group with the
 * update rows is at the top), and Back from there returns to where the person was. No notification, dialog or banner.
 */
@Composable
fun androidx.compose.foundation.layout.RowScope.MainTopActions(onControls: (() -> Unit)? = null, newUpdate: Boolean = false, open: (String) -> Unit) {
    if (onControls != null) androidx.compose.material3.IconButton(onClick = onControls,
        modifier = androidx.compose.ui.Modifier.testTag(io.github.excusemi.pulsesquared.ui.device.WATCH_CONTROLS_ACTION_TAG)) {
        Icon(Icons.Filled.Watch, contentDescription = stringResource(R.string.wc_title))
    }
    androidx.compose.material3.IconButton(onClick = { open(Screens.Search.route) }, modifier = androidx.compose.ui.Modifier.testTag(SEARCH_ACTION_TAG)) {
        Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.sr_title))
    }
    androidx.compose.material3.IconButton(onClick = { open(if (newUpdate) Screens.About.route else Screens.Settings.route) },
        modifier = androidx.compose.ui.Modifier.testTag(SETTINGS_ACTION_TAG)) {
        val label = stringResource(R.string.app_settings)
        if (!newUpdate) Icon(Icons.Filled.Settings, contentDescription = label)
        else Box {
            Icon(Icons.Filled.Settings, contentDescription = "$label, ${stringResource(R.string.update_new_version)}")
            io.github.excusemi.pulsesquared.ui.design.NewDot(androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.TopEnd)
                .offset(x = 2.dp, y = (-2).dp))
        }
    }
}

/**
 * Opens what a search result points at: its row is marked once its page shows it ([io.github.excusemi.pulsesquared.search.SearchFocus]);
 * a watch page opens in its tab (the Watch tab when this watch has no such tab), an app page above the tabs.
 */
fun openSearchResult(e: io.github.excusemi.pulsesquared.search.SearchEntry, tabs: List<MainTab>, nav: TabNav) {
    // Watch controls is a sheet, not a page: over the Watch tab.
    if (e.key.startsWith(io.github.excusemi.pulsesquared.ui.device.WATCH_CONTROLS_SEARCH_KEY)) {
        nav.select(Screens.Device.route)
        io.github.excusemi.pulsesquared.ui.device.WatchControlsOpen.ask()
        return
    }
    io.github.excusemi.pulsesquared.search.SearchFocus.go(e)
    val tab = e.tab?.let { t -> if (tabs.any { it.route == t }) t else Screens.Device.route }
    when {
        tab == null -> nav.open(e.route)
        e.route == tab -> nav.select(tab)
        else -> nav.openIn(tab, e.route)
    }
}

const val SEARCH_ACTION_TAG = "top-search"
const val SETTINGS_ACTION_TAG = "top-settings"

/** One tab of the bottom bar. */
data class MainTab(@androidx.annotation.StringRes val label: Int, val icon: androidx.compose.ui.graphics.vector.ImageVector, val route: String)

/**
 * What the bottom bar needs to know of the watch ([of]): health data (the H5600 family) gives Today, Workouts and
 * Sleep; [tide] where the driver has tides (a card on Today).
 */
data class TabCaps(
    val health: Boolean = true,
    val workouts: Boolean = health,
    val sleep: Boolean = health,
    val worldCities: Boolean = false,
    val alarmCount: Int = 0,
    val tide: Boolean = false,
    /** The watch shows phone notifications (its driver lists them): the notification rows of the Watch tab. */
    val notifications: Boolean = health,
) {
    companion object {
        /** The tabs of the watch named [name]; a name not known yet (no watch so far) keeps the health tabs, as before. */
        fun of(name: String): TabCaps {
            if (name.isBlank()) return TabCaps()
            val health = io.github.excusemi.pulsesquared.ui.devices.WatchTabs.hasHealth(name)
            val caps = io.github.excusemi.pulsesquared.watchvalues.WatchCaps
            return TabCaps(
                health = health,
                workouts = caps.has(org.avmedia.gshockapi.driver.Keys.WORKOUTS, name) { health },
                sleep = caps.has(org.avmedia.gshockapi.driver.Keys.SLEEP, name) { health },
                worldCities = caps.has(org.avmedia.gshockapi.driver.Keys.worldCity(0), name),
                alarmCount = if (caps.has(org.avmedia.gshockapi.driver.Keys.ALARMS, name)) caps.alarmCount(name) { 0 } else 0,
                tide = io.github.excusemi.pulsesquared.catalog.Capabilities.hasTide(name),
                notifications = caps.has(org.avmedia.gshockapi.driver.Keys.NOTIFICATION, name) { health },
            )
        }
    }
}

/** What a bottom bar holds. */
const val MAX_TABS = 5

/**
 * The bottom bar, in a fixed order: Today, Workouts, Sleep, Routines, Watch, each where the watch has it ([TabCaps]);
 * at most [MAX_TABS]. With health data: all five (the tide is a card on Today). Without: Routines and Watch only.
 */
fun mainTabs(caps: TabCaps = TabCaps()): List<MainTab> {
    val first = listOfNotNull(MainTab(R.string.misc_tab_today, Icons.Filled.Favorite, Screens.Today.route).takeIf { caps.health })
    val middle = listOfNotNull(
        MainTab(R.string.misc_tab_activities, Icons.Filled.DirectionsRun, Screens.Activities.route).takeIf { caps.workouts },
        MainTab(R.string.misc_tab_sleep, Icons.Filled.Bedtime, Screens.Sleep.route).takeIf { caps.sleep },
    )
    val last = listOf(
        MainTab(R.string.rt_tab, Icons.Filled.AutoMode, Screens.Routines.route),
        MainTab(R.string.misc_tab_device, Icons.Filled.Watch, Screens.Device.route),
    )
    return first + middle.take(MAX_TABS - first.size - last.size) + last
}

private const val SLIDE_MS = 280

/** A move within a tab, or to or from an app-wide page: it slides; a tab switch fades. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.sameTab(): Boolean =
    MainRoutes.tabOf(initialState.destination.route) == MainRoutes.tabOf(targetState.destination.route) ||
        MainRoutes.isAppPage(initialState.destination.route) || MainRoutes.isAppPage(targetState.destination.route)

/**
 * The main screens: every page of [tabs] in one scaffold whose bottom bar always shows. Each tab has its own back
 * stack; a sub-page slides in from the side within its tab (and out again with the back gesture, predictive back
 * included), a tab switch fades. [page] draws a page with the [TabNav] to move on.
 */
@Composable
fun MainTabsHost(
    tabs: List<MainTab>,
    modifier: Modifier = Modifier,
    nav: NavHostController = rememberNavController(),
    /** Back to the watch shown before (another watch was opened); null: none. */
    backToWatch: (() -> Unit)? = null,
    page: @Composable (TabPage, TabNav) -> Unit,
) {
    val tabNav = remember(nav) { TabNav(nav) }
    // The testing build's remote session opens pages through it.
    androidx.compose.runtime.DisposableEffect(tabNav) {
        val detach = io.github.excusemi.pulsesquared.flavor.Flavor.support.attachTabs(tabNav)
        onDispose { detach() }
    }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    // An app-wide page belongs to no tab: none is selected while it shows.
    val current = if (MainRoutes.isAppPage(route)) "" else MainRoutes.tabOf(route) ?: Screens.Today.route
    // The tab on screen is gone (another watch opened, without health data): the Watch tab; the start (Today, hidden
    // for a watch without health data) gives the first tab.
    // Only once the graph is there (the first entry): before it no tab can be selected.
    androidx.compose.runtime.LaunchedEffect(tabs, current, entry == null) {
        if (entry != null && current.isNotEmpty() && tabs.none { it.route == current }) {
            tabNav.select(if (current == Screens.Today.route) tabs.first().route else Screens.Device.route)
        }
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val resumed by remember(lifecycle) { lifecycle.currentStateFlow.map { it.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) } }.collectAsState(false)
    // What was tapped outside the app opens in the activity in front only: another one of the app behind it would take the tap,
    // unseen, while the one in front is still being made (again: another font size, language).
    val opens = resumed && entry != null
    // The workout GPS notification was tapped: the live page in Workouts (in the current tab for a watch without it).
    val openLive by io.github.excusemi.pulsesquared.runlocation.LiveWorkoutOpen.asked.collectAsState()
    androidx.compose.runtime.LaunchedEffect(openLive, opens) {
        if (!openLive || !opens) return@LaunchedEffect
        io.github.excusemi.pulsesquared.runlocation.LiveWorkoutOpen.consumed()
        val runs = io.github.excusemi.pulsesquared.runlocation.LiveWorkout.state.value != null
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.Workouts,
            "Workout GPS notification tapped: " + if (runs) "the live page opens" else "no session runs, the app opens")
        if (runs && MainRoutes.screenOf(route) != Screens.LiveWorkout) {
            if (tabs.any { it.route == Screens.Activities.route }) tabNav.openIn(Screens.Activities.route, Screens.LiveWorkout.route)
            else tabNav.open(Screens.LiveWorkout.route)
        }
    }
    // A wake-up alarm notification was tapped: the wake-up alarm page in the Watch tab.
    val openWakeUp by io.github.excusemi.pulsesquared.wakeup.WakeUpOpen.asked.collectAsState()
    androidx.compose.runtime.LaunchedEffect(openWakeUp, opens) {
        if (!openWakeUp || !opens) return@LaunchedEffect
        io.github.excusemi.pulsesquared.wakeup.WakeUpOpen.consumed()
        val there = MainRoutes.screenOf(route) == Screens.Alarms
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
            "Wake-up notification tapped: " + if (there) "the alarm page already shows" else "the alarm page opens")
        if (!there) tabNav.openIn(Screens.Device.route, Screens.Alarms.route)
    }
    // The home screen widget was tapped: Today, its pages closed (a watch without it: the tab that shows), then the page of
    // the value tapped, as from Today's card: Back leads where it leads from there.
    val openToday by io.github.excusemi.pulsesquared.ui.today.TodayOpen.asked.collectAsState()
    androidx.compose.runtime.LaunchedEffect(openToday, opens) {
        val tapped = openToday
        if (tapped == null || !opens) return@LaunchedEffect
        io.github.excusemi.pulsesquared.ui.today.TodayOpen.consumed()
        if (tabs.any { it.route == Screens.Today.route }) {
            tabNav.select(Screens.Today.route)
            // Another tab showed: Today came back with the page it was left on.
            tabNav.home()
            if (tapped.measure != null) tabNav.open(Screens.Detail.route(tapped.measure))
            else if (tapped == io.github.excusemi.pulsesquared.ui.today.TodayOpen.Page.SLEEP && tabs.any { it.route == Screens.Sleep.route }) {
                // The newest night, not one picked before, nor the page the tab was left on.
                io.github.excusemi.pulsesquared.ui.today.TimelineOpen.night.value = io.github.excusemi.pulsesquared.ui.today.TimelineOpen.NEWEST
                tabNav.select(Screens.Sleep.route)
                tabNav.select(Screens.Sleep.route)
            }
        }
    }
    // Without Today on the bar, Back on a tab's root goes to the first tab, and from there leaves the app (the start
    // under it is hidden: going back to it would only open the first tab again).
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    androidx.activity.compose.BackHandler(enabled = tabs.none { it.route == Screens.Today.route } && tabs.any { it.route == route }) {
        if (route != tabs.first().route) tabNav.select(tabs.first().route) else activity?.moveTaskToBack(true)
    }
    // The Sleep and Workouts dots ([TabNews]): the tab on screen while the app is in front; opening a tab (for Sleep
    // also a night's detail) clears its dot.
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val dots = TabNews.dots.collectAsState().value.map { it.route }.toSet()
    val measure = entry?.arguments?.getString("measure")
    androidx.compose.runtime.LaunchedEffect(Unit) { TabNews.load(appContext) }
    androidx.compose.runtime.LaunchedEffect(current, measure, resumed) {
        TabNews.shown = current.takeIf { resumed }
        if (!resumed) return@LaunchedEffect
        TabNews.Tab.entries.firstOrNull { it.route == current }?.let { TabNews.opened(appContext, it) }
        if (MainRoutes.screenOf(route) == Screens.Detail && io.github.excusemi.pulsesquared.ui.detail.Measure.of(measure)?.nightly == true)
            TabNews.opened(appContext, TabNews.Tab.SLEEP)
    }
    // A short window (a phone in landscape): the tabs on a rail at the side and one-line top bars, so a page keeps its
    // height. Measured in layout: the window's own height, not the screen's.
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxSize()) {
    val compact = maxHeight < io.github.excusemi.pulsesquared.ui.design.COMPACT_HEIGHT
    androidx.compose.foundation.layout.Row(Modifier.fillMaxSize()) {
    if (compact) MainNavRail(tabs, current, dots, tabNav::select)
    CompositionLocalProvider(io.github.excusemi.pulsesquared.ui.design.LocalCompactHeight provides compact) {
    Scaffold(
        modifier = Modifier.weight(1f).fillMaxHeight(),
        containerColor = MaterialTheme.colorScheme.background,
        // The top inset is the page's own frame (SwFrame); the bar takes the bottom one; the rail takes the start.
        contentWindowInsets = if (compact) WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.End)
            else WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
        bottomBar = { if (!compact) MainBottomBar(tabs, current, dots, tabNav::select) },
        // While a phone GPS workout runs: its bar over every page but the live page itself. The bar takes the status
        // bar inset; the page below gets none (the content padding consumes it). The power saving question goes with it.
        topBar = { LiveWorkoutBar(tabs, route, tabNav); io.github.excusemi.pulsesquared.ui.activities.GpsPowerPrompt() },
    ) { padding ->
        CompositionLocalProvider(LocalHostedBack provides true) {
            NavHost(
                navController = nav,
                startDestination = MainRoutes.graph(Screens.Today.route),
                modifier = Modifier.padding(padding).consumeWindowInsets(padding),
                enterTransition = { if (sameTab()) slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.Start, tween(SLIDE_MS)) else fadeIn(tween(SLIDE_MS)) },
                exitTransition = { if (sameTab()) slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.Start, tween(SLIDE_MS)) { it / 4 } else fadeOut(tween(SLIDE_MS)) },
                popEnterTransition = { if (sameTab()) slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.End, tween(SLIDE_MS)) { it / 4 } else fadeIn(tween(SLIDE_MS)) },
                popExitTransition = { if (sameTab()) slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.End, tween(SLIDE_MS)) else fadeOut(tween(SLIDE_MS)) },
            ) {
                MainRoutes.appPages.forEach { app ->
                    composable(app.route, arguments = argumentsOf(app)) { e -> page(TabPage(MainRoutes.APP, app, e), tabNav) }
                }
                MainRoutes.tabRoots.forEach { root ->
                    navigation(startDestination = root.route, route = MainRoutes.graph(root.route)) {
                        composable(root.route) { e -> page(TabPage(root.route, root, e), tabNav) }
                        MainRoutes.subPages.forEach { sub ->
                            composable(MainRoutes.page(root.route, sub.route), arguments = argumentsOf(sub)) { e ->
                                page(TabPage(root.route, sub, e), tabNav)
                            }
                        }
                    }
                }
            }
            // After another watch was opened: Back on a tab's root opens the one before (one level). After the NavHost, so
            // it comes before its back and the ones above.
            androidx.activity.compose.BackHandler(enabled = backToWatch != null && tabs.any { it.route == route }) { backToWatch?.invoke() }
        }
    }
    }
    }
    }
}

const val NAV_RAIL_TAG = "main-nav-rail"

/** The tabs on a rail at the start, for a short window ([io.github.excusemi.pulsesquared.ui.design.COMPACT_HEIGHT]): as the bottom bar, upright. */
@Composable
fun MainNavRail(tabs: List<MainTab>, current: String?, dots: Set<String> = emptySet(), onSelect: (String) -> Unit) {
    val labels = tabs.map { stringResource(it.label) }
    androidx.compose.foundation.layout.Row(Modifier.fillMaxHeight().testTag(NAV_RAIL_TAG)) {
        androidx.compose.material3.NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainer,
            windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)) {
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            tabs.forEachIndexed { i, tab ->
                androidx.compose.material3.NavigationRailItem(
                    selected = tab.route == current || (current == null && tab.route == Screens.Today.route),
                    onClick = { onSelect(tab.route) },
                    icon = { TabIcon(tab, labels[i], tab.route in dots) },
                    label = { Text(labels[i], style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                    alwaysShowLabel = true,
                    colors = androidx.compose.material3.NavigationRailItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                )
            }
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
        }
        Box(Modifier.fillMaxHeight().width(1.dp).background(MaterialTheme.colorScheme.outline))
    }
}

/**
 * The active workout's bar ([io.github.excusemi.pulsesquared.ui.activities.ActiveWorkoutBanner]) while a phone GPS
 * workout runs, not on the live page; about every 2 s while the app is in front. A tap opens the live page in Workouts
 * (in the current tab for a watch without that tab).
 */
@Composable
internal fun LiveWorkoutBar(tabs: List<MainTab>, route: String?, tabNav: TabNav) {
    val live by remember { io.github.excusemi.pulsesquared.runlocation.LiveWorkout.snapshots() }
        .collectAsStateWithLifecycle(null)
    // Gone at once when the session ends (the snapshots wait out their 2 s).
    val runs by remember { io.github.excusemi.pulsesquared.runlocation.LiveWorkout.state.map { it != null }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(false)
    val (s, now) = live?.takeIf { runs } ?: return
    if (MainRoutes.screenOf(route) == Screens.LiveWorkout) return
    val miles by io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState()
    io.github.excusemi.pulsesquared.ui.activities.ActiveWorkoutBanner(s, now, miles, modifier = Modifier.statusBarsPadding(), onOpen = {
        if (tabs.any { it.route == Screens.Activities.route }) tabNav.openIn(Screens.Activities.route, Screens.LiveWorkout.route)
        else tabNav.open(Screens.LiveWorkout.route)
    })
}

private fun argumentsOf(s: Screens) = when (s) {
    Screens.Category, Screens.WhileRoutine, Screens.Routine, Screens.RoutineRun, Screens.Slot -> listOf(navArgument("id") { type = NavType.StringType })
    Screens.Source -> listOf(navArgument("key") { type = NavType.StringType })
    Screens.Plugin, Screens.PluginOwn -> listOf(navArgument("id") { type = NavType.StringType })
    Screens.HomeWidgetChoice -> listOf(navArgument("id") { type = NavType.IntType })
    Screens.UserPlugin -> listOf(navArgument("host") { type = NavType.StringType }, navArgument("id") { type = NavType.StringType })
    Screens.WorkoutActivity -> listOf(navArgument("activity") { type = NavType.IntType })
    Screens.Detail -> listOf(
        navArgument("measure") { type = NavType.StringType },
        navArgument("day") { type = NavType.StringType; nullable = true; defaultValue = null },
    )
    Screens.Activity -> listOf(
        navArgument("kind") { type = NavType.StringType; nullable = true; defaultValue = null },
        navArgument("item") { type = NavType.StringType; nullable = true; defaultValue = null },
    )
    else -> emptyList()
}

/**
 * A tab's icon; [new]: a night or workout came in that was not looked at yet ([TabNews]): the small accent dot of
 * App settings' update hint ([io.github.excusemi.pulsesquared.ui.design.NewDot]) and ", new" for a screen reader.
 */
@Composable
private fun TabIcon(tab: MainTab, label: String, new: Boolean) {
    if (!new) { Icon(tab.icon, contentDescription = label); return }
    Box {
        Icon(tab.icon, contentDescription = "$label, ${stringResource(R.string.misc_tab_new)}")
        io.github.excusemi.pulsesquared.ui.design.NewDot(Modifier.align(androidx.compose.ui.Alignment.TopEnd).offset(x = 2.dp, y = (-2).dp))
    }
}

/**
 * The bottom bar: two to five tabs on one floating pill (the card's surface on the page, a margin around it, no line
 * above); the selected tab on its own accent-tinted pill, its icon in the accent and its label in the text ink. [dots]: the routes with a [TabIcon] dot.
 */
@Composable
fun MainBottomBar(tabs: List<MainTab>, current: String?, dots: Set<String> = emptySet(), onSelect: (String) -> Unit) {
    val labels = tabs.map { stringResource(it.label) }
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(start = BAR_MARGIN, end = BAR_MARGIN, top = 6.dp, bottom = 8.dp),
    ) {
        // One size for every label: the largest at which each fits its tab with a margin (a large font size in Dutch
        // made one label smaller than the rest and the outer ones touch the screen's edges).
        val labelSize = tabLabelSize(labels, maxWidth - BAR_INSET * 2 - 12.dp)
        androidx.compose.material3.Surface(
            Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.CircleShape, color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant, shadowElevation = 3.dp,
        ) {
            androidx.compose.foundation.layout.Row(
                Modifier.padding(BAR_INSET).height(androidx.compose.foundation.layout.IntrinsicSize.Min).selectableGroup(),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                tabs.forEachIndexed { i, tab ->
                    val selected = tab.route == current || (current == null && tab.route == Screens.Today.route)
                    // Colour on the mark, the word in ink: the selected icon in the accent, its label in the text ink.
                    val iconInk = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    val labelInk = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    Column(
                        Modifier.weight(1f).fillMaxHeight().clip(androidx.compose.foundation.shape.CircleShape)
                            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                            .selectable(selected = selected, role = androidx.compose.ui.semantics.Role.Tab, onClick = { onSelect(tab.route) })
                            .padding(vertical = 8.dp),
                        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                    ) {
                        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides iconInk) { TabIcon(tab, labels[i], tab.route in dots) }
                        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides labelInk) {
                            androidx.compose.foundation.layout.Spacer(Modifier.height(2.dp))
                            TabLabel(labels[i], labelSize)
                        }
                    }
                }
            }
        }
    }
}

/** The floating bar's margin to the screen's sides, and the room between its edge and the tabs. */
private val BAR_MARGIN = 12.dp
private val BAR_INSET = 6.dp

/** Room between two tabs (the bar's spacing) and kept free on both sides of a label. */
private val TAB_GAP = 8.dp
private val LABEL_MARGIN = 6.dp

/**
 * The largest label size, from the theme's down to 8 sp in steps of 0.5 sp, at which every label's longest word fits
 * its tab ([barWidth] shared by all tabs, a gap between them and a margin on both sides of each label).
 */
@Composable
private fun tabLabelSize(labels: List<String>, barWidth: androidx.compose.ui.unit.Dp): androidx.compose.ui.unit.TextUnit {
    val style = MaterialTheme.typography.labelMedium
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    return androidx.compose.runtime.remember(labels, barWidth, style, density) {
        val n = labels.size.coerceAtLeast(1)
        val room = with(density) { ((barWidth - TAB_GAP * (n + 1)) / n - LABEL_MARGIN * 2).toPx() }
        val words = labels.flatMap { it.split(' ') }.filter { it.isNotEmpty() }
        var size = style.fontSize.value
        while (size > 8f && words.any { measurer.measure(it, style.copy(fontSize = size.sp), maxLines = 1, softWrap = false).size.width > room }) size -= 0.5f
        size.coerceAtLeast(8f).sp
    }
}

/**
 * A tab's name in full at [size] (the same for every tab): two lines where a space allows it ("Stappen &" /
 * "hartslag"), never a word broken over two lines.
 */
@Composable
private fun TabLabel(text: String, size: androidx.compose.ui.unit.TextUnit) {
    val style = MaterialTheme.typography.labelMedium
    Text(
        text, style = style.copy(fontSize = size), maxLines = if (' ' in text) 2 else 1, softWrap = ' ' in text, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}
