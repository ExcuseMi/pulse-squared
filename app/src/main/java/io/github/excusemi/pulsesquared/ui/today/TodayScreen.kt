package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Today
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.catalog.Hint
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.plugin.api.PluginCard
import io.github.excusemi.pulsesquared.plugins.PluginState
import io.github.excusemi.pulsesquared.ui.battery.LowBatteryCard
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.LabelAction
import io.github.excusemi.pulsesquared.ui.design.Load
import io.github.excusemi.pulsesquared.ui.design.LoadLine
import io.github.excusemi.pulsesquared.ui.design.LocalWatchConnected
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SignalLine
import io.github.excusemi.pulsesquared.ui.design.StoredLoadLine
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.health.HealthAction
import io.github.excusemi.pulsesquared.ui.health.HealthViewModel
import io.github.excusemi.pulsesquared.ui.health.history.HistoryRange
import io.github.excusemi.pulsesquared.ui.health.history.HistoryViewModel
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsViewModel
import io.github.excusemi.pulsesquared.ui.health.history.text
import io.github.excusemi.pulsesquared.ui.plugins.PluginTodayCard
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import io.github.excusemi.pulsesquared.history.HourProfiles
import io.github.excusemi.pulsesquared.ui.detail.Measure
import io.github.excusemi.pulsesquared.ui.stats.TrendsCard
import io.github.excusemi.pulsesquared.ui.time.TimeViewModel
import io.github.excusemi.pulsesquared.utils.AppUnits
import io.github.excusemi.pulsesquared.utils.Distance
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** The start screen: a low watch battery first, today's steps and heart rate, the day hour by hour, the last night and workout, then trends. */
@Composable
fun TodayScreen(
    onOpenSleep: () -> Unit,
    onOpenActivities: () -> Unit,
    onOpenCategory: (String) -> Unit = {},
    onOpenDevice: () -> Unit = {},
    /** A plugin's card was tapped: the plugin that gave it, and the card. */
    onOpenPluginCard: (String, PluginCard) -> Unit = { _, _ -> },
    actions: @Composable RowScope.() -> Unit,
    /** Connect on an empty Today: the watches, where one is connected or added. */
    onConnect: () -> Unit = onOpenDevice,
    /** The first run's apps step: the apps that notify the watch. */
    onOpenPhoneNotifications: () -> Unit = {},
    /** The alarm line: the wake-up alarms. */
    onOpenAlarms: () -> Unit = {},
    /** A trend chart: its measure's history. */
    onOpenDetail: (io.github.excusemi.pulsesquared.ui.detail.Measure) -> Unit = {},
    /** As onOpenDetail, from an earlier day: open at that day. */
    onOpenDetailOn: (io.github.excusemi.pulsesquared.ui.detail.Measure, LocalDate) -> Unit = { _, _ -> },
    /** A day of its own, with all that is stored of it. */
    onOpenDay: (LocalDate) -> Unit = {},
    /** The Tide card's tap (a watch with tide): the tide page; null: no Tide card. */
    onOpenTide: (() -> Unit)? = null,
    /** Today's notice of a missing permission: the Permissions page. */
    onOpenPermissions: () -> Unit = {},
    onOpenBattery: () -> Unit = {},
    /** See all of the timeline card. */
    onOpenTimeline: () -> Unit = {},
    /** A night ([io.github.excusemi.pulsesquared.history.NightRow.date]) or workout tapped in the timeline. */
    onOpenNight: (String) -> Unit = {},
    onOpenWorkout: (io.github.excusemi.pulsesquared.history.WorkoutRow) -> Unit = {},
) {
    val health: HealthViewModel = hiltViewModel()
    // Sync now from Watch controls: the same read as the sync button here.
    val syncAsked by io.github.excusemi.pulsesquared.ui.device.SyncNowAsk.asked.collectAsState()
    LaunchedEffect(syncAsked) {
        if (syncAsked) { io.github.excusemi.pulsesquared.ui.device.SyncNowAsk.consumed(); health.onAction(HealthAction.RefreshState) }
    }
    val time: TimeViewModel = hiltViewModel()
    val history: HistoryViewModel = hiltViewModel()
    val workouts: WorkoutsViewModel = hiltViewModel()
    val hs by health.state.collectAsState()
    val ts by time.state.collectAsState()
    val hi by history.ui.collectAsState()
    val wo by workouts.ui.collectAsState()
    // The earlier day the arrows chose, once it is read: until then the day before it stays, whole, so no day shows another's values.
    val today = LocalDate.now()
    val past = hi.past?.takeIf { it.date < today && hi.loaded && wo.loaded }
    // An earlier day is only what is stored: the page's reads of the watch wait until today shows again.
    if (past == null) {
        io.github.excusemi.pulsesquared.ui.design.WhileShown(health.reads)
        io.github.excusemi.pulsesquared.ui.design.WhileShown(time.reads)
    }
    TodayAfterAway(history::showToday)
    val miles by AppUnits.miles.collectAsState()
    val batteries by WatchBattery.byWatch.collectAsState()
    val lastBattery by WatchBattery.now.collectAsState()
    val battery = WatchBattery.shown(batteries, lastBattery)

    LaunchedEffect(Unit) { health.onAction(HealthAction.ScreenOpened) }
    // The age of the heart rate now (and a gap until now) moves on while Today stays open.
    var clock by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(CLOCK_MS)
            clock = LocalDateTime.now()
        }
    }
    val ui = if (past != null) remember(past, hi.days, hi.nights, hi.hrRanges, wo.workouts, hs.stepGoal, today) {
        PastDayModel.of(past, hi.days, hi.nights, wo.workouts, hi.hrRanges, hs.stepGoal, today, java.time.Instant.now(), ZoneId.systemDefault())
    } else TodayModel.of(hs, ts.batteryLevel.takeIf { !ts.fromStore || it > 0 }, hi.nights, wo.workouts.firstOrNull(), hi.days, hours = hi.recentHours,
        storageRead = hi.loaded && wo.loaded, connected = LocalWatchConnected.current, storedSpo2 = hi.recentSpo2).copy(hrRanges = hi.hrRanges, nights = hi.nights)
    val context = LocalContext.current
    // Another watch opened while Today shows (the picker, the widget): what is read of its settings too, not only its values.
    val opened by io.github.excusemi.pulsesquared.session.OpenedWatch.address.collectAsState()
    val hints = remember(hs, opened) {
        runCatching {
            val hub = context.appEntry().pluginHub()
            MeasurementHintSource.forCurrentWatch(context, hub)
        }.getOrElse { { _: String -> null } }
    }
    // What this watch cannot measure at all, so no small card offers it.
    val cannotGive = remember(hs, opened) { runCatching { MeasurementHintSource.notOnCurrentWatch(context, context.appEntry().pluginHub()) }.getOrDefault(emptySet()) }
    val insightChanges by io.github.excusemi.pulsesquared.insights.InsightsSettings.changes.collectAsState()
    val readinessOn = remember(insightChanges) { runCatching { io.github.excusemi.pulsesquared.insights.InsightsSettings(context).readiness }.getOrDefault(false) }
    val hrMeasurement = remember(hs, opened) {
        runCatching {
            val hub = context.appEntry().pluginHub()
            MeasurementHintSource.settingsOfCurrentWatch(hub)["hr_measurement"] as? String
        }.getOrNull()
    }
    // Who made the last change of it, from the kept events (none older than the store keeps).
    val hrBy = remember(hs, opened, hrMeasurement) {
        runCatching {
            val hub = context.appEntry().pluginHub()
            SettingChangedBy.of(Events.events.value, io.github.excusemi.pulsesquared.session.ScreenWatch.key(), "hr_measurement", hrMeasurement, hub::isOn)
        }.getOrNull()
    }
    // The cards of the plugins that run (a JS plugin's blocks): read here so their Compose state recomposes this.
    val hub = remember { runCatching { context.appEntry().pluginHub() }.getOrNull() }
    val pluginStates = hub?.runtime?.states?.collectAsState()?.value.orEmpty()
    val pluginCards = TodayModel.pluginCards(hub?.runtime?.ids().orEmpty().filter { pluginStates[it] == PluginState.Active }.map { id ->
        id to runCatching { hub?.runtime?.plugin(id)?.let { p -> p.ui?.todayCards().orEmpty().map { c -> if (p.beta) c.copy(beta = true) else c } }.orEmpty() }.getOrDefault(emptyList())
    })
    // The plugins that are on, whether or not they run yet: one that starts later than the first change still gets its card.
    val pluginsOn = remember(pluginStates) { runCatching { hub?.let(::pluginsOn) }.getOrNull().orEmpty() }
    // This watch's layout of the cards: read once per watch, each change written at once ([TodayLayoutWriter]).
    val layoutWatch = io.github.excusemi.pulsesquared.session.ScreenWatch.key().ifBlank { CurrentWatch.keyOrLast(context) }
    val layoutStore = remember { runCatching { TodayLayoutStore(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context)) }.getOrNull() }
    var layout by remember(layoutWatch) { mutableStateOf<StoredLayout?>(runCatching { layoutStore?.let { TodayLayoutWriter.app.load(it, layoutWatch) } }.getOrNull()) }
    var hint by remember { mutableStateOf(runCatching { LocalDataStorage.get(context, EDIT_HINT_DONE) }.getOrNull() == null) }
    val firstDay = remember(hi.days, hi.nights, wo.workouts) { DayPick.first(hi.days, hi.nights, wo.workouts, ZoneId.systemDefault()) }
    TodayContent(
        today = today,
        nav = TodayDayNav(past?.date, canBack = firstDay != null && firstDay < (past?.date ?: today), onStep = { history.stepDay(it, firstDay, LocalDate.now()) }, onToday = history::showToday),
        layout = layout,
        watch = layoutWatch,
        pluginsOn = pluginsOn,
        onLayout = { changed ->
            layout = changed
            layoutStore?.let { TodayLayoutWriter.app.write(it, layoutWatch, changed) }
        },
        pluginCards = pluginCards,
        onOpenPluginCard = onOpenPluginCard,
        hints = hints,
        hrMeasurement = hrMeasurement,
        hrBy = hrBy,
        onOpenSetting = { id -> MeasurementHintSource.categoryOf(id)?.let(onOpenCategory) },
        // Read for the Timeline card only.
        ui = if (TodayCards.shows(layout, TodayCards.TIMELINE)) ui.copy(moments = dayMoments(history, hi, wo.workouts, past, clock)) else ui.copy(moments = emptyList()),
        miles = miles,
        onRefresh = { health.onAction(HealthAction.RefreshState) },
        onOpenSleep = onOpenSleep,
        onOpenActivities = onOpenActivities,
        actions = actions,
        battery = remember(battery, opened) { battery?.takeIf { it.watch == CurrentWatch.keyOrLast(context) } },
        onOpenDevice = onOpenDevice,
        onConnect = onConnect,
        firstRun = { FirstRunCard(onOpenProfile = { onOpenCategory(SettingsCatalog.HEALTH.id) }, onOpenApps = onOpenPhoneNotifications, connected = ui.connected) },
        readiness = { io.github.excusemi.pulsesquared.ui.sleep.readinessOf(it) },
        week = { weekInsightsOf(it) },
        hint = hint,
        onEdited = { if (hint) { hint = false; LocalDataStorage.put(context, EDIT_HINT_DONE, "true") } },
        weekInsight = { day -> weekInsightsOf(day)?.let { WeekCard(it, past = day < today) } },
        alarm = todayAlarm(),
        onOpenAlarms = onOpenAlarms,
        // The watch face is a routine: its state and pin live on the watch face page, not on Today.
        face = null,
        onOpenFace = { onOpenCategory(SettingsCatalog.FACES.id) },
        onPinFace = { f -> io.github.excusemi.pulsesquared.watchface.FacePin.pin(context, io.github.excusemi.pulsesquared.watchface.FacePin.end(f, java.time.ZonedDateTime.now())) },
        onUnpinFace = { io.github.excusemi.pulsesquared.watchface.FacePin.unpin(context) },
        now = clock,
        onOpenDetail = onOpenDetail,
        onOpenDetailOn = onOpenDetailOn,
        onOpenDay = onOpenDay,
        onOpenBattery = onOpenBattery,
        onOpenTimeline = onOpenTimeline,
        onOpenNight = onOpenNight,
        onOpenWorkout = onOpenWorkout,
        cannotGive = { it in cannotGive },
        readinessOn = readinessOn,
        onOpenTide = onOpenTide ?: {},
        tideNext = if (onOpenTide == null) null else { { io.github.excusemi.pulsesquared.ui.tide.tideNextNow() } },
        tide = onOpenTide?.let { open -> { io.github.excusemi.pulsesquared.ui.tide.TideTodayCard(open) } },
        bedNow = io.github.excusemi.pulsesquared.ui.sleep.sleepLeftNow(),
        permissions = { io.github.excusemi.pulsesquared.ui.settings.PermissionsNoticeHost(onOpenPermissions) },
        watchReset = { io.github.excusemi.pulsesquared.ui.watchreset.WatchResetHost() },
    )
}

