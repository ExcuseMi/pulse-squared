package io.github.excusemi.pulsesquared.ui.routines

import io.github.excusemi.pulsesquared.search.searchTarget
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BeachAccess
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.providers.core.SlotKind
import io.github.excusemi.pulsesquared.ui.device.AutoKind
import io.github.excusemi.pulsesquared.ui.device.AutoRow
import io.github.excusemi.pulsesquared.ui.device.AutomaticRows
import io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities
import io.github.excusemi.pulsesquared.ui.common.LocalWatchFeatureManager
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.devices.WatchPicture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Where each Routines row goes. */
class RoutinesLinks(
    /** The watch list: the watch choice at the top. */
    val watches: () -> Unit = {},
    /** A feature the app changes by itself (the automatic face, the step reminder): its setting's page. */
    val auto: (AutoKind) -> Unit = {},
    /** The routines (When this happens, do that): their pages, Sent to the watch, a new one. */
    val rows: io.github.excusemi.pulsesquared.ui.routine.RoutineRowLinks = io.github.excusemi.pulsesquared.ui.routine.RoutineRowLinks(),
    /** The wake-up alarms' page. */
    val alarms: () -> Unit = {},
    /** Weekends and holidays: the holiday line. */
    val freeDays: () -> Unit = {},
)

/** What the Routines tab shows for the watch chosen at its top. */
data class RoutinesUi(
    /** The watch's model as the app shows it, and its key (its picture). */
    val model: String = "",
    val watchKey: String = "",
    val watchName: String = "",
    val counts: RoutinesCounts = RoutinesCounts(),
    /** The "Changing by itself" rows of the watch; those that are on are listed under the routines. */
    val changing: List<AutoRow> = emptyList(),
    val places: List<Place> = emptyList(),
    /** The quiet night holds on this watch: routines run, their sleep-hours settings wait ([io.github.excusemi.pulsesquared.utils.QuietNight]). */
    val pausedForNight: Boolean = false,
    /** The watches paired: the watch choice shows only with more than one. */
    val watches: Int = 1,
    /** The next wake-up of the wake-up alarms; null: none planned. */
    val nextAlarm: java.time.ZonedDateTime? = null,
    /** The holiday while it is on: one line says so, it changes what routines and alarms do. */
    val holiday: io.github.excusemi.pulsesquared.notifications.Holiday? = null,
)

const val ROUTINES_TAG = "routines"
const val ROUTINES_MINE_TAG = "routines-mine"
const val ROUTINES_WATCH_TAG = "routines-watch"
const val ROUTINES_PAUSED_TAG = "routines-paused-night"
const val ROUTINES_ALARMS_TAG = "routines-alarms"
const val HOLIDAY_LINE_TAG = "holiday-line"

/**
 * The Routines tab: the routines and the ideas only, everything of it for the watch that is open (the choice at the
 * top). Notifications and Alert patterns are on the Watch tab; Places, Connections and Plugins in App settings.
 */
