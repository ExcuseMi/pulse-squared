package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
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
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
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
    io.github.excusemi.pulsesquared.ui.design.WhileShown(health.reads)
    // Sync now from Watch controls: the same read as the sync button here.
    val syncAsked by io.github.excusemi.pulsesquared.ui.device.SyncNowAsk.asked.collectAsState()
    LaunchedEffect(syncAsked) {
        if (syncAsked) { io.github.excusemi.pulsesquared.ui.device.SyncNowAsk.consumed(); health.onAction(HealthAction.RefreshState) }
    }
    val time: TimeViewModel = hiltViewModel()
    io.github.excusemi.pulsesquared.ui.design.WhileShown(time.reads)
    val history: HistoryViewModel = hiltViewModel()
    val workouts: WorkoutsViewModel = hiltViewModel()
    val hs by health.state.collectAsState()
    val ts by time.state.collectAsState()
    val hi by history.ui.collectAsState()
    val wo by workouts.ui.collectAsState()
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
    val ui = TodayModel.of(hs, ts.batteryLevel.takeIf { !ts.fromStore || it > 0 }, hi.nights, wo.workouts.firstOrNull(), hi.days, hours = hi.recentHours,
        storageRead = hi.loaded && wo.loaded, connected = LocalWatchConnected.current, storedSpo2 = hi.recentSpo2).copy(hrRanges = hi.hrRanges, nights = hi.nights).let { u ->
            val day = clock.toLocalDate()
            // Of the stored rows only; a workout or night that comes in later is a new row.
            val moments = remember(hi.nights, wo.workouts, hi.days, hi.recentHours, day, clock.hour) {
                TimelineModel.today(day, hi.nights, wo.workouts, hi.days, hi.recentHours, java.time.Instant.now(), ZoneId.systemDefault())
            }
            u.copy(moments = moments)
        }
    val context = LocalContext.current
    val hints = remember(hs) {
        runCatching {
            val hub = context.appEntry().pluginHub()
            MeasurementHintSource.forCurrentWatch(context, hub)
        }.getOrElse { { _: String -> null } }
    }
    // What this watch cannot measure at all, so no small card offers it.
    val cannotGive = remember(hs) { runCatching { MeasurementHintSource.notOnCurrentWatch(context, context.appEntry().pluginHub()) }.getOrDefault(emptySet()) }
    val insightChanges by io.github.excusemi.pulsesquared.insights.InsightsSettings.changes.collectAsState()
    val readinessOn = remember(insightChanges) { runCatching { io.github.excusemi.pulsesquared.insights.InsightsSettings(context).readiness }.getOrDefault(false) }
    val hrMeasurement = remember(hs) {
        runCatching {
            val hub = context.appEntry().pluginHub()
            MeasurementHintSource.settingsOfCurrentWatch(hub)["hr_measurement"] as? String
        }.getOrNull()
    }
    // Who made the last change of it, from the kept events (none older than the store keeps).
    val hrBy = remember(hs, hrMeasurement) {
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
    // This watch's layout of the cards: read once per watch, each change written at once.
    val layoutWatch = io.github.excusemi.pulsesquared.session.ScreenWatch.key().ifBlank { CurrentWatch.keyOrLast(context) }
    val layoutStore = remember { runCatching { TodayLayoutStore(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context)) }.getOrNull() }
    var layout by remember(layoutWatch) { mutableStateOf<StoredLayout?>(runCatching { layoutStore?.load(layoutWatch) }.getOrNull()) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    TodayContent(
        layout = layout,
        watch = layoutWatch,
        pluginsOn = pluginsOn,
        onLayout = { changed ->
            layout = changed
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { if (changed == null) layoutStore?.reset(layoutWatch) else layoutStore?.save(layoutWatch, changed) }
                    .onFailure { timber.log.Timber.w(it, "Today layout not saved for %s", layoutWatch) }
                timber.log.Timber.i("Today layout for %s: %s", layoutWatch, changed?.encode() ?: "standard")
            }
        },
        pluginCards = pluginCards,
        onOpenPluginCard = onOpenPluginCard,
        hints = hints,
        hrMeasurement = hrMeasurement,
        hrBy = hrBy,
        onOpenSetting = { id -> MeasurementHintSource.categoryOf(id)?.let(onOpenCategory) },
        ui = ui,
        miles = miles,
        onRefresh = { health.onAction(HealthAction.RefreshState) },
        onOpenSleep = onOpenSleep,
        onOpenActivities = onOpenActivities,
        actions = actions,
        battery = remember(battery) { battery?.takeIf { it.watch == CurrentWatch.keyOrLast(context) } },
        onOpenDevice = onOpenDevice,
        onConnect = onConnect,
        firstRun = { FirstRunCard(onOpenProfile = { onOpenCategory(SettingsCatalog.HEALTH.id) }, onOpenApps = onOpenPhoneNotifications, connected = ui.connected) },
        readiness = { io.github.excusemi.pulsesquared.ui.sleep.readinessOf(it) },
        weekInsight = { InsightCards(readiness = false) },
        alarm = todayAlarm(),
        onOpenAlarms = onOpenAlarms,
        // The watch face is a routine: its state and pin live on the watch face page, not on Today.
        face = null,
        onOpenFace = { onOpenCategory(SettingsCatalog.FACES.id) },
        onPinFace = { f -> io.github.excusemi.pulsesquared.watchface.FacePin.pin(context, io.github.excusemi.pulsesquared.watchface.FacePin.end(f, java.time.ZonedDateTime.now())) },
        onUnpinFace = { io.github.excusemi.pulsesquared.watchface.FacePin.unpin(context) },
        now = clock,
        onOpenDetail = onOpenDetail,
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
    )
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