/** Today shows today again after the app was away (not after a turn of the screen). */
@Composable
private fun TodayAfterAway(showToday: () -> Unit) {
    val activity = androidx.activity.compose.LocalActivity.current as? androidx.activity.ComponentActivity ?: return
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP, activity) { if (!activity.isChangingConfigurations) showToday() }
}

/** The plugins that are on and may have a card, as the start of their cards' ids: the app's plugins, and the person's own ones that may show on Today, from what is stored of them. */
private fun pluginsOn(hub: io.github.excusemi.pulsesquared.plugins.PluginHub): Set<String> {
    val js = io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin.RUNTIME_ID
    fun stored(key: String) = hub.storedValue(js, key).orEmpty()
    val own = stored(io.github.excusemi.pulsesquared.plugin.jsruntime.UserPluginStore.IDS).split(',').filter { it.isNotBlank() }.filter { id ->
        stored("$id.on") == "yes" && io.github.excusemi.pulsesquared.plugin.jsruntime.JsUi.PERMISSION_TODAY in stored("$id.approved").split(' ')
    }
    return (hub.runtime.ids().filter { it != js && hub.isOn(it) }.map { TodayCards.pluginStart(it, null) } + own.map { TodayCards.pluginStart(js, it) }).toSet()
}

/** Stored once the line on editing Today was closed or no longer needed. */
private const val EDIT_HINT_DONE = "today_edit_hint_done"

