package io.github.excusemi.pulsesquared

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.EntryPointAccessors
import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.di.ApplicationContextEntryPoint
import io.github.excusemi.pulsesquared.plugin.jsruntime.RuntimePage
import io.github.excusemi.pulsesquared.plugins.ui.BuildOwnScreen
import io.github.excusemi.pulsesquared.plugins.ui.PluginPageScreen
import io.github.excusemi.pulsesquared.plugins.ui.PluginScreen
import io.github.excusemi.pulsesquared.plugins.ui.PluginScreenState
import io.github.excusemi.pulsesquared.plugins.ui.PluginsScreen
import io.github.excusemi.pulsesquared.plugins.ui.PluginsViewModel
import io.github.excusemi.pulsesquared.plugins.ui.UserPluginPageScreen
import io.github.excusemi.pulsesquared.services.InactivityHandler
import io.github.excusemi.pulsesquared.services.InactivityTimeout
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.LinkKeeper
import io.github.excusemi.pulsesquared.session.LinkState
import io.github.excusemi.pulsesquared.session.OpenOnConnect
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.SessionState
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.ui.activities.ActivitiesScreen
import io.github.excusemi.pulsesquared.ui.alarms.AlarmsScreen
import io.github.excusemi.pulsesquared.ui.battery.BatteryScreen
import io.github.excusemi.pulsesquared.ui.common.AppSnackbar
import io.github.excusemi.pulsesquared.ui.design.LocalTopStatus
import io.github.excusemi.pulsesquared.ui.design.LocalWatchConnected
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceScreen
import io.github.excusemi.pulsesquared.ui.device.TimeScreen
import io.github.excusemi.pulsesquared.ui.devices.WatchChip
import io.github.excusemi.pulsesquared.ui.settings.AboutScreen
import io.github.excusemi.pulsesquared.ui.settings.AppLogScreen
import io.github.excusemi.pulsesquared.ui.settings.FreeDaysLinks
import io.github.excusemi.pulsesquared.ui.settings.FreeDaysScreen
import io.github.excusemi.pulsesquared.ui.settings.PhoneEventsScreen
import io.github.excusemi.pulsesquared.ui.settings.SettingsLinks
import io.github.excusemi.pulsesquared.ui.settings.SettingsScreen
import io.github.excusemi.pulsesquared.ui.settings.TroubleshootingScreen
import io.github.excusemi.pulsesquared.ui.sleep.SleepScreen
import io.github.excusemi.pulsesquared.ui.tide.TidePage
import io.github.excusemi.pulsesquared.ui.today.MeasurementHintSource
import io.github.excusemi.pulsesquared.ui.today.TodayScreen
import io.github.excusemi.pulsesquared.ui.watchhealth.HeartZonesScreen
import io.github.excusemi.pulsesquared.ui.watchhealth.NotificationSettingsScreen
import io.github.excusemi.pulsesquared.ui.catalog.CategoryHook
import io.github.excusemi.pulsesquared.ui.catalog.CategoryPage
import io.github.excusemi.pulsesquared.ui.catalog.CategoryPages
import io.github.excusemi.pulsesquared.ui.watchhealth.TideScreen
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutActivityScreen
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutSettingsListScreen
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.LastSeenAndroid
import io.github.excusemi.pulsesquared.watch.WatchIds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BottomNavigationBarWithPermissions(
    repository: GShockRepository,
    sessionStateFlow: StateFlow<SessionState>,
    onOpenWatchList: () -> Unit = {},
    keepsLink: () -> Boolean = { false },
    /** Lets the shown watch go after inactivity (several watches: only its own link). */
    disconnectShown: (() -> Unit)? = null,
    pluginScreen: PluginScreenState? = null,
) {
    val navController = rememberNavController()
    val tabNav = remember(navController) { TabNav(navController) }
    val navBackStackEntry by navController.currentBackStackEntryAsState()

    TodayTabBack(navBackStackEntry?.destination?.route)
    // A plugin turned on from any switch that asks for its screen: it opens in the tab it was turned on from.
    val pluginsVm: PluginsViewModel = hiltViewModel()
    LaunchedEffect(pluginsVm) {
        pluginsVm.toOpen.collect { id ->
            val entry = navController.currentBackStackEntryFlow.first()
            // Turned on from its own page: that page shows it already.
            if (entry.arguments?.getString("id") == id && MainRoutes.screenOf(entry.destination.route) == Screens.Plugin) return@collect
            val ui = pluginsVm.plugin(id)?.ui
            tabNav.open(if (ui != null && !ui.hasPageContent) Screens.PluginOwn.route(id) else Screens.Plugin.route(id))
        }
    }

    val localContext = LocalContext.current.applicationContext
    val appContext = remember {
        EntryPointAccessors.fromApplication(
            localContext,
            ApplicationContextEntryPoint::class.java
        ).getApplicationContext()
    }

    // A sheet or dialog (its own window) over the page takes the window focus while the app is in front: its touches
    // never reach the page's detector, so the timeout waits until it is closed. Not in split screen or a window, where
    // the other app takes the focus too. (The focus rather than a count kept by each sheet and dialog: many are the
    // library's own and would be missed.)
    val pageView = androidx.compose.ui.platform.LocalView.current
    val pageLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val pageActivity = LocalContext.current.let { c ->
        generateSequence(c) { (it as? android.content.ContextWrapper)?.baseContext }.firstOrNull { it is android.app.Activity } as? android.app.Activity
    }
    val inactivityHandler = remember {
        InactivityHandler(timeout = (3 * 60).seconds, paused = {
            overlayOpen(pageLifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED), pageView.hasWindowFocus(),
                pageActivity?.isInMultiWindowMode == true)
        }) {
            InactivityTimeout.run(
                keepsLink = keepsLink(),
                goHome = { tabNav.home() },
                disconnect = { disconnectShown?.invoke() ?: run { LinkKeeper.intendedDisconnect(); repository.disconnect() } },
                tellDisconnected = { AppSnackbar(appContext.getString(R.string.disconnected_due_to_inactivity)) },
            )
        }
    }

    DisposableEffect(Unit) {
        inactivityHandler.startMonitoring()
        // A sheet or dialog closed: the page has the focus again and the 3 minutes start from now.
        val focus = android.view.ViewTreeObserver.OnWindowFocusChangeListener { inactivityHandler.pageFocusChanged(it) }
        pageView.viewTreeObserver.addOnWindowFocusChangeListener(focus)
        onDispose {
            pageView.viewTreeObserver.removeOnWindowFocusChangeListener(focus)
            inactivityHandler.stopMonitoring()
        }
    }

    fun Modifier.detectInactivity(handler: InactivityHandler): Modifier {
        return this.pointerInput(Unit) {
            while (true) {
                awaitPointerEventScope {
                    awaitPointerEvent()
                    handler.registerInteraction()
                    // A touch on a held short-link watch's pages keeps it connected.
                    io.github.excusemi.pulsesquared.sync.HeldVisits.touched(OpenedWatch.address.value)
                }
            }
        }
    }

    val sessionState by sessionStateFlow.collectAsState()
    // Connected, and the pages may read (the watch's setup of the link done: their rereads never go in front of it).
    val (connected, readsReady) = sessionState.let { s -> (s.link == LinkState.UP && s.phase is SessionPhase.Ready) to s.readsReady }
    val opened by OpenedWatch.address.collectAsState()
    val kept by KeepConnected.kept.collectAsState()
    val waiting by OpenOnConnect.waiting.collectAsState()
    val chipAddress = opened ?: sessionState.watch.address
    // A watch that connects when it asks is never "Waiting": away, it shows when it was last seen.
    val chipSync = chipAddress.isNotBlank() && io.github.excusemi.pulsesquared.session.WatchRoles.isSync(chipAddress)
    val chipStatus = WatchStatus.of(chipAddress, sessionState, chipAddress.uppercase() in kept, sync = chipSync)
        .let { if (it == WatchStatus.NOT_CONNECTED && !chipSync && OpenOnConnect.sameAddress(waiting, chipAddress)) WatchStatus.WAITING else it }
    // The battery of the watch the chip is about: the stored one at once, each read as it comes.
    // The opened watch's own name (several watches), else the session's, else the last one's.
    val chipName = remember(sessionState.watch.name, opened) {
        opened?.let { runCatching { LocalDataStorage.getDeviceName(localContext, it) }.getOrNull() }?.takeIf { it.isNotBlank() }
            ?: sessionState.watch.name.ifBlank { LocalDataStorage.get(localContext, "LastDeviceName", "").orEmpty() }
    }
    LaunchedEffect(chipAddress, chipName) {
        withContext(Dispatchers.IO) { WatchBattery.load(localContext, chipAddress, chipName) }
    }
    // Each watch's own battery (one watch's read never replaces another's).
    val batteries by WatchBattery.byWatch.collectAsState()
    val chipBattery = chipAddress.takeIf { it.isNotBlank() }?.let { batteries[WatchIds.of(it)] }
    // Read again at each write: the link's end is stored a moment after the chip turns to not connected.
    val seenVersion by LastSeenAndroid.changed.collectAsState()
    val seenAt = remember(chipAddress, chipStatus, seenVersion) {
        runCatching { LastSeenAndroid.store(localContext).last(WatchIds.of(chipAddress))?.atMs }.getOrNull()
    }
    // Several watches: how many other watches are connected beside the one the chip shows.
    val live by io.github.excusemi.pulsesquared.watch.PerWatch.liveFlow.collectAsState()
    val visiting by io.github.excusemi.pulsesquared.watch.PerWatch.visitingFlow.collectAsState()
    val othersConnected = (live + visiting).count { !OpenOnConnect.sameAddress(it, chipAddress) }
    // With a battery reading the Battery page, else the Device tab.
    val openBattery = { if (chipBattery != null) tabNav.openIn(Screens.Device.route, Screens.Battery.route) else tabNav.select(Screens.Device.route) }
    // Several watches: the chip opens the watch picker (one tap to another watch; the Battery page is a row in it).
    val devicesVm: io.github.excusemi.pulsesquared.ui.devices.DevicesViewModel = hiltViewModel()
    // Only the watches the app supports: another model's screens never open.
    val paired by devicesVm.pairedDevices.collectAsState()
    val known = paired.filter { it.supported }
    val summaries by devicesVm.summaries.collectAsState()
    val cardSessions by devicesVm.cardSessions.collectAsState()
    var picker by remember { mutableStateOf(false) }
    val several = known.size > 1
    // A routine made on a plugin's page opens on the Routines tab.
    LaunchedEffect(Unit) { io.github.excusemi.pulsesquared.ui.routine.RoutineNav.requests.collect { tabNav.openIn(Screens.Routines.route, Screens.Routine.route(it)) } }
    // Each change of the shown watch, for Back to the one before.
    LaunchedEffect(chipAddress) { io.github.excusemi.pulsesquared.session.WatchBack.shown(chipAddress) }
    val openWatch: (String) -> Unit = { a ->
        known.firstOrNull { OpenOnConnect.sameAddress(it.address, a) }?.let { d -> if (!OpenOnConnect.sameAddress(a, chipAddress)) devicesVm.open(d) }
    }
    val topStatus: @Composable RowScope.() -> Unit = {
        WatchChip(chipStatus, battery = chipBattery, others = othersConnected,
            onClick = { if (several) picker = true else openBattery() },
            seenAtMs = seenAt ?: chipBattery?.atMs,
            clickLabel = if (several) stringResource(R.string.multi_chip_open) else null)
    }
    if (picker) {
        val watches = known.map { d ->
            val a = d.address.uppercase()
            val status = if (OpenOnConnect.sameAddress(a, chipAddress)) chipStatus else WatchStatus.of(d.address,
                cardSessions?.let { it[a] ?: io.github.excusemi.pulsesquared.session.SessionState() } ?: sessionState, a in kept,
                sync = io.github.excusemi.pulsesquared.session.WatchRoles.isSync(d.address))
            io.github.excusemi.pulsesquared.ui.devices.PickerWatch(a, d.name, status, batteries[WatchIds.of(a)]?.percent ?: summaries[a]?.battery)
        }
        io.github.excusemi.pulsesquared.ui.devices.WatchPickerSheet(watches, chipAddress, onPick = openWatch,
            onBattery = openBattery, onAllWatches = onOpenWatchList, onDismiss = { picker = false })
    }
    val backTo by io.github.excusemi.pulsesquared.session.WatchBack.previous.collectAsState()
    val canGoBack = backTo?.let { b -> known.any { OpenOnConnect.sameAddress(it.address, b) } } == true
    // Watch controls: the sheet over every tab, from the top bar or a search result.
    var controls by remember { mutableStateOf(false) }
    val askControls by io.github.excusemi.pulsesquared.ui.device.WatchControlsOpen.asked.collectAsState()
    LaunchedEffect(askControls) { if (askControls) { io.github.excusemi.pulsesquared.ui.device.WatchControlsOpen.consumed(); controls = true } }
    val newUpdate = io.github.excusemi.pulsesquared.flavor.Flavor.updates.newUpdate()
    val topActions: @Composable RowScope.() -> Unit = { MainTopActions(onControls = { controls = true }, newUpdate = newUpdate, open = tabNav::open) }
    // The Tide tab only for a watch whose definition has tides (the connected one, else the last one).
    val lastName = remember(sessionState.watch.name) { LocalDataStorage.get(localContext, "LastDeviceName", "").orEmpty() }
    // The opened watch's own name (it may not be connected).
    val shownName = opened?.let { LocalDataStorage.getDeviceName(localContext, it) }
        ?: sessionState.watch.name.ifBlank { lastName }
    // The tabs by what the watch can do: health tabs for the H5600 family, Time and Alarms for the others.
    val caps = remember(shownName) { TabCaps.of(shownName) }
    val tabs = mainTabs(caps)

    // Search: the index of the watch shown (its settings only; the watch named in the paths when there are several).
    val features = io.github.excusemi.pulsesquared.ui.common.LocalWatchFeatureManager.current
    val searchKey = remember(opened, shownName) { io.github.excusemi.pulsesquared.session.ScreenWatch.key() }
    val searchWatch = remember(searchKey, shownName, caps) {
        io.github.excusemi.pulsesquared.search.SearchWatch(
            shown = runCatching { io.github.excusemi.pulsesquared.watch.WatchModelAndroid.of(localContext, searchKey, shownName).name }.getOrNull()
                ?.ifBlank { null } ?: io.github.excusemi.pulsesquared.watch.WatchModels.familyName(shownName),
            count = io.github.excusemi.pulsesquared.watch.WatchSupport.usableCount(localContext),
            caps = caps,
            catalog = runCatching { io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities(features) }.getOrDefault(emptySet()),
            button = (shownName.isNotBlank() && io.github.excusemi.pulsesquared.session.WatchModelOverride.isAlwaysConnected(shownName)),
        )
    }
    val searchIndex = io.github.excusemi.pulsesquared.search.rememberSearchIndex(searchKey, shownName, searchWatch)
    val search = io.github.excusemi.pulsesquared.search.SearchHost({ searchIndex }) { e -> openSearchResult(e, tabs, tabNav) }
    CompositionLocalProvider(LocalTopStatus provides topStatus,
        LocalWatchConnected provides connected,
        io.github.excusemi.pulsesquared.ui.design.LocalWatchReadsReady provides readsReady,
        io.github.excusemi.pulsesquared.search.LocalSearch provides search,
        io.github.excusemi.pulsesquared.ui.design.LocalShortLink provides io.github.excusemi.pulsesquared.watchkept.ShortLink.of(shownName)) {
        MainTabsHost(tabs, Modifier.detectInactivity(inactivityHandler), navController,
            backToWatch = if (canGoBack) ({ io.github.excusemi.pulsesquared.session.WatchBack.back()?.let(openWatch) }) else null) { p, nav ->
            MainPage(p, nav, topActions, connected, onOpenWatchList, pluginScreen, caps, shownName)
        }
        if (controls) io.github.excusemi.pulsesquared.ui.device.WatchControlsSheet(connected, io.github.excusemi.pulsesquared.ui.device.WatchControlsLinks(
            timer = { tabNav.openIn(Screens.Device.route, Screens.WatchTimer.route) },
            alarms = { tabNav.openIn(Screens.Device.route, Screens.Alarms.route) },
            notifications = { tabNav.select(Screens.Routines.route) },
            sound = { tabNav.openIn(Screens.Device.route, Screens.NotificationSettings.route) },
            watchSettings = { tabNav.openIn(Screens.Device.route, Screens.WatchSettings.route) },
            routine = { tabNav.open(Screens.WhileRoutine.route(it)) },
            sync = { tabNav.select(Screens.Today.route); io.github.excusemi.pulsesquared.ui.device.SyncNowAsk.ask() },
        ), onDismiss = { controls = false })
    }
}

