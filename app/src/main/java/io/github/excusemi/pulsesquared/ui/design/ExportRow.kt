package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R

/**
 * One export row ([title]: "Export workouts", "Export history") in a card of its own. A tap asks the format,
 * "Spreadsheet (CSV)" or "JSON", so a list does not end in two rows that differ by three letters.
 */
@Composable
fun ExportRow(title: String, onCsv: () -> Unit, onJson: () -> Unit) {
    GroupCard(rows = listOf { ExportListRow(title, onCsv, onJson) })
}

/** The export row itself, for a card with other rows (App settings, Your data). */
@Composable
fun ExportListRow(title: String, onCsv: () -> Unit, onJson: () -> Unit, modifier: Modifier = Modifier.testTag("export")) {
    var asking by remember { mutableStateOf(false) }
    SwListRow(title, subtitle = stringResource(R.string.export_formats), icon = Icons.Filled.FileDownload, onClick = { asking = true }, modifier = modifier)
    if (asking) ChoiceDialog(title, listOf(stringResource(R.string.export_csv), stringResource(R.string.export_json)), -1,
        onPick = { asking = false; if (it == 0) onCsv() else onJson() }, onDismiss = { asking = false })
}