/** How often Today's clock moves on (the age of the heart rate now is shown in minutes). */
private const val CLOCK_MS = 30_000L

@Composable
fun TodayContent(
    /** The values of the day shown: today's ([TodayModel]) or an earlier day's ([PastDayModel]). */
    ui: TodayUi,
    miles: Boolean = false,
    today: LocalDate = LocalDate.now(),
    /** The arrows beside the date and the earlier day they chose; null: today without them. */
    nav: TodayDayNav? = null,
    onRefresh: () -> Unit = {},
    onOpenSleep: () -> Unit = {},
    onOpenActivities: () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    hints: (String) -> Hint? = { null },
    onOpenSetting: (String) -> Unit = {},
    /** The watch's hr_measurement as read last ("off", "activities", "always"); null: not read. Explains a gap in the heart rate chart. */
    hrMeasurement: String? = null,
    /** Who made the last change of hrMeasurement, and when; null: not known. */
    hrBy: SettingChangedBy? = null,
    /** Now, for a gap from the last reading until now. */
    now: LocalDateTime = LocalDateTime.now(),
    /** The watch battery: a card at the top while it must be charged; the top bar shows it otherwise. */
    battery: BatteryNow? = null,
    onOpenDevice: () -> Unit = {},
    /** The plugins' cards ([TodayModel.pluginCards]), under the app's own cards of today. */
    pluginCards: List<TodayPluginCard> = emptyList(),
    onOpenPluginCard: (String, PluginCard) -> Unit = { _, _ -> },
    /** Connect, under the line of an empty Today while the watch is not connected; null: no button. */
    onConnect: (() -> Unit)? = null,
    /** The first run's three steps ([FirstRunCard]), at the top until done or skipped. */
    firstRun: (@Composable () -> Unit)? = null,
    /** The app's readiness of a morning: merged with the watch's recovery into the last night tile's verdict. */
    readiness: @Composable (io.github.excusemi.pulsesquared.history.NightRow) -> io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad = { io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad.Done(null) },
    /** The week's insight as of a day, under More at the bottom. */
    weekInsight: @Composable (LocalDate) -> Unit = {},
    /** The next alarm, a chip beside the title; null: no chip. */
    alarm: TodayAlarm? = null,
    onOpenAlarms: () -> Unit = {},
    /** The watch face, a chip beside the title; null: not read, no chip. */
    face: TodayFace? = null,
    onOpenFace: () -> Unit = {},
    onPinFace: (io.github.excusemi.pulsesquared.watchface.FacePin.For) -> Unit = {},
    onUnpinFace: () -> Unit = {},
    /** A trend chart was tapped: its measure's history. */
    onOpenDetail: (io.github.excusemi.pulsesquared.ui.detail.Measure) -> Unit = {},
    /** As onOpenDetail, from an earlier day: open at that day. */
    onOpenDetailOn: (io.github.excusemi.pulsesquared.ui.detail.Measure, LocalDate) -> Unit = { _, _ -> },
    /** A day of its own, with all that is stored of it. */
    onOpenDay: (LocalDate) -> Unit = {},
    /** The Tide card (a watch with tide): today's highs and lows; null: none. */
    tide: (@Composable () -> Unit)? = null,
    onOpenTide: () -> Unit = {},
    /** The next high or low water, for the small Tide card. */
    tideNext: (@Composable () -> TideNext?)? = null,
    /** In the evening: sleep left if going to bed now; null outside the window. */
    bedNow: io.github.excusemi.pulsesquared.sleepleft.SleepLeftNow? = null,
    /** This watch's layout of the cards ([TodayLayoutStore]); null: the standard one. */
    layout: StoredLayout? = null,
    /** The watch [layout] is of: a drag and an Undo end with it, so neither reaches another watch's layout. */
    watch: String = "",
    /** The plugins that are on ([TodayCards.pluginStart]), also while they have no card yet. */
    pluginsOn: Set<String> = emptySet(),
    /** A changed layout (null: back to the standard one); null: the cards can not be changed. */
    onLayout: ((StoredLayout?) -> Unit)? = null,
    /** Opens in edit mode (a test's picture). */
    editing: Boolean = false,
    /** The one notice of a permission missing for something that is on ([io.github.excusemi.pulsesquared.ui.settings.PermissionsNotice]); null: none. */
    permissions: (@Composable () -> Unit)? = null,
    /** The question after a reset of the watch ([io.github.excusemi.pulsesquared.ui.watchreset.WatchResetCard]); null: none. */
    watchReset: (@Composable () -> Unit)? = null,
    onOpenBattery: () -> Unit = {},
    onOpenTimeline: () -> Unit = {},
    onOpenNight: (String) -> Unit = {},
    onOpenWorkout: (io.github.excusemi.pulsesquared.history.WorkoutRow) -> Unit = {},
    /** Whether the watch can never give a measurement (its family profile's id): its card is not offered. */
    cannotGive: (String) -> Boolean = { false },
    /** The app's readiness is switched on: it can be a small card. */
    readinessOn: Boolean = false,
    /** What stood out in the week before a day's, for the small Week insight card. */
    week: @Composable (LocalDate) -> List<io.github.excusemi.pulsesquared.insights.WeekInsight>? = { null },
    /** Say once how the cards are edited; [onEdited]: they were, or the line was closed. */
    hint: Boolean = false,
    onEdited: () -> Unit = {},
) {
    // An earlier day is over: what is measured against now is measured against its last moment.
    val past = nav?.day != null && nav.day < today
    val day = if (past) nav!!.day!! else today
    val at = if (past) day.atTime(java.time.LocalTime.MAX) else now
    var range by remember { mutableStateOf(HistoryRange.WEEK) }
    var edit by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(editing) }
    /** The sheets and the question of edit mode, the card just added, and a card opened large. */
    var adding by remember { mutableStateOf(false) }
    var resetting by remember { mutableStateOf(false) }
    var added by remember(watch) { mutableStateOf<String?>(null) }
    var large by remember { mutableStateOf<String?>(null) }
    // The next alarm and the watch face: two small chips beside the title; a tap opens their page.
    val chips: (@Composable (Boolean) -> Unit)? = if (past) { compact ->
        HeaderChip(Icons.Filled.Today, stringResource(R.string.today), compact, stringResource(R.string.today_back_to_today), "today-back-to-today", nav!!.onToday)
    } else if (alarm == null && face == null) null else { compact ->
        alarm?.let { AlarmChip(it, onOpenAlarms, compact) }
        face?.let { FaceChip(it, onOpenFace, compact, onPin = onPinFace, onUnpin = onUnpinFace) }
    }
    // The read named as the health view model names it: one operation in the header, not two.
    val reading = stringResource(if (ui.readingLifeLog) R.string.today_reading_lifelog else R.string.today_reading_steps)
    // The title greets by the time of day (plain "Today" in the small hours), today's date in full under it.
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val greeting = if (past) dayTitle(day, today, locale) else stringResource(when (now.hour) { in 5..11 -> R.string.today_greeting_morning; in 12..17 -> R.string.today_greeting_afternoon; in 18..23 -> R.string.today_greeting_evening; else -> R.string.today })
    // A weekday as the title is not said twice.
    val low = io.github.excusemi.pulsesquared.ui.design.LocalCompactHeight.current
    val named = !past || low || day == today.minusDays(1)
    val dateLine = day.format(io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale, with(io.github.excusemi.pulsesquared.i18n.DateText) {
        if (day.year == today.year) (if (named) LONG_WEEKDAY_DAY_MONTH else LONG_DAY_MONTH) else if (named) LONG_WEEKDAY_DAY_MONTH_YEAR else LONG_DAY_MONTH_YEAR
    }))
        .replaceFirstChar { it.titlecase(locale) }
    val scroll = androidx.compose.foundation.rememberScrollState()
    // All of an arrangement belongs to one watch: with another one on the page the drag, the Undo and its save are gone.
    val drag = androidx.compose.runtime.key(watch) { rememberBoardDrag() }
    val snackbar = remember(watch) { androidx.compose.material3.SnackbarHostState() }
    val scope = androidx.compose.runtime.key(watch) { androidx.compose.runtime.rememberCoroutineScope() }
    // What the last move or hide left, while its Undo is offered; anything else that changes the layout ends the offer.
    var offered by remember(watch) { mutableStateOf<StoredLayout?>(null) }
    val current by androidx.compose.runtime.rememberUpdatedState(layout)
    LaunchedEffect(watch, layout) {
        if (offered != null && layout != offered) {
            offered = null
            snackbar.currentSnackbarData?.dismiss()
        }
    }
    val movedText = stringResource(R.string.today_moved)
    val removedText = stringResource(R.string.today_card_removed)
    val addedText = stringResource(R.string.today_card_added)
    val rowMovedText = stringResource(R.string.today_row_moved)
    val undoText = stringResource(R.string.sg_undo)
    /** [next] in place of [layout], with a short Undo that puts back exactly what was there, an older version's layout too. */
    fun change(next: TodayLayout, said: String) {
        val save = onLayout ?: return
        val was = layout
        onEdited()
        save(next)
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            offered = next
            val undo = snackbar.showSnackbar(said, undoText, duration = androidx.compose.material3.SnackbarDuration.Short) == androidx.compose.material3.SnackbarResult.ActionPerformed
            // Only over what it was offered for.
            if (undo && offered == next && current == next) {
                drag.glide()
                save(was)
            }
            if (offered == next) offered = null
        }
    }
    // The cards are moved and chosen on today.
    val onLayout = onLayout.takeIf { !past }
    val editing = edit && onLayout != null
    // Edit Today beside its date, once there are cards to edit.
    val pencil = @Composable { DayArrow(Icons.Filled.Edit, stringResource(R.string.today_edit), true, "today-edit-pencil") { edit = true } }
    val arrows: (@Composable RowScope.() -> Unit)? = if (onLayout != null && !editing && ui.stored && !ui.nothingYet && (nav == null || !nav.canBack)) { -> pencil() }
        else if (nav == null || editing || !ui.stored || (!past && !nav.canBack)) null else { ->
        if (onLayout != null) pencil()
        DayArrow(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.today_day_back), nav.canBack, "today-day-back") { nav.onStep(-1) }
        DayArrow(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.today_day_forward), past, "today-day-forward") { nav.onStep(1) }
        if (past && low) chips?.invoke(false)
    }
    // A short window has no line for the date and no chips: an earlier day has the date as its title, the way back beside the arrows.
    val title = if (editing) stringResource(R.string.today_edit) else if (past && low) dateLine else greeting
    if (editing) androidx.activity.compose.BackHandler { edit = false }
    // The refresh stays while editing: without it the screen builds its content anew, and a card would lose what it was set to.
    SwScreen(title, scrollState = scroll, refreshing = ui.refreshing, onRefresh = onRefresh.takeIf { !past }, actions = actions, titleTrailing = chips.takeIf { !editing }, readingLabel = reading,
        subtitle = dateLine.takeIf { !editing }, subtitleTrailing = arrows) {
        if (editing) EditButtons({ adding = true }, { edit = false }, "today-edit-top")
        else if (hint && onLayout != null && layout == null && ui.stored && !ui.nothingYet) EditHint(onEdited)
        if (!past) battery?.takeIf { it.chargeNow }
            ?.let { LowBatteryCard(it, onOpenDevice) }
        if (!past) watchReset?.invoke()
        if (!past) permissions?.invoke()
        // Once there are values the setup steps come under the hero, so they do not take the top of the screen.
        val firstRunUnderHero = ui.stored && !ui.nothingYet
        if (!past && !firstRunUnderHero) firstRun?.invoke()
        bedNow?.takeIf { !past }?.let { io.github.excusemi.pulsesquared.ui.sleep.BedNowLine(it) }
        val problem = if (past) null else TodayModel.problem(ui.backgroundLine, recentWords(), hour24(), readFailed = ui.readFailed)
        // First use: one card that says what to do, the two cards the first sync fills, and nothing that only says "no data".
        // The stored days are still being read: nothing is known yet, so nothing is shown as a value.
        if (!ui.stored) {
            StoredLoadLine(true)
            return@SwScreen
        }
        val first = !past && ui.nothingYet
        if (first) {
            // Nothing ever read: while the read runs, or while the watch is away, one line says so and no card shows "--".
            val load = Load.of(false, ui.refreshing, ui.connected)
            if (load != Load.Failed) {
                LoadLine(load, notConnected = stringResource(R.string.today_connect))
                if (load == Load.NotConnected && onConnect != null) {
                    SwButton(stringResource(R.string.today_connect_button), onConnect, Modifier.fillMaxWidth().testTag("today-connect"),
                        kind = ButtonKind.FILLED)
                }
                problem?.let { SignalLine(it) }
                return@SwScreen
            }
            FirstSyncCard(problem, ui.refreshing, onRefresh)
        } else problem?.let { SignalLine(it) }
        // A card whose values are read again keeps them under a thin moving line; values not the watch's now are in the stale ink.
        // The usual steps per hour (an average day of the last 30) as ghost bars behind the steps of each hour.
        val usual = remember(ui.hours, day) { HourProfiles.of(ui.hours, day, USUAL_DAYS)?.average }
        // The setting is the one of now: it explains no gap of an earlier day.
        val hrGap = if (past) null else TodayModel.hrDayGap(hrMeasurement, ui.slots.filter { it.time.toLocalDate() == today }, now)
        // The first sync fills these two: they show as they are, the layout comes once there is more.
        if (first) {
            StepsCard(ui, miles, hints, onOpenSetting, today, reading = ui.refreshing, usual = usual)
            HeartCard(ui, hints, onOpenSetting, historyLine = false, gap = hrGap, gapBy = hrBy, now = now,
                nowMs = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), today = today,
                reading = ui.readingLifeLog)
            return@SwScreen
        }
        // The rows as this watch's layout has them, the hidden cards left out; a card's size follows from its row.
        val pluginsById = pluginCards.associateBy { TodayCards.plugin(it.plugin, it.card.userPlugin, it.card.id) }
        // Breathing only with an exercise of the last 7 days ([io.github.excusemi.pulsesquared.history.BreathingShown.SHOWN_DAYS]).
        val available = TodayCards.ALL.filter {
            !(past && it in TodayCards.NOW_ONLY) && (it != TodayCards.TIDE || tide != null) && (it != TodayCards.BREATHING || ui.breathing != null || ui.breathingCard) && (it != TodayCards.READINESS || readinessOn) &&
                TodayCards.MEASUREMENT[it]?.let(cannotGive) != true
        } + if (past) emptySet() else pluginsById.keys
        val charts: (String) -> Boolean = { id -> pluginsById[TodayCards.base(id)]?.card?.blocks?.any { it is io.github.excusemi.pulsesquared.plugin.api.UiBlock.Chart } == true }
        val complete = TodayCards.complete(layout, available, { it !in TodayCards.FULL_ONLY && !charts(it) }, pluginsOn)
        val rows = TodayCards.visible(complete, available)
        // The battery is in the top bar of every tab (and a card above while it must be charged): a card of its own only once chosen.
        // Trends only once a day has a value: charts that say "no data" tell nothing.
        val hasDays = ui.days.any { it.steps != null || it.hrRest != null || it.hrMax != null }
        val nowMs = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        // From an earlier day the pages open at that day, or its night.
        val night = ui.lastNight
        val openDetail: (Measure) -> Unit = if (!past) onOpenDetail else { m ->
            (if (m.nightly) night?.let { io.github.excusemi.pulsesquared.history.NightEvening.of(it) } else day)?.let { onOpenDetailOn(m, it) } ?: onOpenDetail(m)
        }
        val openSleep: () -> Unit = if (past && night != null) { { onOpenNight(night.date) } } else onOpenSleep
        val source = TodaySource(ui, miles, day, at, nowMs, battery, alarm, readiness, openDetail, openSleep, onOpenBattery, onOpenAlarms, onOpenTimeline, onOpenActivities, onOpenTide, tideNext, onOpenDay,
            past, onOpenWorkout, range.days, week, { large = it },
            if (past) null else TodayModel.hrNowGap(hrMeasurement, ui.hrNow, ui.hrNowAtMs, nowMs), { onOpenSetting(HrSensor.SETTING_ID) })
        val shown = rows.flatten().map(TodayCards::base).toSet()
        val upText = stringResource(R.string.today_edit_move_up)
        val downText = stringResource(R.string.today_edit_move_down)
        val besideText = stringResource(R.string.today_move_beside)
        val besideNextText = stringResource(R.string.today_move_beside_next)
        val ownText = stringResource(R.string.today_move_own_row)
        val big = @Composable { id: String -> BigCard(id, source, hasDays, range, { range = it }, if (past) { _ -> null } else hints, onOpenSetting, usual, hrGap, hrBy, shown, tide, { weekInsight(day) }, onOpenNight, onOpenWorkout,
                pluginsById[id], onOpenPluginCard) }
        val info = @Composable { id: String -> todayCardInfo(id, pluginsById) }
        fun remove(id: String) = change(TodayCards.remove(complete, id), removedText)
        androidx.compose.runtime.key(watch) { TodayBoard(rows, scroll, drag,
            // A plugin's card of two in a row is itself, narrow; one with a chart needs the whole width for it.
            small = { id, n -> pluginsById[TodayCards.base(id)]?.let { p -> if (n == 2 && !charts(id)) null else pluginValue(id, p) { onOpenPluginCard(p.plugin, p.card) } }
                ?: if (TodayCards.isPlugin(id)) null else todayValue(id, source) },
            big = { id -> big(TodayCards.base(id)) },
            actions = { id ->
                val hide = stringResource(R.string.today_edit_remove, info(id).title)
                listOf(TodayCards.Step.UP to upText, TodayCards.Step.DOWN to downText, TodayCards.Step.BESIDE_PREVIOUS to besideText, TodayCards.Step.BESIDE_NEXT to besideNextText, TodayCards.Step.OWN_ROW to ownText).mapNotNull { (step, text) ->
                    TodayCards.step(rows, id, step)?.let { drop ->
                        androidx.compose.ui.semantics.CustomAccessibilityAction(text) { drag.glide(); change(TodayCards.drop(complete, rows, id, drop), movedText); true }
                    }
                } + androidx.compose.ui.semantics.CustomAccessibilityAction(hide) { remove(id); true }
            },
            onDrop = if (onLayout == null) null else { id, drop ->
                val next = TodayCards.drop(complete, rows, id, drop)
                if (next != complete) change(next, movedText)
            },
            under = if (firstRunUnderHero && !past) firstRun else null,
            onEdit = { edit = true },
            edit = if (!editing) null else BoardEdit({ info(it).title }, ::remove, { TodayCards.base(it) == TodayCards.STEPS && ui.steps != null }) { from, before ->
                val next = TodayCards.moveRow(complete, rows, from, before)
                if (next != complete) { drag.glide(); change(next, rowMovedText) }
            }) }
        large?.let { id -> LargeSheet({ large = null }) { big(id) } }
        if (adding && editing) {
            val cards = available.map { id ->
                val look = pluginsById[id]?.let { pluginValue(id, it) {} } ?: todayValue(id, source)
                AddCard(id, addIcon(id, look.icon), when (id) {
                    TodayCards.TIMELINE -> MaterialTheme.colorScheme.primary
                    TodayCards.WORKOUT -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> look.tint
                }, id in shown, TodayCards.room(complete, rows, id))
            }
            AddCardSheet(cards, info, onAdd = { id ->
                adding = false
                TodayCards.add(complete, rows, id)?.let { (next, place) -> change(next, addedText); added = place }
            }, onDismiss = { adding = false })
        }
        // The new card is brought in sight and marked for a moment.
        added?.let { place ->
            LaunchedEffect(place) {
                repeat(3) { androidx.compose.runtime.withFrameNanos { } }
                drag.marked = place
                drag.rect(place)?.let { r ->
                    val top = r.top + drag.origin.y - drag.view.top
                    if (top < 0 || r.bottom + drag.origin.y > drag.view.bottom) scroll.animateScrollTo((scroll.value + top - drag.view.height / 3).toInt().coerceAtLeast(0))
                }
                delay(MARKED_MS)
                drag.marked = null
                added = null
            }
        }
        if (editing) {
            // Without a card the buttons at the top are just above.
            if (rows.isNotEmpty()) EditButtons({ adding = true }, { edit = false }, "today-edit-end")
            io.github.excusemi.pulsesquared.ui.design.SwButton(stringResource(R.string.today_edit_reset), { resetting = true }, Modifier.fillMaxWidth().testTag("today-edit-reset"), kind = ButtonKind.TEXT)
        } else if (onLayout != null) {
            // A quiet row at the end, as the settings rows: the accent badge its one colored mark, so it never outweighs the cards.
            io.github.excusemi.pulsesquared.ui.design.GroupCard(rows = listOf {
                io.github.excusemi.pulsesquared.ui.design.SwListRow(stringResource(R.string.today_edit), Modifier.testTag("today-edit").searchTarget(TODAY_EDIT_KEY),
                    subtitle = stringResource(R.string.today_edit_sub), icon = Icons.Filled.Tune,
                    iconTint = MaterialTheme.colorScheme.primary, onClick = { edit = true })
            })
        }
    }
    if (resetting) io.github.excusemi.pulsesquared.ui.design.SwDialog(stringResource(R.string.today_edit_reset_ask), { resetting = false }, stringResource(R.string.today_edit_reset_do),
        { resetting = false; onLayout?.invoke(null) }, dismiss = stringResource(R.string.cancel)) { androidx.compose.material3.Text(stringResource(R.string.today_edit_reset_body)) }
    io.github.excusemi.pulsesquared.ui.common.SnackbarOverlay(snackbar)
}

