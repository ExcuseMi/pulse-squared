package io.github.excusemi.pulsesquared.ui.devices

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.WatchVariant
import io.github.excusemi.pulsesquared.ui.design.SwTextButton

/**
 * What the picker offers: the family's name and variants, and the code picked now (null: none or "not listed"); the
 * variants are drawn in the family's [form].
 */
data class ModelChoice(val family: String, val variants: List<WatchVariant>, val picked: String?) {
    val form: WatchForm get() = formOf(family)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerSheet(choice: ModelChoice, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        ModelPicker(choice, onPick, onLater = onDismiss)
    }
}

/**
 * The variants of the detected family as cards (the drawing in its colours, the model code, the colour name, the
 * edition) two to a row, then "Later" and "Not listed". A tap picks.
 */
@Composable
fun ModelPicker(choice: ModelChoice, onPick: (String?) -> Unit, onLater: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Text(stringResource(R.string.model_pick_title, choice.family), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.model_pick_line), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
        choice.variants.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { v -> VariantCard(v, choice.form, v.code.equals(choice.picked, ignoreCase = true), { onPick(v.code) }, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            SwTextButton(stringResource(R.string.model_later), onLater)
            SwTextButton(stringResource(R.string.model_not_listed), { onPick(null) }, Modifier.testTag("model_not_listed"))
        }
    }
}

@Composable
private fun VariantCard(v: WatchVariant, form: WatchForm, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.heightIn(min = 196.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .testTag("variant_${v.code}"),
        shape = MaterialTheme.shapes.medium,
        color = if (selected) colors.secondaryContainer else colors.surfaceContainer,
        border = if (selected) BorderStroke(2.dp, colors.primary) else null,
    ) {
        Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            WatchDrawing(size = 96.dp, colors = WatchColors.of(v.colors), form = form, family = H5600Looks.family(v.code))
            Text(v.code, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp))
            Text(v.nameIn(androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 2)
            v.edition?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = colors.onSurface, textAlign = TextAlign.Center, maxLines = 2,
                    modifier = Modifier.padding(top = 2.dp))
            }
            // Text in ink: the picked card's border carries the colour.
            if (selected) Text(stringResource(R.string.model_picked), style = MaterialTheme.typography.labelSmall, color = colors.onSurface)
        }
    }
}
