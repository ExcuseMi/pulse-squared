package io.github.excusemi.pulsesquared.ui.routines

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoMode
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.routines.HandKeep
import io.github.excusemi.pulsesquared.routines.WhileRunner
import io.github.excusemi.pulsesquared.session.ScreenWatch
import io.github.excusemi.pulsesquared.ui.catalog.SetBy
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

const val HAND_ASK_TAG = "hand-change-ask"

/**
 * A change by hand of settings a routine keeps. [by] null: no routine keeps them (or it was turned off here). [line]:
 * the row's line ("By routine Watch light", or "Yours until tomorrow" while kept). [change] runs a change: the first
 * time per setting and routine it asks "Keep until tomorrow" or "Turn the routine off"; after "Keep" it keeps each
 * later change until tomorrow without asking.
 */
class HandChange(val by: SetBy?, val line: String?, val change: (() -> Unit) -> Unit)

@Composable
fun rememberHandChange(owner: SetBy?, ids: List<String>): HandChange {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var offed by remember(owner?.id) { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val by = owner?.takeIf { !offed }
    val watch = remember { ScreenWatch.key() }
    val kept = remember(by?.id, tick) { by != null && ids.any { HandKeep.kept(context, watch, it) } }
    val agreed = remember(by?.id, tick) { by != null && ids.all { HandKeep.agreed(context, watch, by.id, it) } }
    val keep: (SetBy) -> Unit = { b ->
        val r = runCatching { WhileRunner.store(context).all(watch).firstOrNull { it.id == b.id } }.getOrNull()
        HandKeep.keep(context, watch, b.id, r?.let { WhileRunner.label(it, watch) } ?: "Routine ${b.id}", ids)
        tick += 1
    }
    val go = pending
    if (go != null && by != null) {
        val b = by
        SwDialog(stringResource(R.string.wr_hand_title, b.name), onDismiss = { pending = null },
            confirm = stringResource(R.string.wr_hand_keep), onConfirm = { pending = null; keep(b); go() },
            dismiss = stringResource(R.string.wr_hand_off), onDismissButton = {
                pending = null
                offed = true
                scope.launch(Dispatchers.IO) {
                    runCatching { WhileRunner.store(context).all(watch).firstOrNull { it.id == b.id }?.let { WhileRoutines.switched(context, watch, it, false) } }
                }
                go()
            },
            body = { Text(stringResource(R.string.wr_hand_body), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(HAND_ASK_TAG)) })
    }
    val line = by?.let { stringResource(if (kept) R.string.wr_set_by_kept else R.string.wr_set_by, it.name) }
    return HandChange(by, line) { change ->
        when {
            by == null -> change()
            agreed -> { keep(by); change() }
            else -> { pending = change }
        }
    }
}

/** The routine's button on a row it keeps: opens the routine. */
@Composable
fun OpenRoutineButton(by: SetBy, open: (String) -> Unit) {
    IconButton(onClick = { open(by.id) }, modifier = Modifier.testTag("open-routine:" + by.id)) {
        Icon(Icons.Filled.AutoMode, contentDescription = stringResource(R.string.wr_routine_button), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
