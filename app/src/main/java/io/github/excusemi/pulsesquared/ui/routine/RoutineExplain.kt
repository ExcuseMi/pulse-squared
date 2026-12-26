package io.github.excusemi.pulsesquared.ui.routine

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.utils.LocalDataStorage

const val ROUTINE_EXPLAIN_TAG = "routine-explain"
const val ROUTINE_EXPLAIN_CLOSE_TAG = "routine-explain-close"
const val ROUTINE_EXPLAIN_HELP_TAG = "routine-explain-help"
const val ROUTINE_EXPLAIN_DIALOG_TAG = "routine-explain-dialog"

/** Whether the card "What is a routine?" was closed: then it never comes back by itself. A setting of the app, in its backup. */
object RoutineExplain {
    const val KEY = "routine_explain_closed"

    fun closed(c: android.content.Context): Boolean = LocalDataStorage.get(c, KEY) != null
    fun close(c: android.content.Context) = LocalDataStorage.put(c, KEY, "true")
}

/** "What is a routine?" in short, at the top of the Routines tab until its cross is tapped; [start]: with how to begin, while there is no routine. */
@Composable
fun RoutineExplainCard(start: Boolean, onClose: () -> Unit) {
    SwCard(Modifier.testTag(ROUTINE_EXPLAIN_TAG), padding = 0.dp) {
        Row(Modifier.padding(start = Space.inner), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.rp_explain_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = onClose, modifier = Modifier.testTag(ROUTINE_EXPLAIN_CLOSE_TAG).size(48.dp)) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.today_close), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Column(Modifier.padding(horizontal = Space.inner).padding(bottom = Space.inner), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.rp_explain_text) + " " + stringResource(R.string.rp_explain_example), style = MaterialTheme.typography.bodyMedium)
            if (start) Text(stringResource(R.string.rp_explain_start), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The question mark in the Routines tab's top bar: the explanation with a routine's three parts, at any time. */
@Composable
fun RoutineExplainAction() {
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = Modifier.testTag(ROUTINE_EXPLAIN_HELP_TAG)) {
        Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = stringResource(R.string.rp_explain_title))
    }
    if (open) SwDialog(stringResource(R.string.rp_explain_title), { open = false }, confirm = stringResource(R.string.ok), onConfirm = { open = false }) {
        Column(Modifier.testTag(ROUTINE_EXPLAIN_DIALOG_TAG), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.rp_explain_text), style = MaterialTheme.typography.bodyMedium)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Part(R.string.rp_section_when, R.string.rp_explain_when)
                Part(R.string.rp_section_if, R.string.rp_explain_if)
                Part(R.string.rp_section_then, R.string.rp_explain_then)
            }
            Text(stringResource(R.string.rp_explain_example), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Part(name: Int, what: Int) {
    Text(androidx.compose.ui.text.buildAnnotatedString {
        pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
        append(stringResource(name) + ": ")
        pop()
        append(stringResource(what))
    }, style = MaterialTheme.typography.bodyMedium)
}
