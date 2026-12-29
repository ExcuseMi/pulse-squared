package io.github.excusemi.pulsesquared.providers.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun whileRowTag(id: String) = "while:$id"

/** Where the routine list's rows go; the switches change a routine without opening it. */
class RoutineListLinks(
    val openWhile: (String) -> Unit = {},
    /** A While routine's switch on its row: (id, on). */
    val whileOn: (String, Boolean) -> Unit = { _, _ -> },
)

/**
 * A While routine on the list: the routine (its line is made from it), whether a case of it is met now, and what it
 * keeps now ([now] null: it keeps nothing, being off, not worn or another routine's setting).
 */
data class WhileRow(val routine: io.github.excusemi.pulsesquared.routines.WhileRoutine, val met: Boolean = false,
    val now: io.github.excusemi.pulsesquared.conditions.Pick<Map<String, String>>? = null,
    /** Off, and it can't be turned on: a setting of it and the name of the routine that keeps that one. */
    val clash: Pair<String, String>? = null)

/** The While routines of the watch shown, and the places so their summaries name them. */
data class WhileListUi(
    val whiles: List<WhileRow> = emptyList(),
    val places: List<io.github.excusemi.pulsesquared.phoneevents.Place> = emptyList(),
)

/**
 * The While routines of the watch on the Routines tab: one row each with its switch and one line (what a routine that
 * is on keeps now; one that is off only "Off" after its name). Nothing while there are none.
 */
@Composable
fun RoutineList(ui: WhileListUi, links: RoutineListLinks, modifier: Modifier = Modifier) {
    if (ui.whiles.isEmpty()) return
    val res = androidx.compose.ui.platform.LocalContext.current.resources
    GroupCard(modifier, rows = ui.whiles.map { w ->
        @Composable {
            val line = when {
                !w.routine.on -> w.clash?.let { (s, other) -> stringResource(R.string.wr_clash_row, other,
                    io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find(s)?.let(io.github.excusemi.pulsesquared.ui.catalog.catalogStrings()::title) ?: s) }
                w.now != null -> io.github.excusemi.pulsesquared.ui.routines.nowText(w.routine, w.now, ui.places)
                else -> stringResource(R.string.wr_now_nothing)
            }
            SwListRow(io.github.excusemi.pulsesquared.routines.RoutineNames.shown(w.routine, res), subtitle = line, subtitleLines = 3, opens = true, onClick = { links.openWhile(w.routine.id) },
                modifier = Modifier.testTag(whileRowTag(w.routine.id)).searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.whileRoutine(w.routine.id)),
                icon = io.github.excusemi.pulsesquared.ui.routines.whileIcon(w.routine), titleNote = offNote(w.routine.on), muted = !w.routine.on,
                trailing = { RoutineSwitchToggle(w.routine.id, w.routine.on) { links.whileOn(w.routine.id, it) } })
        }
    })
}

@HiltViewModel
class WhileListViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _ui = MutableStateFlow(WhileListUi())
    val ui: StateFlow<WhileListUi> = _ui

    /** A While routine's switch on its row: shown at once, kept, then the list read again (a clash keeps it off). */
    fun whileOn(id: String, on: Boolean) {
        _ui.value = _ui.value.let { u -> u.copy(whiles = u.whiles.map { if (it.routine.id == id) it.copy(routine = it.routine.copy(on = on)) else it }) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val watch = io.github.excusemi.pulsesquared.session.ScreenWatch.key()
                io.github.excusemi.pulsesquared.routines.WhileRunner.store(context).get(watch, id)?.let {
                    io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.switched(context, watch, it, on)
                }
            }
            refresh()
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _ui.value = withContext(Dispatchers.IO) { runCatching { read(context) }.getOrDefault(_ui.value) }
        }
    }

    companion object {
        fun read(context: Context): WhileListUi {
            val watch = io.github.excusemi.pulsesquared.session.ScreenWatch.key()
            val whiles = io.github.excusemi.pulsesquared.routines.WhileRunner.store(context).all(watch)
            val caps = runCatching { io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities(context.appEntry().features()) }.getOrDefault(emptySet())
            return WhileListUi(
                whiles.map { r -> io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.now(context, watch, r, whiles, caps).let { p -> WhileRow(r, p != null && !p.otherwise, p,
                    io.github.excusemi.pulsesquared.routines.WhileRules.clash(r, whiles)?.takeIf { !r.on }?.let { (s, o) -> s to io.github.excusemi.pulsesquared.routines.RoutineNames.shown(o, context.resources) }) } },
                runCatching { io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.of(context).all() }.getOrDefault(emptyList()),
            )
        }
    }
}

/** A routine's switch on its row of the list (the row itself opens the routine). */
@Composable
fun RoutineSwitchToggle(id: String, on: Boolean, onChange: (Boolean) -> Unit) =
    androidx.compose.material3.Switch(checked = on, onCheckedChange = onChange, modifier = Modifier.testTag(routineSwitchTag(id)))

fun routineSwitchTag(id: String) = "routine-switch:$id"

/** The quiet word after a routine's name while it is off; none while it is on. */
@Composable
fun offNote(on: Boolean): String? = if (on) null else stringResource(R.string.off)
