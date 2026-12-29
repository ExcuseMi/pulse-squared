package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ErrorOutline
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.routine.RoutineRow

/**
 * A routine on one start: [does] its steps in words; [works] on and whole; [shows]: something of it ends on the watch;
 * [unfinished]: a value or a step is still to be filled in; [name]: its own, else its start's.
 */
data class StartRoutine(val id: String, val title: String, val does: String, val on: Boolean, val works: Boolean, val shows: Boolean = false,
    val unfinished: Boolean = false, val name: String = title) {
    companion object {
        /** The routines on the trigger [key] of the Routines page's [rows], the ones off last. Pure. */
        fun of(rows: List<RoutineRow>, key: String, catalog: RoutineCatalog): List<StartRoutine> = rows.filter { it.routine.trigger.key == key }.map { row ->
            val r = row.routine
            val steps = r.steps.mapNotNull { s -> catalog.step(s.call.key)?.on(key) }
            StartRoutine(r.id, row.title, r.steps.map { s -> catalog.step(s.call.key)?.on(key)?.name ?: row.title }.distinct().joinToString(", "),
                r.on, r.on && !row.health.broken, steps.any { it.watch }, row.health.unfinished,
                r.name?.takeIf { it.isNotBlank() } ?: catalog.trigger(key)?.name ?: row.title)
        }.sortedBy { !it.on }
    }
}

/** Why routines of a start do nothing, by name: those not finished yet, on or off, and those on that do not work; empty: none. */
@Composable
fun startProblems(routines: List<StartRoutine>): List<String> {
    val (unfinished, rest) = routines.partition { it.unfinished }
    val broken = rest.filter { it.on && !it.works }
    return listOfNotNull(
        unfinished.takeIf { it.isNotEmpty() }?.let { l -> stringResource(R.string.device_start_unfinished, l.map { it.name }.distinct().joinToString(", ")) },
        broken.takeIf { it.isNotEmpty() }?.let { l -> stringResource(R.string.device_start_broken, l.map { it.name }.distinct().joinToString(", ")) })
}

/** Where a start's row goes. */
class StartLinks(
    /** A routine's page. */
    val open: (String) -> Unit = {},
    /** Its ready idea taken: made off, then its page (the one made from it before, when there is one). */
    val idea: () -> Unit = {},
    /** A new routine on this start: made off, then its page. */
    val create: () -> Unit = {},
)

/** The texts and marks of one start: its [title], [icon] and search [key], [how] it works, its ready idea, [newSub] under New routine, and its [tag] ("-find", "-new" and ":<id>" in its sheet). */
class StartKind(val title: Int, val icon: ImageVector, val key: String, val tag: String, val how: Int, val ideaTitle: Int, val ideaAbout: Int, val ideaIcon: ImageVector, val newSub: Int)

/**
 * A start as a fixed row of the Watch tab (Phone Finder, App notifications, Phone calls), there also with no routine on it: [line]
 * says what is so now, [warn] that Android holds it back. A tap opens its routine; with several, or none, a sheet with
 * them, the ready idea while there is none, and a new routine.
 */
@Composable
fun StartRow(kind: StartKind, routines: List<StartRoutine>, line: String, links: StartLinks, warn: Boolean = false) {
    var open by rememberSaveable(kind.key) { mutableStateOf(false) }
    SwListRow(stringResource(kind.title), Modifier.testTag(kind.tag).searchTarget(kind.key), subtitle = line, subtitleLines = 3,
        icon = if (warn) Icons.Filled.ErrorOutline else kind.icon,
        iconTint = if (warn) Sw.colors.signal else MaterialTheme.colorScheme.primary,
        opens = true, onClick = { routines.singleOrNull()?.let { links.open(it.id) } ?: run { open = true } })
    if (open) StartSheet(kind, routines, StartLinks({ open = false; links.open(it) }, { open = false; links.idea() }, { open = false; links.create() })) { open = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StartSheet(kind: StartKind, routines: List<StartRoutine>, links: StartLinks, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { StartChoices(kind, routines, links) }
}

/** The sheet's content. */
@Composable
fun StartChoices(kind: StartKind, routines: List<StartRoutine>, links: StartLinks) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(Space.row)) {
        Text(stringResource(kind.title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(kind.how), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (routines.isNotEmpty()) GroupCard(rows = routines.map { r ->
            @Composable {
                SwListRow(r.title, Modifier.testTag("${kind.tag}:${r.id}"), subtitle = if (r.unfinished) stringResource(R.string.rp_unfinished) else r.does.takeIf { it.isNotBlank() && it != r.title },
                    titleNote = if (r.on) null else stringResource(R.string.off), muted = !r.on, icon = kind.icon, opens = true, onClick = { links.open(r.id) })
            }
        })
        GroupCard(rows = buildList<@Composable () -> Unit> {
            if (routines.isEmpty()) add {
                SwListRow(stringResource(kind.ideaTitle), Modifier.testTag(kind.tag + "-find"), subtitle = stringResource(kind.ideaAbout),
                    icon = kind.ideaIcon, opens = true, onClick = links.idea)
            }
            add {
                SwListRow(stringResource(R.string.rp_new), Modifier.testTag(kind.tag + "-new"), subtitle = stringResource(kind.newSub),
                    icon = Icons.Filled.Add, opens = true, onClick = links.create)
            }
        })
    }
}