/** How long a card that was just added is marked. */
private const val MARKED_MS = 1_800L

/** A card of Today that has no page of its own, whole: what its small form opens. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun LargeSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) =
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().testTag("today-large").verticalScroll(rememberScrollState()).padding(horizontal = io.github.excusemi.pulsesquared.ui.design.Space.gutter).padding(bottom = 24.dp)) { content() }
    }

/** An earlier day's title: "Yesterday", else its weekday. */
@Composable
private fun dayTitle(day: LocalDate, today: LocalDate, locale: java.util.Locale): String =
    if (day == today.minusDays(1)) stringResource(R.string.today_yesterday)
    else day.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }

@Composable
internal fun DayArrow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, enabled: Boolean, tag: String, onClick: () -> Unit) =
    androidx.compose.material3.IconButton(onClick, Modifier.size(48.dp).testTag(tag), enabled = enabled) { androidx.compose.material3.Icon(icon, text) }

/** Card [id] by itself, away from Today (the home screen widget's small window), as it is alone in its row there, without the rows of other values. */
@Composable
internal fun TodayCardAlone(id: String, s: TodaySource) = BigCard(id, s, hasDays = true, HistoryRange.WEEK, {}, { null }, {}, usual = null, hrGap = null, hrBy = null,
    shown = setOf(TodayCards.CARDIO, TodayCards.OXYGEN), tide = null, weekInsight = {}, onOpenNight = {}, onOpenWorkout = {}, plugin = null, onOpenPluginCard = { _, _ -> })