/** One page of the main screens, with the links of the When editor (a condition that needs Phone events opens it). */
@Composable
private fun MainPage(
    p: TabPage,
    nav: TabNav,
    topActions: @Composable RowScope.() -> Unit,
    connected: Boolean,
    onOpenWatchList: () -> Unit,
    pluginScreen: PluginScreenState?,
    caps: TabCaps = TabCaps(),
    watchName: String = "",
) = CompositionLocalProvider(io.github.excusemi.pulsesquared.conditions.LocalWhenLinks provides
    io.github.excusemi.pulsesquared.conditions.WhenLinks(phoneEvents = { nav.open(Screens.PhoneEvents.route) }),
    io.github.excusemi.pulsesquared.ui.activity.LocalOpenActivity provides { f -> nav.open(Screens.Activity.route(f)) },
    io.github.excusemi.pulsesquared.messages.LocalOpenSetup provides { s -> nav.open(setupRoute(s)) },
    // A setting a routine keeps opens that routine; a setting a routine can set has the routine button on its row.
    io.github.excusemi.pulsesquared.ui.catalog.LocalOpenRoutine provides { id -> nav.open(Screens.WhileRoutine.route(id)) },
    io.github.excusemi.pulsesquared.ui.routines.LocalRoutineButton provides { s ->
        io.github.excusemi.pulsesquared.ui.routines.RoutineButton(s, { id -> nav.open(Screens.WhileRoutine.route(id)) })
    },
    // "New pattern..." in any pattern choice opens the one patterns page.
    io.github.excusemi.pulsesquared.ui.patterns.LocalOpenPatterns provides { nav.open(Screens.BuzzPatterns.route) },
    // Get on a Pulse Squared plugin anywhere continues to its page.
    io.github.excusemi.pulsesquared.plugins.discover.LocalOpenPluginPage provides { id -> nav.open(Screens.UserPlugin.route(io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin.RUNTIME_ID, id)) }) {

    MainPageBody(p, nav, topActions, connected, onOpenWatchList, pluginScreen, caps, watchName)
}