/** How often Today's clock moves on (the age of the heart rate now is shown in minutes). */
private const val CLOCK_MS = 30_000L

@Composable
fun TodayContent(
    ui: TodayUi,
    miles: Boolean = false,
    today: LocalDate = LocalDate.now(),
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
    readiness: @Composable (String) -> io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad = { io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad.Done(null) },
    /** The week's insight, under More at the bottom. */
    weekInsight: @Composable () -> Unit = {},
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
    onOpenBattery: () -> Unit = {},
    onOpenTimeline: () -> Unit = {},
    onOpenNight: (String) -> Unit = {},
    onOpenWorkout: (io.github.excusemi.pulsesquared.history.WorkoutRow) -> Unit = {},
    /** Whether the watch can never give a measurement (its family profile's id): its card is not offered. */
    cannotGive: (String) -> Boolean = { false },
    /** The app's readiness is switched on: it can be a small card. */
    readinessOn: Boolean = false,
) {
    var range by remember { mutableStateOf(HistoryRange.WEEK) }
    var edit by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(editing) }
    // The next alarm and the watch face: two small chips beside the title; a tap opens their page.
    val chips: (@Composable (Boolean) -> Unit)? = if (alarm == null && face == null) null else { compact ->
        alarm?.let { AlarmChip(it, onOpenAlarms, compact) }
        face?.let { FaceChip(it, onOpenFace, compact, onPin = onPinFace, onUnpin = onUnpinFace) }
    }
    // The read named as the health view model names it: one operation in the header, not two.
    val reading = stringResource(if (ui.readingLifeLog) R.string.today_reading_lifelog else R.string.today_reading_steps)
    // The title greets by the time of day (plain "Today" in the small hours), today's date in full under it.
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val greeting = stringResource(when (now.hour) { in 5..11 -> R.string.today_greeting_morning; in 12..17 -> R.string.today_greeting_afternoon; in 18..23 -> R.string.today_greeting_evening; else -> R.string.today })
    val dateLine = today.format(io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale, io.github.excusemi.pulsesquared.i18n.DateText.LONG_WEEKDAY_DAY_MONTH))
        .replaceFirstChar { it.titlecase(locale) }
    val scroll = androidx.compose.foundation.rememberScrollState()
    // All of an arrangement belongs to one watch: with another one on the page the drag, the Undo and its save are gone.
    val drag = androidx.compose.runtime.key(watch) { rememberBoardDrag() }
    val snackbar = remember(watch) { androidx.compose.material3.SnackbarHostState() }
    val scope = androidx.compose.runtime.key(watch) { androidx.compose.runtime.rememberCoroutineScope() }
    // What the last move or hide left, while its Undo is offered; anything else that changes the layout ends the offer.
    var offered by remember(watch) { mutableStateOf<StoredLayout?>(null) }
    val current by androidx.compose.runtime.rememberUpdatedState(layout)
    LaunchedEffect(watch, layout, edit) {
        if (offered != null && (edit || layout != offered)) {
            offered = null
            snackbar.currentSnackbarData?.dismiss()
        }
    }
    val movedText = stringResource(R.string.today_moved)
    val hiddenText = stringResource(R.string.today_card_hidden)
    val undoText = stringResource(R.string.sg_undo)
    /** [next] in place of [layout], with a short Undo that puts back exactly what was there, an older version's layout too. */
    fun change(next: TodayLayout, said: String) {
        val save = onLayout ?: return
        val was = layout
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
    if (edit && onLayout != null) androidx.activity.compose.BackHandler { edit = false }
    SwScreen(greeting, scrollState = scroll, refreshing = ui.refreshing, onRefresh = onRefresh, actions = actions, titleTrailing = chips, readingLabel = reading, subtitle = dateLine) {
        battery?.takeIf { it.chargeNow }
            ?.let { LowBatteryCard(it, onOpenDevice) }
        permissions?.invoke()
        // Once there are values the setup steps come under the hero, so they do not take the top of the screen.
        val firstRunUnderHero = ui.stored && !ui.nothingYet
        if (!firstRunUnderHero) firstRun?.invoke()
        bedNow?.let { io.github.excusemi.pulsesquared.ui.sleep.BedNowLine(it) }
        val problem = TodayModel.problem(ui.backgroundLine, recentWords(), hour24(), readFailed = ui.readFailed)
        // First use: one card that says what to do, the two cards the first sync fills, and nothing that only says "no data".
        // The stored days are still being read: nothing is known yet, so nothing is shown as a value.
        if (!ui.stored) {
            StoredLoadLine(true)
            return@SwScreen
        }
        val first = ui.nothingYet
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
        val usual = remember(ui.hours, today) { HourProfiles.of(ui.hours, today, USUAL_DAYS)?.average }
        val hrGap = TodayModel.hrDayGap(hrMeasurement, ui.slots.filter { it.time.toLocalDate() == today }, now)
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
            (it != TodayCards.TIDE || tide != null) && (it != TodayCards.BREATHING || ui.breathing != null) && (it != TodayCards.READINESS || readinessOn) &&
                TodayCards.MEASUREMENT[it]?.let(cannotGive) != true
        } + pluginsById.keys
        val most: (String) -> Int = { id ->
            when {
                id in TodayCards.FULL_ONLY -> 1
                !TodayCards.isPlugin(id) -> TodayCards.ROW
                pluginsById[id]?.card?.blocks?.any { it is io.github.excusemi.pulsesquared.plugin.api.UiBlock.Chart } == true -> 1
                else -> 2
            }
        }
        val complete = TodayCards.complete(layout, available, most, pluginsOn)
        val rows = TodayCards.visible(complete, available, most)
        if (edit && onLayout != null) {
            TodayEditList(rows.flatten(), TodayCards.hidden(complete, available), { todayCardInfo(it, pluginsById) },
                onShow = { id, on -> onLayout(if (on) TodayCards.show(complete, available, id, most) else TodayCards.hide(complete, id)) },
                onReset = { onLayout(null) }, onDone = { edit = false })
            return@SwScreen
        }
        // The battery is in the top bar of every tab (and a card above while it must be charged): a card of its own only once chosen.
        // Trends only once a day has a value: charts that say "no data" tell nothing.
        val hasDays = ui.days.any { it.steps != null || it.hrRest != null || it.hrMax != null }
        val nowMs = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val source = TodaySource(ui, miles, today, now, nowMs, battery, alarm, readiness, onOpenDetail, onOpenSleep, onOpenBattery, onOpenAlarms, onOpenTimeline, onOpenActivities, onOpenTide, tideNext, onOpenDay)
        val shown = rows.flatten().toSet()
        val upText = stringResource(R.string.today_edit_move_up)
        val downText = stringResource(R.string.today_edit_move_down)
        val besideText = stringResource(R.string.today_move_beside)
        val ownText = stringResource(R.string.today_move_own_row)
        androidx.compose.runtime.key(watch) { TodayBoard(rows, most, scroll, drag,
            small = { id, _ -> if (hasValue(id)) todayValue(id, source) else null },
            big = { id -> BigCard(id, source, hasDays, range, { range = it }, hints, onOpenSetting, usual, hrGap, hrBy, shown, tide, weekInsight, onOpenNight, onOpenWorkout,
                pluginsById[id], onOpenPluginCard) },
            actions = { id ->
                val hide = stringResource(R.string.today_edit_hide, todayCardInfo(id, pluginsById).title)
                listOf(TodayCards.Step.UP to upText, TodayCards.Step.DOWN to downText, TodayCards.Step.BESIDE_PREVIOUS to besideText, TodayCards.Step.OWN_ROW to ownText).mapNotNull { (step, text) ->
                    TodayCards.step(rows, id, step, most)?.let { drop ->
                        androidx.compose.ui.semantics.CustomAccessibilityAction(text) { drag.glide(); change(TodayCards.drop(complete, rows, id, drop, most), movedText); true }
                    }
                } + androidx.compose.ui.semantics.CustomAccessibilityAction(hide) { change(TodayCards.hide(complete, id), hiddenText); true }
            },
            onDrop = if (onLayout == null) null else { id, drop ->
                val next = TodayCards.drop(complete, rows, id, drop, most)
                if (next != complete) change(next, movedText)
            },
            under = if (firstRunUnderHero) firstRun else null) }
        if (onLayout != null) {
            // A quiet row at the end, as the settings rows: the accent badge its one colored mark, so it never outweighs the cards.
            io.github.excusemi.pulsesquared.ui.design.GroupCard(rows = listOf {
                io.github.excusemi.pulsesquared.ui.design.SwListRow(stringResource(R.string.today_edit), Modifier.testTag("today-edit").searchTarget(TODAY_EDIT_KEY),
                    subtitle = stringResource(R.string.today_edit_sub), icon = Icons.Filled.Tune,
                    iconTint = MaterialTheme.colorScheme.primary, onClick = { edit = true })
            })
        }
    }
    io.github.excusemi.pulsesquared.ui.common.SnackbarOverlay(snackbar)
}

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
        val days = remember(ui.days, ui.nights, today, range) { MeasureTrend.of(m, ui.days, ui.nights, today, range.days, io.github.excusemi.pulsesquared.ui.detail.DisplayUnits()).hasValue }
        if (!days) return roomy()
        val v = todayValue(id, s)
        val now = stringResource(if (m.nightly) R.string.today_last_night else R.string.today)
        val below: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            v.value?.let { io.github.excusemi.pulsesquared.ui.design.StatRow(now, "$it ${v.unit}".trim()) }
        }
        if (m == Measure.ENERGY) EnergyTrendCard(ui.days, today, range.days, ui.dayline, below = below) { s.onOpenDetail(m) }
        else MeasureTrendCard(m, ui.days, ui.nights, today, range.days, tag, onOpen = { s.onOpenDetail(m) }, below = below)
    }
    when (id) {
        TodayCards.STEPS -> if (ui.steps != null) StepsHero(ui, reading = ui.refreshing) { s.onOpenDetail(Measure.STEPS) } else roomy()
        TodayCards.HOURS -> StepsCard(ui, s.miles, hints, onOpenSetting, today, reading = ui.refreshing, usual = usual, hero = true)
        TodayCards.DISTANCE -> trend(Measure.DISTANCE, "today-big-distance")
        TodayCards.ENERGY -> trend(Measure.ENERGY, "")
        TodayCards.ACTIVE -> trend(Measure.ACTIVITY, "today-big-active")
        TodayCards.NIGHT -> NightTile(ui, today, s.now, s.readiness, s.onOpenSleep)
        TodayCards.RECOVERY -> {
            val night = s.night
            val load = night?.let { s.readiness(it.date) }
            val v = night?.let { io.github.excusemi.pulsesquared.ui.sleep.VerdictModel.of(io.github.excusemi.pulsesquared.ui.sleep.RecoveryModel.of(it), (load as? io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad.Done)?.result) }
            if (night != null && v != null) io.github.excusemi.pulsesquared.ui.sleep.RecoveryCard(night, isLast = true, readiness = load!!, onOpen = s.onOpenSleep) else roomy()
        }
        TodayCards.CARDIO -> if (io.github.excusemi.pulsesquared.ui.stats.newestCardio(ui.days, today) == null) roomy()
            else io.github.excusemi.pulsesquared.ui.design.SwCard(androidx.compose.ui.Modifier.testTag("today-cardio-card"), onClick = { s.onOpenDetail(Measure.CARDIO) }) {
                SectionLabel(stringResource(R.string.stats_load_title), dot = io.github.excusemi.pulsesquared.theme.Sw.colors.heart, icon = Icons.Filled.MonitorHeart, action = { OpenHint() })
                io.github.excusemi.pulsesquared.ui.stats.CardioLoadRow(ui.days, today)
            }
        TodayCards.HEART -> HeartCard(ui, hints, onOpenSetting, historyLine = true, gap = hrGap, gapBy = hrBy, now = s.now, onOpen = { s.onOpenDetail(Measure.HEART) },
            nowMs = s.nowMs, today = today, reading = ui.readingLifeLog, cardio = TodayCards.CARDIO !in shown, oxygen = TodayCards.OXYGEN !in shown)
        TodayCards.TIMELINE -> TimelineCard(ui.moments, s.miles, s.onOpenTimeline, onOpenNight, onOpenWorkout)
        TodayCards.BREATHING -> BreathingCard(ui.breathing, today, reading = ui.readingLifeLog)
        TodayCards.WORKOUT -> LastWorkoutCard(ui, s.miles, s.onOpenWorkouts)
        TodayCards.TIDE -> tide?.invoke()
        TodayCards.HRV -> if (io.github.excusemi.pulsesquared.ui.sleep.HrvTrend.of(ui.nights, today, range.days) == null) roomy()
            else io.github.excusemi.pulsesquared.ui.sleep.HrvTrendCard(ui.nights, today, range.days, onOpen = s.onOpenSleep)
        TodayCards.BREATHING_RATE -> trend(Measure.NIGHT_BREATHING, "today-big-breathing")
        TodayCards.TRENDS -> if (hasDays) Column(verticalArrangement = Arrangement.spacedBy(io.github.excusemi.pulsesquared.ui.design.Space.gap)) {
            SectionLabel(stringResource(R.string.today_trends), Modifier.testTag("today-trends"), icon = Icons.AutoMirrored.Filled.ShowChart, action = {
                Row { HistoryRange.entries.forEach { r -> LabelAction(r.text(), { onRange(r) }, selected = r == range) } }
            })
            // The page's actions with this card are on its label, not on every chart.
            androidx.compose.runtime.CompositionLocalProvider(io.github.excusemi.pulsesquared.ui.design.LocalCardActions provides null) {
                StepsTrendCard(ui.days, today, range.days) { s.onOpenDetail(Measure.STEPS) }
                HeartTrendCard(ui.days, today, range.days, ui.hrRanges) { s.onOpenDetail(if (it == HeartTrend.CARDIO_LOAD) Measure.CARDIO else Measure.HEART) }
                MeasureTrendCard(Measure.ACTIVITY, ui.days, emptyList(), today, range.days, TrendCardIds.ACTIVITY, onOpen = { s.onOpenDetail(Measure.ACTIVITY) })
                EnergyTrendCard(ui.days, today, range.days, ui.dayline) { s.onOpenDetail(Measure.ENERGY) }
                // Distance: a row to its history, so the trends stay short.
                TrendLinksCard(listOf(Measure.DISTANCE), ui.days, emptyList(), today, range.days, s.onOpenDetail)
            }
        }
        // The table of the period against the one before, shown as it is.
        TodayCards.TABLE -> if (hasDays) MoreSection { TrendsCard(ui.days, today, range.days, s.miles) }
        TodayCards.INSIGHT -> weekInsight()
        else -> if (plugin != null) PluginTodayCard(plugin.card) { onOpenPluginCard(plugin.plugin, plugin.card) } else if (hasValue(id)) roomy()
    }
}

/** The search key of Edit Today. */
const val TODAY_EDIT_KEY = "today/edit"