@Composable
fun RoutinesScreen(
    links: RoutinesLinks,
    listLinks: io.github.excusemi.pulsesquared.providers.ui.RoutineListLinks,
    actions: @Composable RowScope.() -> Unit,
    list: io.github.excusemi.pulsesquared.providers.ui.WhileListViewModel = hiltViewModel(),
    rowsVm: io.github.excusemi.pulsesquared.ui.routine.RoutineRowsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val features = LocalWatchFeatureManager.current
    val opened by io.github.excusemi.pulsesquared.session.OpenedWatch.address.collectAsState()
    val key = remember(opened) { io.github.excusemi.pulsesquared.session.ScreenWatch.key() }
    val name = remember(opened) { io.github.excusemi.pulsesquared.session.ScreenWatch.name() }
    val picks by io.github.excusemi.pulsesquared.watch.WatchModelAndroid.changes.collectAsState()
    val model = remember(key, name, picks) { runCatching { io.github.excusemi.pulsesquared.watch.WatchModelAndroid.of(context, key, name).name }.getOrDefault("") }
    // Only watches the app works with: a refused model still paired is no choice.
    val watches = remember(opened) { io.github.excusemi.pulsesquared.watch.WatchSupport.usableCount(context) }
    // The counts and the live lines, read again each minute (the runners decide in the background).
    val nextAlarm by produceState<java.time.ZonedDateTime?>(null, key) {
        while (true) {
            value = withContext(Dispatchers.IO) { io.github.excusemi.pulsesquared.ui.alarms.nextAll(context).values.minOrNull() }
            delay(60_000)
        }
    }
    val read by produceState(Triple(RoutinesCounts(), emptyList<AutoRow>(), emptyList<Place>()), key, name) {
        while (true) {
            value = withContext(Dispatchers.IO) {
                Triple(
                    RoutinesCounts.load(context, key, name),
                    runCatching { AutomaticRows.load(context, key, watchCapabilities(features)) }.getOrDefault(emptyList()),
                    runCatching { io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.of(context).all() }.getOrDefault(emptyList()),
                )
            }
            delay(60_000)
        }
    }
    fun holidayNow() = runCatching { io.github.excusemi.pulsesquared.watch.AppStores.holiday(context).active(java.time.LocalDate.now()) }.getOrNull()
    var holiday by remember { mutableStateOf(holidayNow()) }
    // The routines and the holiday: read again on the way back from their pages, and each minute (what holds now).
    androidx.lifecycle.compose.LifecycleResumeEffect(key) { holiday = holidayNow(); list.refresh(); rowsVm.refresh(); onPauseOrDispose { } }
    androidx.compose.runtime.LaunchedEffect(key) { while (true) { delay(60_000); holiday = holidayNow(); list.refresh(); rowsVm.refresh() } }
    val routines by list.ui.collectAsState()
    val rows by rowsVm.ui.collectAsState()
    val rowLinks = io.github.excusemi.pulsesquared.ui.routine.RoutineRowLinks(
        open = links.rows.open, sent = links.rows.sent,
        create = { k -> rowsVm.create(k, links.rows.open) },
        take = { s -> rowsVm.take(s, links.rows.open) },
        createWhile = { sets -> rowsVm.createWhile(sets, listLinks.openWhile) },
        openWhile = listLinks.openWhile,
        addPlugin = links.rows.addPlugin,
    )
    // Read again each minute: the quiet night ends with the night's read.
    val paused by produceState(false, key) {
        while (true) {
            value = withContext(Dispatchers.IO) { io.github.excusemi.pulsesquared.utils.QuietNight.routinesPaused(key) }
            delay(60_000)
        }
    }
    var explain by remember { mutableStateOf(!io.github.excusemi.pulsesquared.ui.routine.RoutineExplain.closed(context)) }
    RoutinesContent(
        RoutinesUi(model, key, name, read.first, read.second, read.third, paused, watches, nextAlarm, holiday),
        links, actions,
        list = routines,
        listLinks = io.github.excusemi.pulsesquared.providers.ui.RoutineListLinks(openWhile = listLinks.openWhile, whileOn = list::whileOn),
        rows = rows.second, env = rows.first, rowLinks = rowLinks,
        explain = explain, onCloseExplain = { io.github.excusemi.pulsesquared.ui.routine.RoutineExplain.close(context); explain = false },
    )
}