/** One page of the main screens; every route of [Screens] has its branch here. */
@Composable
private fun MainPageBody(
    p: TabPage,
    nav: TabNav,
    topActions: @Composable RowScope.() -> Unit,
    connected: Boolean,
    onOpenWatchList: () -> Unit,
    pluginScreen: PluginScreenState?,
    caps: TabCaps = TabCaps(),
    watchName: String = "",
) {
    val back: () -> Unit = nav::back
    val open: (String) -> Unit = nav::open
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val openCalendars: () -> Unit = { open(Screens.UserPlugin.route(io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin.RUNTIME_ID, RuntimePage.CALENDARS.id)) }
    val openNight: (String) -> Unit = { io.github.excusemi.pulsesquared.ui.today.TimelineOpen.night.value = it; nav.select(Screens.Sleep.route) }
    val openWorkout: (io.github.excusemi.pulsesquared.history.WorkoutRow) -> Unit = {
        io.github.excusemi.pulsesquared.ui.today.TimelineOpen.workout.value = it.startMs to it.sport
        nav.select(Screens.Activities.route)
    }
    when (p.screen) {
        Screens.Timeline -> io.github.excusemi.pulsesquared.ui.today.TimelineScreen(onBack = back, onOpenNight = openNight, onOpenWorkout = openWorkout)
        Screens.Today -> TodayScreen(
            onOpenSleep = { nav.select(Screens.Sleep.route) },
            onOpenActivities = { nav.select(Screens.Activities.route) },
            onOpenCategory = { open(CategoryPages.routeOf(it)) },
            onOpenDevice = { nav.select(Screens.Device.route) },
            onOpenPermissions = { open(Screens.Permissions.route) },
            onOpenPluginCard = { plugin, card -> open(card.userPlugin?.let { Screens.UserPlugin.route(plugin, it) } ?: Screens.Plugin.route(plugin)) },
            actions = topActions,
            onConnect = onOpenWatchList,
            // The idea's routine itself (its app picker first), not the Routines list.
            onOpenPhoneNotifications = {
                scope.launch {
                    val id = withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { io.github.excusemi.pulsesquared.ui.routine.RoutineData.phoneNotifications(context) }.getOrNull() }
                    if (id != null) open(Screens.Routine.route(id)) else nav.select(Screens.Routines.route)
                }
            },
            onOpenAlarms = { nav.openIn(Screens.Device.route, Screens.Alarms.route) },
            onOpenDetail = { open(Screens.Detail.route(it)) },
            onOpenDetailOn = { m, day -> open(Screens.Detail.route(m, day)) },
            // The steps' page has every day in its list; an open day shows all that is stored of it.
            onOpenDay = { open(Screens.Detail.route(io.github.excusemi.pulsesquared.ui.detail.Measure.STEPS, it)) },
            onOpenTide = if (caps.tide) ({ open(Screens.Tide.route) }) else null,
            onOpenBattery = { open(Screens.Battery.route) },
            onOpenTimeline = { open(Screens.Timeline.route) },
            onOpenNight = openNight,
            onOpenWorkout = openWorkout,
        )
        Screens.Activities -> ActivitiesScreen(topActions, onWatch = { open(Screens.WorkoutSettings.route) }, onZones = { open(Screens.HeartZones.route) },
            onOpenLive = { open(Screens.LiveWorkout.route) }, onOpenPlugin = { open(Screens.Plugin.route(it)) })
        Screens.Sleep -> SleepScreen(topActions, onOpenDetail = { open(Screens.Detail.route(it)) }) { open(CategoryPages.routeOf(it)) }
        Screens.Detail -> io.github.excusemi.pulsesquared.ui.detail.MeasureDetailScreen(
            io.github.excusemi.pulsesquared.ui.detail.Measure.of(p.entry.arguments?.getString("measure")) ?: io.github.excusemi.pulsesquared.ui.detail.Measure.STEPS,
            day = p.entry.arguments?.getString("day")?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }, onBack = back)
        Screens.Device -> DeviceScreen(
            DeviceLinks(
                watches = onOpenWatchList,
                alarms = { open(Screens.Alarms.route) },
                category = { open(CategoryPages.routeOf(it)) },
                workouts = { open(Screens.WorkoutSettings.route) },
                recent = { open(Screens.Activity.route()) },
                patterns = { open(Screens.BuzzPatterns.route) },
                onTheWatch = { open(Screens.OnTheWatch.route) },
                watchSound = { open(Screens.NotificationSettings.route) },
                testNotification = { open(Screens.TestNotification.route) },
                time = { open(Screens.WatchTime.route) },
                battery = { open(Screens.Battery.route) },
                temperature = { open(Screens.WatchTemperature.route) },
                watchSettings = { open(Screens.WatchSettings.route) },
                waypoints = { open(Screens.PhoneEvents.route) },
                timer = { open(Screens.WatchTimer.route) },
                routine = { open(Screens.Routine.route(it)) },
            ),
            connected = connected,
            actions = topActions,
        )
        // The tide page is a sub-page now (the Tide card on Today opens it).
        Screens.Tide -> TidePage(onOpenWatchTide = { open(Screens.TideOnWatch.route) }, onBack = back)
        Screens.Routines -> io.github.excusemi.pulsesquared.ui.routines.RoutinesScreen(
            io.github.excusemi.pulsesquared.ui.routines.RoutinesLinks(
                watches = onOpenWatchList,
                // The face changes by itself in Watch settings, its one home; the others on their setting's page.
                auto = { k ->
                    when (k) {
                        io.github.excusemi.pulsesquared.ui.device.AutoKind.FACE -> open(Screens.WatchSettings.route)
                        else -> MeasurementHintSource.categoryOf(k.page)?.let { open(CategoryPages.routeOf(it)) }
                    }
                },
                rows = io.github.excusemi.pulsesquared.ui.routine.RoutineRowLinks(open = { open(Screens.Routine.route(it)) }, sent = { open(Screens.RoutinesSent.route) },
                    addPlugin = { open(Screens.UserPlugin.route(io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin.RUNTIME_ID, RuntimePage.ADD.id)) }),
                alarms = { open(Screens.Alarms.route) },
                freeDays = { open(Screens.FreeDays.route) },
            ),
            io.github.excusemi.pulsesquared.providers.ui.RoutineListLinks(openWhile = { open(Screens.WhileRoutine.route(it)) }),
            actions = topActions,
        )
        Screens.WatchSettings -> WatchSettingsPage(back, nav, open, caps, watchName)
        Screens.WatchModes -> io.github.excusemi.pulsesquared.watchmodes.WatchModesScreen(onBack = back, onHomeWidget = { open(Screens.HomeWidget.route) })
        Screens.WorldTime -> io.github.excusemi.pulsesquared.worldtime.WorldTimeScreen(watchName, onBack = back)
        Screens.Connections -> io.github.excusemi.pulsesquared.plugins.ui.ConnectionsScreen(onBack = back, onOpenPlugin = { open(Screens.Plugin.route(it)) },
            onOpenMessages = { open(Screens.Messages.route) })
        Screens.Messages -> io.github.excusemi.pulsesquared.messages.MessagesScreen(onBack = back, onOpen = { open(Screens.Source.route(it)) })
        Screens.BuzzPatterns -> io.github.excusemi.pulsesquared.ui.patterns.BuzzPatternsScreen(onBack = back)
        Screens.TestNotification -> io.github.excusemi.pulsesquared.testnotification.TestNotificationScreen(onBack = back)
        Screens.Search -> io.github.excusemi.pulsesquared.search.SearchScreen(onBack = back)
        Screens.Activity -> io.github.excusemi.pulsesquared.ui.activity.ActivityScreen(
            io.github.excusemi.pulsesquared.ui.activity.ActivityFilter(
                io.github.excusemi.pulsesquared.ui.activity.ActivityKind.of(p.entry.arguments?.getString("kind")), p.entry.arguments?.getString("item")),
            onBack = back, onOpenAppLog = { open(Screens.AppLog.route) }, onOpenRun = { open(Screens.RoutineRun.route(it)) },
            onOpenRoutine = { open(Screens.Routine.route(it)) })
        Screens.WatchTime -> TimeScreen(onBack = back)
        Screens.WhileRoutine -> io.github.excusemi.pulsesquared.ui.routines.WhileRoutineScreen(p.entry.arguments?.getString("id").orEmpty(), onBack = back,
            onOpenRoutine = { open(Screens.WhileRoutine.route(it)) })
        Screens.Routine -> io.github.excusemi.pulsesquared.ui.routine.RoutinePageScreen(p.entry.arguments?.getString("id").orEmpty(), onBack = back,
            io.github.excusemi.pulsesquared.ui.routine.RoutinePageLinks(back = back,
                askCalls = io.github.excusemi.pulsesquared.ui.settings.rememberPermissionAsk().let { ask -> { ask(io.github.excusemi.pulsesquared.permissions.AppPermission.CALLS) } },
                askAccess = io.github.excusemi.pulsesquared.ui.settings.rememberPermissionAsk(),
                openNotificationAccess = io.github.excusemi.pulsesquared.ui.settings.rememberNotificationAccessOpener(), openRun = { open(Screens.RoutineRun.route(it)) },
                openProvider = { id -> open(providerRoute(id)) }, openPlugins = { open(Screens.Integrations.route) },
                addNew = { open(it.route) }))
        Screens.RoutineRun -> io.github.excusemi.pulsesquared.ui.routine.RoutineRunScreen(p.entry.arguments?.getString("id").orEmpty(), onBack = back,
            onOpenRoutine = { open(Screens.Routine.route(it)) })
        Screens.RoutinesSent -> io.github.excusemi.pulsesquared.ui.routine.SentScreen(onBack = back, onOpenRun = { open(Screens.RoutineRun.route(it)) })
        Screens.OnTheWatch -> io.github.excusemi.pulsesquared.providers.ui.OnTheWatchScreen(onBack = back, onOpen = { open(Screens.Slot.route(it)) })
        Screens.Slot -> io.github.excusemi.pulsesquared.providers.ui.SlotScreen(p.entry.arguments?.getString("id").orEmpty(), onBack = back,
            onOpenPhoneEvents = { open(Screens.PhoneEvents.route) }, onOpenWatchSettings = { open(Screens.WatchSettings.route) })
        Screens.Source -> io.github.excusemi.pulsesquared.providers.ui.SetupRoute(p.entry.arguments?.getString("key").orEmpty(), onBack = back,
            onOpen = { open(Screens.Source.route(it)) })
        Screens.Battery -> BatteryScreen(onBack = back)
        Screens.WatchTemperature -> io.github.excusemi.pulsesquared.ui.battery.TemperatureScreen(onBack = back)
        Screens.Alarms -> AlarmsPage(back, open)
        Screens.WatchAlarms -> io.github.excusemi.pulsesquared.ui.alarms.WatchAlarmsPage(onBack = back)
        Screens.WatchTimer -> io.github.excusemi.pulsesquared.ui.alarms.TimerPage(onBack = back)
        Screens.Category -> {
            val id = p.entry.arguments?.getString("id").orEmpty()
            // One page per category (CategoryPages): a link that still names the category route gets the same page.
            when (CategoryPages.pageOf(id)) {
                CategoryPage.WATCH_SETTINGS -> WatchSettingsPage(back, nav, open, caps, watchName)
                CategoryPage.WORKOUTS -> WorkoutSettingsListScreen(onBack = back, onOpen = { open(Screens.WorkoutActivity.route(it)) }, onZones = { open(Screens.HeartZones.route) })
                CategoryPage.ALARMS -> AlarmsPage(back, open)
                CategoryPage.SOUND -> NotificationSettingsScreen(onBack = back)
                CategoryPage.UNKNOWN -> io.github.excusemi.pulsesquared.ui.catalog.UnknownCategoryScreen(id, onBack = back)
                CategoryPage.GENERIC -> io.github.excusemi.pulsesquared.ui.catalog.CategoryScreen(id, onBack = back, afterSection = { section ->
                    when (CategoryPages.hookAfter(id, section)) {
                        // Usual bedtime and wake-up are on the Sleep page, beside the sleep recording hours: a link here.
                        CategoryHook.SLEEP_TIMES -> io.github.excusemi.pulsesquared.ui.sleep.SleepTimesLink { nav.select(Screens.Sleep.route) }
                        // The heart rate sensor is on Watch settings: a link that opens it at that row.
                        CategoryHook.HR_SENSOR -> io.github.excusemi.pulsesquared.ui.device.HrSensorLink {
                            io.github.excusemi.pulsesquared.search.SearchFocus.go(io.github.excusemi.pulsesquared.search.SearchKeys.catalog(io.github.excusemi.pulsesquared.hrsensor.HrSensor.SETTING_ID))
                            open(Screens.WatchSettings.route)
                        }
                        null -> Unit
                    }
                })
            }
        }
        Screens.Settings -> SettingsScreen(
            onBack = back,
            links = SettingsLinks(
                myPlugins = { open(Screens.Integrations.route) },
                phoneEvents = { open(Screens.PhoneEvents.route) },
                connections = { open(Screens.Connections.route) },
                buildOwn = { open(Screens.BuildYourOwn.route) },
                about = { open(Screens.About.route) },
                activity = { open(Screens.Activity.route()) },
                troubleshooting = { open(Screens.Troubleshooting.route) },
                permissions = { open(Screens.Permissions.route) },
                freeDays = { open(Screens.FreeDays.route) },
                homeWidget = { open(Screens.HomeWidget.route) },
                calendars = { open(Screens.UserPlugin.route(io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin.RUNTIME_ID, RuntimePage.CALENDARS.id)) },
                plugin = { open(Screens.Plugin.route(it)) },
                userPlugin = { host, id -> open(Screens.UserPlugin.route(host, id)) },
                // Profile and goals is a page of the watch (its settings): it opens in the tab under App settings.
                profile = if (caps.health) ({ nav.openIn(nav.currentTab, CategoryPages.routeOf(io.github.excusemi.pulsesquared.catalog.SettingsCatalog.HEALTH.id)) }) else null,
            ),
        )
        Screens.FreeDays -> FreeDaysScreen(
            onBack = back,
            links = FreeDaysLinks(
                routines = { nav.select(Screens.Routines.route) },
                smartAlarm = { nav.openIn(Screens.Device.route, Screens.Alarms.route) },
            ),
        )
        Screens.HomeWidget -> io.github.excusemi.pulsesquared.ui.settings.HomeWidgetScreen(
            onBack = back,
            onOpen = { open(Screens.HomeWidgetChoice.route(it)) },
            onWatchWidgets = { nav.openIn(Screens.Device.route, Screens.WatchModes.route) }.takeIf { io.github.excusemi.pulsesquared.watchmodes.WatchModes.offered(watchName) },
        )
        Screens.HomeWidgetChoice -> io.github.excusemi.pulsesquared.ui.settings.HomeWidgetChoiceScreen(p.entry.arguments?.getInt("id") ?: 0, onBack = back)
        Screens.PhoneEvents -> PhoneEventsScreen(onBack = back)
        Screens.Integrations -> PluginsScreen(
            onBack = back, onOpenPlugin = { open(Screens.Plugin.route(it)) }, onOpenUserPlugin = { host, id -> open(Screens.UserPlugin.route(host, id)) },
        )
        Screens.UserPlugin -> UserPluginPageScreen(
            p.entry.arguments?.getString("host").orEmpty(), p.entry.arguments?.getString("id").orEmpty(), onBack = back,
        )
        Screens.Plugin, Screens.PluginOwn -> {
            val id = p.entry.arguments?.getString("id").orEmpty()
            // The plugin's page stays open whatever the watch connection does (AppScreenState keeps the tabs).
            DisposableEffect(id) {
                pluginScreen?.show(id)
                onDispose { pluginScreen?.hide() }
            }
            if (p.screen == Screens.Plugin) {
                PluginPageScreen(id, onBack = back, onOpenScreen = { open(Screens.PluginOwn.route(id)) })
            } else {
                PluginScreen(id, onBack = back)
            }
        }
        Screens.About -> AboutScreen(onBack = back)
        Screens.Permissions -> io.github.excusemi.pulsesquared.ui.settings.PermissionsScreen(onBack = back)
        Screens.Troubleshooting -> TroubleshootingScreen(onBack = back, onOpenAppLog = { open(Screens.AppLog.route) })
        // Build your own: the Plugins page (Add a plugin, Advanced).
        Screens.BuildYourOwn -> BuildOwnScreen(onBack = back, onOpenUserPlugin = { host, id -> open(Screens.UserPlugin.route(host, id)) }, onOpenPlugin = { open(Screens.Plugin.route(it)) })
        Screens.AppLog -> AppLogScreen(onBack = back, onOpenRoutine = { open(Screens.Routine.route(it)) }, onOpenRun = { open(Screens.RoutineRun.route(it)) })
        Screens.TideOnWatch -> TideScreen(onBack = back)
        Screens.NotificationSettings -> NotificationSettingsScreen(onBack = back)
        Screens.WorkoutSettings -> WorkoutSettingsListScreen(onBack = back, onOpen = { open(Screens.WorkoutActivity.route(it)) }, onZones = { open(Screens.HeartZones.route) })
        Screens.WorkoutActivity -> WorkoutActivityScreen(activity = p.entry.arguments?.getInt("activity") ?: 0, onBack = back)
        // The highest heart rate's one home is Profile and goals: the zones' row opens it at that row.
        Screens.HeartZones -> HeartZonesScreen(onBack = back, onOpenMax = {
            io.github.excusemi.pulsesquared.search.SearchFocus.go(io.github.excusemi.pulsesquared.search.SearchKeys.catalog("max_heart_rate"))
            open(CategoryPages.routeOf(io.github.excusemi.pulsesquared.catalog.SettingsCatalog.HEALTH.id))
        })
        Screens.LiveWorkout -> io.github.excusemi.pulsesquared.ui.activities.ActiveWorkoutRoute(onBack = back, onOpenPlugin = { open(Screens.Plugin.route(it)) })
    }
}

