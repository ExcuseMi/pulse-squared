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
import io.github.excusemi.pulsesquared.ui.device.WatchButtonScreen
import io.github.excusemi.pulsesquared.ui.devices.WatchChip
import io.github.excusemi.pulsesquared.ui.settings.AboutScreen
import io.github.excusemi.pulsesquared.ui.settings.AppLogScreen
import io.github.excusemi.pulsesquared.ui.settings.FreeDaysLinks
import io.github.excusemi.pulsesquared.ui.settings.FreeDaysScreen
import io.github.excusemi.pulsesquared.ui.settings.PhoneEventsScreen
import io.github.excusemi.pulsesquared.ui.settings.PhoneNotificationsScreen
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
import io.github.excusemi.pulsesquared.suggestions.Suggestion as S
import io.github.excusemi.pulsesquared.watch.LastSeenAndroid
import io.github.excusemi.pulsesquared.watch.WatchIds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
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

    TodayTabBack(navBackStackEntry?.destination?.route, onOpenWatchList)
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

    val inactivityHandler = remember {
        InactivityHandler(timeout = (3 * 60).seconds) {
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
        onDispose {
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
    val connected = sessionState.link == LinkState.UP &&
        sessionState.phase is SessionPhase.Ready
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
    val seenAt = remember(chipAddress, chipStatus) {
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
            button = io.github.excusemi.pulsesquared.watchbutton.WatchButton.hasButton(shownName),
        )
    }
    val searchIndex = io.github.excusemi.pulsesquared.search.rememberSearchIndex(searchKey, shownName, searchWatch)
    val search = io.github.excusemi.pulsesquared.search.SearchHost({ searchIndex }) { e -> openSearchResult(e, tabs, tabNav) }
    CompositionLocalProvider(LocalTopStatus provides topStatus,
        LocalWatchConnected provides connected,
        io.github.excusemi.pulsesquared.search.LocalSearch provides search,
        io.github.excusemi.pulsesquared.ui.design.LocalShortLink provides io.github.excusemi.pulsesquared.watchkept.ShortLink.of(shownName)) {
        MainTabsHost(tabs, Modifier.detectInactivity(inactivityHandler), navController,
            backToWatch = if (canGoBack) ({ io.github.excusemi.pulsesquared.session.WatchBack.back()?.let(openWatch) }) else null) { p, nav ->
            MainPage(p, nav, topActions, connected, onOpenWatchList, pluginScreen, caps, shownName)
        }
        if (controls) io.github.excusemi.pulsesquared.ui.device.WatchControlsSheet(connected, io.github.excusemi.pulsesquared.ui.device.WatchControlsLinks(
            timer = { tabNav.openIn(Screens.Device.route, Screens.WatchTimer.route) },
            alarms = { tabNav.openIn(Screens.Device.route, Screens.Alarms.route) },
            notifications = { tabNav.openIn(Screens.Device.route, Screens.Sources.route) },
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
    io.github.excusemi.pulsesquared.messages.LocalOpenSource provides { key -> nav.open(Screens.Source.route(key)) },
    io.github.excusemi.pulsesquared.messages.LocalOpenSetup provides { s ->
        when (s) {
            is io.github.excusemi.pulsesquared.messages.ChannelSetup.Source -> nav.open(Screens.Source.route(s.key))
            io.github.excusemi.pulsesquared.messages.ChannelSetup.Messages -> nav.open(Screens.Messages.route)
            is io.github.excusemi.pulsesquared.messages.ChannelSetup.Plugin -> nav.open(Screens.Plugin.route(s.id))
        }
    },
    // A setting a routine keeps opens that routine; a setting a routine can set has the routine button on its row.
    io.github.excusemi.pulsesquared.ui.catalog.LocalOpenRoutine provides { id -> nav.open(Screens.WhileRoutine.route(id)) },
    io.github.excusemi.pulsesquared.ui.routines.LocalRoutineButton provides { s ->
        io.github.excusemi.pulsesquared.ui.routines.RoutineButton(s, { id -> nav.open(Screens.WhileRoutine.route(id)) }, { nav.open(Screens.NewRoutineFor.route(s.name)) })
    },
    // "New pattern..." in any pattern choice opens the one patterns page.
    io.github.excusemi.pulsesquared.ui.patterns.LocalOpenPatterns provides { nav.open(Screens.BuzzPatterns.route) },
    // Get on a Pulse Squared plugin anywhere continues to its page.
    io.github.excusemi.pulsesquared.plugins.discover.LocalOpenPluginPage provides { id -> nav.open(Screens.UserPlugin.route(io.github.excusemi.pulsesquared.watchbutton.WatchButton.JS_RUNTIME, id)) }) {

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
    val openCalendars: () -> Unit = { open(Screens.UserPlugin.route(io.github.excusemi.pulsesquared.watchbutton.WatchButton.JS_RUNTIME, RuntimePage.CALENDARS.id)) }
    when (p.screen) {
        Screens.Today -> TodayScreen(
            onOpenSleep = { nav.select(Screens.Sleep.route) },
            onOpenActivities = { nav.select(Screens.Activities.route) },
            onOpenCategory = { open(CategoryPages.routeOf(it)) },
            onOpenDevice = { nav.select(Screens.Device.route) },
            onOpenPluginCard = { plugin, card -> open(card.userPlugin?.let { Screens.UserPlugin.route(plugin, it) } ?: Screens.Plugin.route(plugin)) },
            actions = topActions,
            onConnect = onOpenWatchList,
            onOpenPhoneNotifications = { nav.openIn(Screens.Device.route, Screens.PhoneNotifications.route) },
            onOpenAlarms = { nav.openIn(Screens.Device.route, Screens.Alarms.route) },
            onOpenDetail = { open(Screens.Detail.route(it)) },
            onOpenTide = if (caps.tide) ({ open(Screens.Tide.route) }) else null,
        )
        Screens.Activities -> ActivitiesScreen(topActions, onWatch = { open(Screens.WorkoutSettings.route) }, onZones = { open(Screens.HeartZones.route) },
            onOpenLive = { open(Screens.LiveWorkout.route) }, onOpenPlugin = { open(Screens.Plugin.route(it)) })
        Screens.Sleep -> SleepScreen(topActions, onOpenDetail = { open(Screens.Detail.route(it)) }) { open(CategoryPages.routeOf(it)) }
        Screens.Detail -> io.github.excusemi.pulsesquared.ui.detail.MeasureDetailScreen(
            io.github.excusemi.pulsesquared.ui.detail.Measure.of(p.entry.arguments?.getString("measure")) ?: io.github.excusemi.pulsesquared.ui.detail.Measure.STEPS, onBack = back)
        Screens.Device -> DeviceScreen(
            DeviceLinks(
                watches = onOpenWatchList,
                alarms = { open(Screens.Alarms.route) },
                category = { open(CategoryPages.routeOf(it)) },
                workouts = { open(Screens.WorkoutSettings.route) },
                phoneNotifications = { open(Screens.PhoneNotifications.route) },
                freeDays = { open(Screens.FreeDays.route) },
                recent = { open(Screens.Activity.route()) },
                watchButton = { open(Screens.WatchButton.route) },
                sources = { open(Screens.Sources.route) },
                patterns = { open(Screens.BuzzPatterns.route) },
                bindings = { nav.select(Screens.Routines.route) },
                onTheWatch = { open(Screens.OnTheWatch.route) },
                watchSound = { open(Screens.NotificationSettings.route) },
                testNotification = { open(Screens.TestNotification.route) },
                time = { open(Screens.WatchTime.route) },
                battery = { open(Screens.Battery.route) },
                watchSettings = { open(Screens.WatchSettings.route) },
                waypoints = { open(Screens.PhoneEvents.route) },
                timer = { open(Screens.WatchTimer.route) },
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
            ),
            io.github.excusemi.pulsesquared.providers.ui.RoutineListLinks(button = { open(Screens.WatchButton.route) }, open = { open(Screens.Binding.route(it)) },
                openWhile = { open(Screens.WhileRoutine.route(it)) }, newRoutine = { open(Screens.NewRoutine.route) }),
            actions = topActions,
            button = io.github.excusemi.pulsesquared.ui.device.watchButtonUi(watchName)?.let { io.github.excusemi.pulsesquared.ui.device.buttonSummary(it) },
            suggestions = { fresh ->
                io.github.excusemi.pulsesquared.ui.routines.SuggestionsSection(fresh, io.github.excusemi.pulsesquared.session.ScreenWatch.key(), watchName, suggestionLinks(open, openCalendars, { nav.select(Screens.Routines.route) }),
                    onMore = { open(Screens.NewRoutine.route) })
            },
        )
        // A routine made here opens in its place: back from it is the Routines tab.
        Screens.NewRoutine -> io.github.excusemi.pulsesquared.ui.routines.NewRoutineScreen(io.github.excusemi.pulsesquared.session.ScreenWatch.key(), watchName,
            suggestionLinks(open, openCalendars, { nav.select(Screens.Routines.route) }), onBack = back,
            openWhile = { back(); open(Screens.WhileRoutine.route(it)) }, openBinding = { back(); open(Screens.Binding.route(it)) })
        Screens.NewRoutineFor -> io.github.excusemi.pulsesquared.ui.routines.NewRoutineScreen(io.github.excusemi.pulsesquared.session.ScreenWatch.key(), watchName,
            suggestionLinks(open, openCalendars, { nav.select(Screens.Routines.route) }), onBack = back,
            openWhile = { back(); open(Screens.WhileRoutine.route(it)) }, openBinding = { back(); open(Screens.Binding.route(it)) },
            subject = io.github.excusemi.pulsesquared.ui.routines.RoutineSubject.entries.firstOrNull { it.name == p.entry.arguments?.getString("id") })
        Screens.WatchSettings -> WatchSettingsPage(back, nav, open, caps, watchName)
        Screens.WatchModes -> io.github.excusemi.pulsesquared.watchmodes.WatchModesScreen(onBack = back)
        Screens.WorldTime -> io.github.excusemi.pulsesquared.worldtime.WorldTimeScreen(watchName, onBack = back)
        Screens.Connections -> io.github.excusemi.pulsesquared.plugins.ui.ConnectionsScreen(onBack = back, onOpenPlugin = { open(Screens.Plugin.route(it)) },
            onOpenMessages = { open(Screens.Messages.route) })
        Screens.Messages -> io.github.excusemi.pulsesquared.messages.MessagesScreen(onBack = back)
        Screens.BuzzPatterns -> io.github.excusemi.pulsesquared.ui.patterns.BuzzPatternsScreen(onBack = back)
        Screens.TestNotification -> io.github.excusemi.pulsesquared.testnotification.TestNotificationScreen(onBack = back)
        Screens.Search -> io.github.excusemi.pulsesquared.search.SearchScreen(onBack = back)
        Screens.Activity -> io.github.excusemi.pulsesquared.ui.activity.ActivityScreen(
            io.github.excusemi.pulsesquared.ui.activity.ActivityFilter(
                io.github.excusemi.pulsesquared.ui.activity.ActivityKind.of(p.entry.arguments?.getString("kind")), p.entry.arguments?.getString("item")),
            onBack = back, onOpenAppLog = { open(Screens.AppLog.route) })
        Screens.WatchButton -> WatchButtonScreen(onBack = back,
            openPlugin = { open(Screens.Plugin.route(it)) }, openUserPlugin = { host, id -> open(Screens.UserPlugin.route(host, id)) })
        Screens.WatchTime -> TimeScreen(onBack = back)
        Screens.Binding -> io.github.excusemi.pulsesquared.providers.ui.BindingScreen(p.entry.arguments?.getString("id").orEmpty(), onBack = back,
            onOpenRoutine = { open(Screens.WhileRoutine.route(it)) }, onOpenBinding = { open(Screens.Binding.route(it)) })
        Screens.WhileRoutine -> io.github.excusemi.pulsesquared.ui.routines.WhileRoutineScreen(p.entry.arguments?.getString("id").orEmpty(), onBack = back,
            onOpenRoutine = { open(Screens.WhileRoutine.route(it)) })
        Screens.OnTheWatch -> io.github.excusemi.pulsesquared.providers.ui.OnTheWatchScreen(onBack = back, onOpen = { open(Screens.Slot.route(it)) })
        Screens.Slot -> io.github.excusemi.pulsesquared.providers.ui.SlotScreen(p.entry.arguments?.getString("id").orEmpty(), onBack = back,
            onOpenPhoneEvents = { open(Screens.PhoneEvents.route) }, onOpenWatchSettings = { open(Screens.WatchSettings.route) })
        Screens.Sources -> io.github.excusemi.pulsesquared.providers.ui.SourcesScreen(onBack = back,
            onOpenPhone = { open(Screens.PhoneNotifications.route) }, onOpenCalendars = openCalendars,
            onOpen = { open(Screens.Source.route(it)) })
        Screens.Source -> io.github.excusemi.pulsesquared.providers.ui.SourceRoute(p.entry.arguments?.getString("key").orEmpty(), onBack = back,
            onOpenPhone = { open(Screens.PhoneNotifications.route) }, onOpenCalendars = openCalendars, onOpen = { open(Screens.Source.route(it)) })
        Screens.Battery -> BatteryScreen(onBack = back)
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
                    // Usual bedtime and wake-up are on the Sleep page, beside the sleep recording hours: a link here.
                    if (CategoryPages.hookAfter(id, section) == CategoryHook.SLEEP_TIMES)
                        io.github.excusemi.pulsesquared.ui.sleep.SleepTimesLink { nav.select(Screens.Sleep.route) }
                })
            }
        }
        Screens.PhoneNotifications -> PhoneNotificationsScreen(onBack = back, onOpenFreeDays = { open(Screens.FreeDays.route) }, onOpenApp = { open(Screens.PhoneNotificationApp.route(it)) })
        Screens.PhoneNotificationApp -> io.github.excusemi.pulsesquared.ui.settings.PhoneAppFilterScreen(p.entry.arguments?.getString("id").orEmpty(), onBack = back,
            onPatterns = { open(Screens.BuzzPatterns.route) })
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
                freeDays = { open(Screens.FreeDays.route) },
                calendars = { open(Screens.UserPlugin.route(io.github.excusemi.pulsesquared.watchbutton.WatchButton.JS_RUNTIME, RuntimePage.CALENDARS.id)) },
                plugin = { open(Screens.Plugin.route(it)) },
                userPlugin = { host, id -> open(Screens.UserPlugin.route(host, id)) },
                // Profile and goals is a page of the watch (its settings): it opens in the tab under App settings.
                profile = if (caps.health) ({ nav.openIn(nav.currentTab, CategoryPages.routeOf(io.github.excusemi.pulsesquared.catalog.SettingsCatalog.HEALTH.id)) }) else null,
            ),
        )
        Screens.FreeDays -> FreeDaysScreen(
            onBack = back,
            links = FreeDaysLinks(
                workApps = { nav.openIn(Screens.Device.route, Screens.PhoneNotifications.route) },
                workCalendars = { open(Screens.UserPlugin.route(io.github.excusemi.pulsesquared.watchbutton.WatchButton.JS_RUNTIME, RuntimePage.CALENDARS.id)) },
                smartAlarm = { nav.openIn(Screens.Device.route, Screens.Alarms.route) },
            ),
        )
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
        Screens.Troubleshooting -> TroubleshootingScreen(onBack = back, onOpenAppLog = { open(Screens.AppLog.route) })
        // Build your own: the Plugins page (Add a plugin, Advanced).
        Screens.BuildYourOwn -> BuildOwnScreen(onBack = back, onOpenUserPlugin = { host, id -> open(Screens.UserPlugin.route(host, id)) }, onOpenPlugin = { open(Screens.Plugin.route(it)) })
        Screens.AppLog -> AppLogScreen(onBack = back)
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

