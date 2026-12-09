package io.github.excusemi.pulsesquared.ui.routines

import io.github.excusemi.pulsesquared.search.searchTarget
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
    /** A feature the app changes by itself (the automatic face, the heart rate sensor): its setting's page. */
    val auto: (AutoKind) -> Unit = {},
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
    /** The watch has the phone-finder button (it counts as a routine of its own). */
    val button: Boolean = false,
    /** Routines are paused for the night on this watch ([io.github.excusemi.pulsesquared.utils.QuietNight]). */
    val pausedForNight: Boolean = false,
    /** The watches paired: the watch choice shows only with more than one. */
    val watches: Int = 1,
) {
    /** Little set up yet (the button not counted): the ready-made routines near the top, else as Ideas further down. */
    val fresh: Boolean get() = io.github.excusemi.pulsesquared.suggestions.Suggestions.fresh(counts.notificationsOn + counts.routinesOn - (if (button) 1 else 0))
}

const val ROUTINES_TAG = "routines"
const val ROUTINES_MINE_TAG = "routines-mine"
const val ROUTINES_WATCH_TAG = "routines-watch"
const val ROUTINES_PAUSED_TAG = "routines-paused-night"

/**
 * The Routines tab: the routines and the ideas only, everything of it for the watch that is open (the choice at the
 * top). Notifications and Alert patterns are on the Watch tab; Places, Connections and Plugins in App settings.
 */
@Composable
fun RoutinesScreen(
    links: RoutinesLinks,
    listLinks: io.github.excusemi.pulsesquared.providers.ui.RoutineListLinks,
    actions: @Composable RowScope.() -> Unit,
    /** The watch button's line (null: this watch has no such button). */
    button: String?,
    /** The ready-made routines to switch on with one tap, given whether little is set up yet; null: none. */
    suggestions: (@Composable (fresh: Boolean) -> Unit)? = null,
    list: io.github.excusemi.pulsesquared.providers.ui.BindingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val features = LocalWatchFeatureManager.current
    val opened by io.github.excusemi.pulsesquared.session.OpenedWatch.address.collectAsState()
    val key = remember(opened) { io.github.excusemi.pulsesquared.session.ScreenWatch.key() }
    val name = remember(opened) { io.github.excusemi.pulsesquared.session.ScreenWatch.name() }
    val picks by io.github.excusemi.pulsesquared.watch.WatchModelAndroid.changes.collectAsState()
    val model = remember(key, name, picks) { runCatching { io.github.excusemi.pulsesquared.watch.WatchModelAndroid.of(context, key, name).name }.getOrDefault("") }
    val hasButton = remember(name) { io.github.excusemi.pulsesquared.watchbutton.WatchButton.hasButton(name) }
    // Only watches the app works with: a refused model still paired is no choice.
    val watches = remember(opened) { io.github.excusemi.pulsesquared.watch.WatchSupport.usableCount(context) }
    // The counts and the live lines, read again each minute (the runners decide in the background).
    val read by produceState(Triple(RoutinesCounts(), emptyList<AutoRow>(), emptyList<Place>()), key, name) {
        while (true) {
            value = withContext(Dispatchers.IO) {
                Triple(
                    RoutinesCounts.load(context, key, name, hasButton),
                    runCatching { AutomaticRows.load(context, key, watchCapabilities(features)) }.getOrDefault(emptyList()),
                    runCatching { io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.of(context).all() }.getOrDefault(emptyList()),
                )
            }
            delay(60_000)
        }
    }
    // The routines: read again on the way back from a routine's page, and each minute (what holds now).
    androidx.lifecycle.compose.LifecycleResumeEffect(button, key) { list.refresh(button); onPauseOrDispose { } }
    androidx.compose.runtime.LaunchedEffect(button, key) { while (true) { delay(60_000); list.refresh(button) } }
    // A ready-made routine turned on or undone above the list: the list shows it at once.
    val ideas by hiltViewModel<SuggestionsViewModel>().ui.collectAsState()
    androidx.compose.runtime.LaunchedEffect(ideas.made) { list.refresh(button) }
    val routines by list.ui.collectAsState()
    // Read again each minute: the quiet night ends with the night's read.
    val paused by produceState(false, key) {
        while (true) {
            value = withContext(Dispatchers.IO) { io.github.excusemi.pulsesquared.utils.QuietNight.routinesPaused(key) }
            delay(60_000)
        }
    }
    RoutinesContent(
        RoutinesUi(model, key, name, read.first, read.second, read.third, hasButton, paused, watches),
        links, actions, suggestions,
        list = routines,
        listLinks = io.github.excusemi.pulsesquared.providers.ui.RoutineListLinks(
            button = listLinks.button, open = listLinks.open, openWhile = listLinks.openWhile, newRoutine = listLinks.newRoutine,
            whileOn = list::whileOn, bindingOn = list::bindingOn,
        ),
    )
}

@Composable
fun RoutinesContent(
    ui: RoutinesUi,
    links: RoutinesLinks = RoutinesLinks(),
    actions: @Composable RowScope.() -> Unit = {},
    suggestions: (@Composable (fresh: Boolean) -> Unit)? = null,
    /** The routines of the watch, listed first. */
    list: io.github.excusemi.pulsesquared.providers.ui.BindingsUi = io.github.excusemi.pulsesquared.providers.ui.BindingsUi(),
    listLinks: io.github.excusemi.pulsesquared.providers.ui.RoutineListLinks = io.github.excusemi.pulsesquared.providers.ui.RoutineListLinks(),
) {
    SwScreen(stringResource(R.string.rt_title), actions = actions, modifier = Modifier.testTag(ROUTINES_TAG)) {
        // The watch choice, as on the Watch tab, only where there is a choice: what follows is for this watch.
        if (ui.watches > 1) GroupCard(rows = listOf(
            {
                SwListRow(ui.model.ifBlank { io.github.excusemi.pulsesquared.watch.WatchModels.familyName(ui.watchName) }.ifBlank { stringResource(R.string.device_watch) },
                    subtitle = stringResource(R.string.rt_for_this_watch), modifier = Modifier.testTag(ROUTINES_WATCH_TAG),
                    leading = { WatchPicture(ui.watchKey, ui.watchName, size = 40.dp) })
            },
            { SwListRow(stringResource(R.string.device_switch_watch), icon = Icons.Filled.SwapHoriz, onClick = links.watches) },
        ))
        if (ui.pausedForNight) InfoNote(stringResource(R.string.rt_paused_night), modifier = Modifier.testTag(ROUTINES_PAUSED_TAG))
        // Little set up yet: the ready-made routines first (all of them are on the New routine page).
        val fresh = ui.fresh
        if (fresh) suggestions?.invoke(true)
        // The routines themselves, each with its switch and what it does now; what the app changes by itself under them.
        io.github.excusemi.pulsesquared.providers.ui.RoutineList(list.copy(places = list.places.ifEmpty { ui.places }), listLinks,
            Modifier.testTag(ROUTINES_MINE_TAG).searchTarget("routines/mine"))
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