/** Card [id] alone in its row: its chart, its day or its whole card; a value without a richer view as a roomy card, never an empty box. */
@Composable
private fun BigCard(
    id: String, s: TodaySource, hasDays: Boolean, range: HistoryRange, onRange: (HistoryRange) -> Unit, hints: (String) -> Hint?, onOpenSetting: (String) -> Unit, usual: List<Float?>?,
    hrGap: HrGap?, hrBy: SettingChangedBy?, shown: Set<String>, tide: (@Composable () -> Unit)?, weekInsight: @Composable () -> Unit,
    onOpenNight: (String) -> Unit, onOpenWorkout: (io.github.excusemi.pulsesquared.history.WorkoutRow) -> Unit, plugin: TodayPluginCard?, onOpenPluginCard: (String, PluginCard) -> Unit,
) {
    val ui = s.ui
    val today = s.today
    val roomy = @Composable { io.github.excusemi.pulsesquared.ui.design.RoomyCard(todayValue(id, s)) }
    /** The chart of [m] over the chosen days with today's value under it; without a day that has one, the roomy card. */
    @Composable
    fun trend(m: Measure, tag: String) {
        val days = remember(ui.days, ui.nights, today, range) { MeasureTrend.of(m, ui.days, ui.nights, today, range.days, io.github.excusemi.pulsesquared.ui.detail.DisplayUnits(), s.past).hasValue }
        if (!days) return roomy()
        val v = todayValue(id, s)
        val now = if (s.past) io.github.excusemi.pulsesquared.ui.stats.StatText.date(today, androidx.compose.ui.platform.LocalConfiguration.current.locales[0]) else stringResource(if (m.nightly) R.string.today_last_night else R.string.today)
        val below: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            (v.value ?: "--".takeIf { s.past })?.let { io.github.excusemi.pulsesquared.ui.design.StatRow(now, "$it ${v.unit}".trim()) }
        }
        if (m == Measure.ENERGY) EnergyTrendCard(ui.days, today, range.days, ui.dayline, past = s.past, below = below) { s.onOpenDetail(m) }
        else MeasureTrendCard(m, ui.days, ui.nights, today, range.days, tag, onOpen = { s.onOpenDetail(m) }, past = s.past, below = below)
    }
    when (id) {
        TodayCards.STEPS -> if (ui.steps != null) StepsHero(ui, reading = ui.refreshing, past = s.past) { s.onOpenDetail(Measure.STEPS) } else roomy()
        TodayCards.HOURS -> StepsCard(ui, s.miles, hints, onOpenSetting, today, reading = ui.refreshing, usual = usual, hero = true, past = s.past, counted = s.countedTo)
        TodayCards.DISTANCE -> trend(Measure.DISTANCE, "today-big-distance")
        TodayCards.ENERGY -> trend(Measure.ENERGY, "")
        TodayCards.ACTIVE -> trend(Measure.ACTIVITY, "today-big-active")
        TodayCards.NIGHT -> NightTile(ui, today, s.now, s.readiness, s.onOpenSleep, s.past)
        TodayCards.RECOVERY -> {
            val night = s.night
            val load = night?.let { s.readiness(it) }
            val v = night?.let { io.github.excusemi.pulsesquared.ui.sleep.VerdictModel.of(io.github.excusemi.pulsesquared.ui.sleep.RecoveryModel.of(it), (load as? io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad.Done)?.result) }
            if (night != null && v != null) io.github.excusemi.pulsesquared.ui.sleep.RecoveryCard(night, isLast = true, readiness = load!!, onOpen = s.onOpenSleep) else roomy()
        }
        TodayCards.CARDIO -> if (io.github.excusemi.pulsesquared.ui.stats.newestCardio(io.github.excusemi.pulsesquared.ui.stats.cardioDays(ui.days, today, s.past), today) == null) roomy()
            else io.github.excusemi.pulsesquared.ui.design.SwCard(androidx.compose.ui.Modifier.testTag("today-cardio-card"), onClick = { s.onOpenDetail(Measure.CARDIO) }) {
                SectionLabel(stringResource(R.string.stats_load_title), dot = io.github.excusemi.pulsesquared.theme.Sw.colors.heart, icon = Icons.Filled.MonitorHeart, action = { OpenHint() })
                io.github.excusemi.pulsesquared.ui.stats.CardioLoadRow(io.github.excusemi.pulsesquared.ui.stats.cardioDays(ui.days, today, s.past), today)
            }
        TodayCards.HEART -> HeartCard(ui, hints, onOpenSetting, historyLine = true, gap = hrGap, gapBy = hrBy, now = s.now, onOpen = { s.onOpenDetail(Measure.HEART) },
            nowMs = s.nowMs, today = today, reading = ui.readingLifeLog, cardio = TodayCards.CARDIO !in shown, oxygen = TodayCards.OXYGEN !in shown, past = s.past, clockTime = s.alone)
        TodayCards.TIMELINE -> TimelineCard(ui.moments, s.miles, s.onOpenTimeline, onOpenNight, onOpenWorkout, s.past)
        TodayCards.BREATHING -> if (ui.breathing == null) roomy() else BreathingCard(ui.breathing, today, reading = ui.readingLifeLog, past = s.past)
        TodayCards.WORKOUT -> if (s.past) DayWorkoutsCard(ui.dayWorkouts, s.miles, onOpenWorkout) else LastWorkoutCard(ui, s.miles, s.onOpenWorkouts)
        TodayCards.TIDE -> tide?.invoke()
        TodayCards.HRV -> if (io.github.excusemi.pulsesquared.ui.sleep.HrvTrend.of(ui.nights, today, range.days) == null) roomy()
            else io.github.excusemi.pulsesquared.ui.sleep.HrvTrendCard(ui.nights, today, range.days, status = !s.past, onOpen = s.onOpenSleep)
        TodayCards.BREATHING_RATE -> trend(Measure.NIGHT_BREATHING, "today-big-breathing")
        TodayCards.TRENDS -> if (hasDays) Column(verticalArrangement = Arrangement.spacedBy(io.github.excusemi.pulsesquared.ui.design.Space.gap)) {
            SectionLabel(stringResource(R.string.today_trends), Modifier.testTag("today-trends"), icon = Icons.AutoMirrored.Filled.ShowChart, action = {
                Row { HistoryRange.entries.forEach { r -> LabelAction(r.text(), { onRange(r) }, selected = r == range) } }
            })
            // The page's actions with this card are on its label, not on every chart.
            androidx.compose.runtime.CompositionLocalProvider(io.github.excusemi.pulsesquared.ui.design.LocalCardActions provides null) {
                StepsTrendCard(ui.days, today, range.days, s.past) { s.onOpenDetail(Measure.STEPS) }
                HeartTrendCard(ui.days, today, range.days, ui.hrRanges) { s.onOpenDetail(if (it == HeartTrend.CARDIO_LOAD) Measure.CARDIO else Measure.HEART) }
                MeasureTrendCard(Measure.ACTIVITY, ui.days, emptyList(), today, range.days, TrendCardIds.ACTIVITY, onOpen = { s.onOpenDetail(Measure.ACTIVITY) }, past = s.past)
                EnergyTrendCard(ui.days, today, range.days, ui.dayline, past = s.past) { s.onOpenDetail(Measure.ENERGY) }
                // Distance: a row to its history, so the trends stay short.
                TrendLinksCard(listOf(Measure.DISTANCE), ui.days, emptyList(), today, range.days, s.past, s.onOpenDetail)
            }
        }
        // The table of the period against the one before, shown as it is.
        TodayCards.TABLE -> if (hasDays) MoreSection { TrendsCard(ui.days, today, range.days, s.miles, s.past) }
        TodayCards.INSIGHT -> weekInsight()
        else -> if (plugin != null) PluginTodayCard(plugin.card) { onOpenPluginCard(plugin.plugin, plugin.card) } else if (!TodayCards.isPlugin(id)) roomy()
    }
}

/** The search key of Edit Today. */
const val TODAY_EDIT_KEY = "today/edit"
