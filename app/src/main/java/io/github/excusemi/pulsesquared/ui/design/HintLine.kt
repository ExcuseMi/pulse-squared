package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.foundation.clickable
import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.catalog.Hint
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog

/**
 * An empty value's hint, kept short: one muted line ([label], else "No value yet") and a small "How?" that opens the
 * hint ([Hint]: the steps, a requirement with its setting) in a bottom sheet. Never instructions inline.
 */
@Composable
fun HintLine(label: String?, hint: Hint, onOpenSetting: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            (label?.let { stringResource(R.string.value_missing, it) } ?: stringResource(R.string.no_value_yet)),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        LabelAction(stringResource(R.string.how_question), { open = true })
    }
    if (open) HintSheet(listOf((label ?: stringResource(R.string.this_value)) to hint), onOpenSetting) { open = false }
}

/** The hints in a bottom sheet: per value its title, the hint text and, for a requirement, a link to its setting. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HintSheet(hints: List<Pair<String, Hint>>, onOpenSetting: (String) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(Space.gap)) {
            hints.forEach { (title, hint) ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Text(hint.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    hint.setting?.let { id ->
                        LabelAction(stringResource(R.string.open_setting, SettingsCatalog.find(id)?.let { io.github.excusemi.pulsesquared.ui.catalog.catalogStrings().title(it) } ?: id), { onDismiss(); onOpenSetting(id) })
                    }
                }
            }
        }
    }
}

/**
 * A note kept to one short [text] with a small "Why?" that opens the whole explanation ([more]) in a bottom sheet:
 * a page's top stays for its content, the long text is one tap away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InfoNoteMore(text: String, more: String, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Row(modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(androidx.compose.material.icons.Icons.Outlined.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 8.dp).size(16.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        LabelAction(stringResource(R.string.why_question), { open = true })
    }
    if (open) ModalBottomSheet(onDismissRequest = { open = false }, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Text(more, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(bottom = 24.dp).testTag("info-note-more"))
    }
}