/** Where a ready-made routine's missing need is set, and where the made thing is. */
internal fun suggestionLinks(open: (String) -> Unit, openCalendars: () -> Unit, routines: () -> Unit) = io.github.excusemi.pulsesquared.ui.routines.SuggestionLinks(
    fix = { need ->
        when (need) {
            io.github.excusemi.pulsesquared.suggestions.Need.CALENDAR -> openCalendars()
            io.github.excusemi.pulsesquared.suggestions.Need.PHONE_APPS -> open(Screens.PhoneNotifications.route)
            io.github.excusemi.pulsesquared.suggestions.Need.LOCATION, io.github.excusemi.pulsesquared.suggestions.Need.HOME,
            io.github.excusemi.pulsesquared.suggestions.Need.DND, io.github.excusemi.pulsesquared.suggestions.Need.SLEEP,
            io.github.excusemi.pulsesquared.suggestions.Need.DRIVING, io.github.excusemi.pulsesquared.suggestions.Need.PLACE -> open(Screens.PhoneEvents.route)
            io.github.excusemi.pulsesquared.suggestions.Need.HR_ALL_DAY -> open(CategoryPages.routeOf(io.github.excusemi.pulsesquared.catalog.SettingsCatalog.HEALTH.id))
        }
    },
    open = { s, pick ->
        when (s) {
            S.CALENDAR, S.BINS -> pick?.let { open(Screens.Source.route(io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarProvider.key(it))) }
            S.BATTERY_LOW -> open(Screens.Source.route(io.github.excusemi.pulsesquared.suggestions.Suggestions.batteryKey))
            S.FIND_PHONE, S.ON_MY_WAY -> open(Screens.WatchButton.route)
            // Normal and Important during Do Not Disturb: on the alert patterns page.
            S.QUIET_DND -> open(Screens.BuzzPatterns.route)
            S.LOW_TIDE_WALK, S.ARRIVED_SAFELY, S.HA_BEDTIME, S.TIME_FOR_BED -> routines()
            S.LIGHT_USEFUL -> open(Screens.WhileRoutine.route(io.github.excusemi.pulsesquared.routines.WhileRoutine.LIGHT))
            S.FACE_DRIVING, S.FACE_HR_HIGH, S.FACE_TIDE, S.FACE_NIGHT, S.FACE_WAKING ->
                open(Screens.WhileRoutine.route(io.github.excusemi.pulsesquared.routines.WhileRoutine.FACE))
            S.HOURLY_OFF_ASLEEP, S.STEP_WORK_HOURS, S.SOUND_QUIET_ASLEEP, S.HR_NIGHT ->
                io.github.excusemi.pulsesquared.suggestions.Suggestions.subjectTemplate(s)?.let { open(Screens.WhileRoutine.route(it.subject.id)) }
        }
    },
)