/** Where a way to send is set up. */
internal fun setupRoute(s: io.github.excusemi.pulsesquared.messages.ChannelSetup): String = when (s) {
    is io.github.excusemi.pulsesquared.messages.ChannelSetup.Source -> Screens.Source.route(s.key)
    io.github.excusemi.pulsesquared.messages.ChannelSetup.Messages -> Screens.Messages.route
    is io.github.excusemi.pulsesquared.messages.ChannelSetup.Plugin -> Screens.Plugin.route(s.id)
}

/** A provider's page by its id: a JS plugin's ("js:weather"), a plugin's ("plugin:x"), else the plugins. */
internal fun providerRoute(id: String): String = when {
    id.startsWith("js:") -> Screens.UserPlugin.route(io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin.RUNTIME_ID, id.removePrefix("js:"))
    id.startsWith("plugin:") -> Screens.Plugin.route(id.removePrefix("plugin:"))
    else -> Screens.Integrations.route
}

/** Watch settings, from its own route and from a link to the light or face category. */
@Composable
private fun WatchSettingsPage(back: () -> Unit, nav: TabNav, open: (String) -> Unit, caps: TabCaps, watchName: String) =
    io.github.excusemi.pulsesquared.ui.device.WatchSettingsScreen(back, io.github.excusemi.pulsesquared.ui.device.WatchSettingsLinks(
        time = { open(Screens.WatchTime.route) },
        routine = { open(Screens.WhileRoutine.route(it)) },
        functions = { open(Screens.WatchModes.route) },
        worldTime = { open(Screens.WorldTime.route) },
    ), caps, watchName)

/** The Alarms page, from its own route and from a link to the alarms category. */
@Composable
private fun AlarmsPage(back: () -> Unit, open: (String) -> Unit) = AlarmsScreen(
    onBack = back, onOpenFreeDays = { open(Screens.FreeDays.route) }, onOpenWatchAlarms = { open(Screens.WatchAlarms.route) },
    onOpenSetting = { id -> MeasurementHintSource.categoryOf(id)?.let { open(CategoryPages.routeOf(it)) } },
    onOpenCalendars = { open(Screens.UserPlugin.route(io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin.RUNTIME_ID, RuntimePage.CALENDARS.id)) },
)

/**
 * A sheet or dialog is open over the page: the app is in front, not beside another app (split screen, a window: that
 * one takes the focus too), and its page window lost the focus. Pure.
 */
internal fun overlayOpen(resumed: Boolean, pageHasFocus: Boolean, multiWindow: Boolean = false): Boolean = resumed && !pageHasFocus && !multiWindow