@Composable
fun RoutinesContent(
    ui: RoutinesUi,
    links: RoutinesLinks = RoutinesLinks(),
    actions: @Composable RowScope.() -> Unit = {},
    /** The routines of the watch, listed first. */
    list: io.github.excusemi.pulsesquared.providers.ui.WhileListUi = io.github.excusemi.pulsesquared.providers.ui.WhileListUi(),
    listLinks: io.github.excusemi.pulsesquared.providers.ui.RoutineListLinks = io.github.excusemi.pulsesquared.providers.ui.RoutineListLinks(),
    /** The routines (When this happens, do that) of the watch, by group. */
    rows: List<io.github.excusemi.pulsesquared.ui.routine.RoutineRow> = emptyList(),
    env: io.github.excusemi.pulsesquared.ui.routine.RoutinePageEnv? = null,
    rowLinks: io.github.excusemi.pulsesquared.ui.routine.RoutineRowLinks = links.rows,
    /** The card "What is a routine?" on top, until [onCloseExplain]. */
    explain: Boolean = false,
    onCloseExplain: () -> Unit = {},
) {
    SwScreen(stringResource(R.string.rt_title), actions = { io.github.excusemi.pulsesquared.ui.routine.RoutineExplainAction(); actions() }, modifier = Modifier.testTag(ROUTINES_TAG)) {
        val none = env != null && rows.isEmpty() && list.whiles.isEmpty()
        if (explain) io.github.excusemi.pulsesquared.ui.routine.RoutineExplainCard(start = none, onCloseExplain)
        // The watch choice, as on the Watch tab, only where there is a choice: what follows is for this watch.
        if (ui.watches > 1) GroupCard(rows = listOf(
            {
                SwListRow(ui.model.ifBlank { io.github.excusemi.pulsesquared.watch.WatchModels.familyName(ui.watchName) }.ifBlank { stringResource(R.string.device_watch) },
                    subtitle = stringResource(R.string.rt_for_this_watch), modifier = Modifier.testTag(ROUTINES_WATCH_TAG),
                    leading = { WatchPicture(ui.watchKey, ui.watchName, size = 40.dp) })
            },
            { SwListRow(stringResource(R.string.device_switch_watch), icon = Icons.Filled.SwapHoriz, opens = true, onClick = links.watches) },
        ))
        ui.holiday?.let { h ->
            GroupCard(rows = listOf { SwListRow(io.github.excusemi.pulsesquared.ui.settings.holidayLine(h), icon = Icons.Filled.BeachAccess, opens = true,
                onClick = links.freeDays, modifier = Modifier.testTag(HOLIDAY_LINE_TAG)) })
        }
        if (ui.pausedForNight) io.github.excusemi.pulsesquared.ui.design.InfoNoteMore(stringResource(R.string.rt_paused_night_short), stringResource(R.string.rt_paused_night), Modifier.testTag(ROUTINES_PAUSED_TAG))
        // The routines by group, then the second kind: watch settings kept a certain way, each with its switch.
        androidx.compose.foundation.layout.Column(Modifier.testTag(ROUTINES_MINE_TAG).searchTarget("routines/mine"),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(io.github.excusemi.pulsesquared.ui.design.Space.gap)) {
            // The wake-up alarms have a page of their own; a tile beside Sent to the watch, so every routine-like thing is in one place.
            io.github.excusemi.pulsesquared.ui.routine.RoutineRowsSection(rows, env, rowLinks, startNote = !explain && none, more = listOf(
                io.github.excusemi.pulsesquared.ui.design.ActionTile(stringResource(R.string.wakealarm_title), Icons.Filled.Alarm, links.alarms,
                    subtitle = ui.nextAlarm?.let { io.github.excusemi.pulsesquared.ui.alarms.nextLine(it) } ?: stringResource(R.string.rp_wake_sub),
                    modifier = Modifier.testTag(ROUTINES_ALARMS_TAG))))
        }
        if (list.whiles.isNotEmpty()) io.github.excusemi.pulsesquared.ui.design.SectionLabel(stringResource(R.string.rp_settings_kind))
        io.github.excusemi.pulsesquared.providers.ui.RoutineList(list.copy(places = list.places.ifEmpty { ui.places }), listLinks)
        // A feature a routine of the list sets has no card of its own: the routine's row says what it sets now.
        val auto = ChangingNow.active(ui.changing).filter { r -> list.whiles.none { it.routine.on && r.kind.setting in it.routine.sets } }
        if (auto.isNotEmpty()) io.github.excusemi.pulsesquared.ui.device.AutomaticRowsCard(auto, ui.places, links.auto)
    }
}

/** "3 on", or "Nothing on yet". */
@Composable
internal fun onLine(n: Int): String = if (n == 0) stringResource(R.string.rt_nothing_on) else pluralStringResource(R.plurals.rt_on, n, n)

/** "Watch face, tide ports, world cities": what the app or a plugin fills on this watch. */
@Composable
internal fun slotsLine(kinds: List<SlotKind>): String = kinds.mapIndexed { i, kind ->
    val first = i == 0
    stringResource(when (kind) {
        SlotKind.FACE -> if (first) R.string.content_slot_face else R.string.rt_slot_face_mid
        SlotKind.CUSTOM_ITEM -> if (first) R.string.content_slot_custom_item else R.string.rt_slot_custom_item_mid
        SlotKind.TIDE_PORT -> if (first) R.string.rt_slot_tide else R.string.rt_slot_tide_mid
        SlotKind.WORLD_CITY -> if (first) R.string.rt_slot_cities else R.string.rt_slot_cities_mid
        SlotKind.ALARM -> if (first) R.string.rt_slot_alarms else R.string.rt_slot_alarms_mid
        SlotKind.WATCH_REMINDER -> if (first) R.string.rt_slot_reminders else R.string.rt_slot_reminders_mid
    })
}.joinToString(", ")