/** Watch settings, from its own route and from a link to the light or face category. */
@Composable
private fun WatchSettingsPage(back: () -> Unit, nav: TabNav, open: (String) -> Unit, caps: TabCaps, watchName: String) =
    io.github.excusemi.pulsesquared.ui.device.WatchSettingsScreen(back, io.github.excusemi.pulsesquared.ui.device.WatchSettingsLinks(
        time = { open(Screens.WatchTime.route) },
        button = { open(Screens.WatchButton.route) },
        routine = { open(Screens.WhileRoutine.route(it)) },
        functions = { open(Screens.WatchModes.route) },
        worldTime = { open(Screens.WorldTime.route) },
        tide = { open(Screens.TideOnWatch.route) },
    ), caps, watchName)

/** The Alarms page, from its own route and from a link to the alarms category. */
@Composable
private fun AlarmsPage(back: () -> Unit, open: (String) -> Unit) = AlarmsScreen(
    onBack = back, onOpenFreeDays = { open(Screens.FreeDays.route) }, onOpenWatchAlarms = { open(Screens.WatchAlarms.route) },
    onOpenSetting = { id -> MeasurementHintSource.categoryOf(id)?.let { open(CategoryPages.routeOf(it)) } },
    onOpenCalendars = { open(Screens.UserPlugin.route(io.github.excusemi.pulsesquared.watchbutton.WatchButton.JS_RUNTIME, RuntimePage.CALENDARS.id)) },
)
