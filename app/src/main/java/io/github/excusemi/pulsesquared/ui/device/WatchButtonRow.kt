package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PhonelinkRing
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.routine.RoutineRow

/** A routine that starts with the watch button: [does] its steps in words; [works] on and whole. */
data class ButtonRoutine(val id: String, val title: String, val does: String, val on: Boolean, val works: Boolean)

/** What a press of the watch's lower-right button does: its [routines] on the watch shown, and the [plugins] that take it too. */
data class WatchButtonUi(val routines: List<ButtonRoutine> = emptyList(), val plugins: List<String> = emptyList()) {
    /** Everything a press does now, each once; empty: nothing. */
    val now: List<String> get() = (routines.filter { it.works }.map { it.does } + plugins).filter { it.isNotBlank() }.distinct()

    companion object {
        /** From the Routines page's [rows]. Pure. */
        fun of(rows: List<RoutineRow>, catalog: RoutineCatalog, plugins: List<String> = emptyList()): WatchButtonUi = WatchButtonUi(
            rows.filter { it.routine.trigger.key == BuiltinRoutines.BUTTON }.map { row ->
                val r = row.routine
                ButtonRoutine(r.id, row.title, r.steps.map { s -> catalog.step(s.call.key)?.name ?: row.title }.distinct().joinToString(", "), r.on, r.on && !row.health.broken)
            }.sortedBy { !it.on }, plugins)
    }
}

/** Where the Watch button row goes. */
class WatchButtonLinks(
    /** A routine's page. */
    val open: (String) -> Unit = {},
    /** The idea "Find my phone" taken: made off, then its page (the one made from it before, when there is one). */
    val findPhone: () -> Unit = {},
    /** A new routine that starts with the watch button: made off, then its page. */
    val create: () -> Unit = {},
)

const val WATCH_BUTTON_KEY = "device/button"
const val WATCH_BUTTON_FIND_TAG = "device-watch-button-find"
const val WATCH_BUTTON_NEW_TAG = "device-watch-button-new"
fun watchButtonRoutineTag(id: String) = "device-watch-button:$id"

/**
 * "Phone Finder" at the top of the Watch tab: what PHONE FINDER on the watch does now, or that it does nothing yet. A tap opens its
 * routine; with several, or none, a sheet with them, "Find my phone" while there is none, and a new routine.
 */
@Composable
fun WatchButtonRow(ui: WatchButtonUi, links: WatchButtonLinks) {
    var open by rememberSaveable { mutableStateOf(false) }
    val now = ui.now
    GroupCard(rows = listOf {
        SwListRow(stringResource(R.string.rt_t_button), Modifier.testTag(BUTTON_ROW_TAG).searchTarget(WATCH_BUTTON_KEY),
            subtitle = if (now.isEmpty()) stringResource(R.string.device_button_nothing) else stringResource(R.string.device_button_does, now.joinToString(", ")),
            icon = Icons.Filled.TouchApp, opens = true, onClick = { ui.routines.singleOrNull()?.let { links.open(it.id) } ?: run { open = true } })
    })
    if (open) WatchButtonSheet(ui, WatchButtonLinks({ open = false; links.open(it) }, { open = false; links.findPhone() }, { open = false; links.create() })) { open = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WatchButtonSheet(ui: WatchButtonUi, links: WatchButtonLinks, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { WatchButtonChoices(ui, links) }
}

/** The sheet's content. */
@Composable
fun WatchButtonChoices(ui: WatchButtonUi, links: WatchButtonLinks) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(Space.row)) {
        Text(stringResource(R.string.rt_t_button), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.device_button_how), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (ui.routines.isNotEmpty()) GroupCard(rows = ui.routines.map { r ->
            @Composable {
                SwListRow(r.title, Modifier.testTag(watchButtonRoutineTag(r.id)), subtitle = r.does.takeIf { it.isNotBlank() && it != r.title },
                    titleNote = if (r.on) null else stringResource(R.string.off), muted = !r.on, icon = Icons.Filled.TouchApp, opens = true, onClick = { links.open(r.id) })
            }
        })
        GroupCard(rows = buildList<@Composable () -> Unit> {
            if (ui.routines.isEmpty()) add {
                SwListRow(stringResource(R.string.find_phone), Modifier.testTag(WATCH_BUTTON_FIND_TAG), subtitle = stringResource(R.string.rt_sg_find_phone_about),
                    icon = Icons.Filled.PhonelinkRing, opens = true, onClick = links.findPhone)
            }
            add {
                SwListRow(stringResource(R.string.rp_new), Modifier.testTag(WATCH_BUTTON_NEW_TAG), subtitle = stringResource(R.string.device_button_new_sub),
                    icon = Icons.Filled.Add, opens = true, onClick = links.create)
            }
        })
    }
}
