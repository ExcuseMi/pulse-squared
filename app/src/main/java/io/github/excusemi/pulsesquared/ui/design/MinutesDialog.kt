package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R

/**
 * Minutes picked by the person: one or more values in [range] (rounded to [step]), each once, the largest first, at most
 * [max]. Pure: the rules of [MinutesDialog].
 */
data class MinutesSpec(val range: IntRange, val max: Int = 5, val step: Int = 1, val quick: List<Int> = emptyList()) {
    /** A typed value rounded to [step] and kept in [range]; null: not a number or outside it. */
    fun parse(text: String): Int? {
        val n = text.trim().toIntOrNull() ?: return null
        if (n !in range) return null
        return round(n)
    }

    fun round(n: Int): Int = if (step <= 1) n else (Math.round(n.toDouble() / step) * step).toInt().coerceIn(range.first, range.last - range.last % step)

    /** [list] in range, rounded, each once, the largest first, at most [max]. */
    fun normal(list: List<Int>): List<Int> = list.filter { it in range }.map(::round).distinct().sortedDescending().take(max)

    /** [values] with [v]: added (one value only: replaced); unchanged when full. */
    fun add(values: List<Int>, v: Int): List<Int> = when {
        max == 1 -> listOf(v)
        v in values || values.size >= max -> values
        else -> normal(values + v)
    }
}

/** The tags of [MinutesDialog]'s parts. */
object MinutesTags {
    const val DIALOG = "minutes-dialog"
    const val FIELD = "minutes-field"
    const val ADD = "minutes-add"
    const val ALT = "minutes-alt"
    const val VALUE = "minutes-value:"
    const val REMOVE = "minutes-remove:"
    const val QUICK = "minutes-quick:"
    const val OTHER = "minutes-other"
}

/**
 * Edits minutes ([MinutesSpec]): the values as rows, each with remove (not the last one), then [addTitle] with the quick
 * picks as chips and a minutes field. With one value ([MinutesSpec.max] 1) a pick replaces it and there is no list.
 * [label] says a value ("10 min before"). [alternative]: one more choice instead of minutes ("The evening before"),
 * on when [alternativeOn]. [onConfirm] gets the values (sorted) and whether the alternative was chosen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MinutesDialog(
    title: String,
    values: List<Int>,
    spec: MinutesSpec,
    label: @Composable (Int) -> String,
    addTitle: String,
    onConfirm: (List<Int>, Boolean) -> Unit,
    onDismiss: () -> Unit,
    alternative: String? = null,
    alternativeOn: Boolean = false,
    /** The minutes' radio text beside [alternative] ("Before the event"); null: the values joined. */
    alternativeOff: String? = null,
    note: String? = null,
) {
    var list by remember { mutableStateOf(spec.normal(values).ifEmpty { values.take(1) }) }
    var alt by remember { mutableStateOf(alternative != null && alternativeOn) }
    var text by remember { mutableStateOf("") }
    var typing by remember { mutableStateOf(false) }
    val typed = spec.parse(text)
    val single = spec.max == 1
    val full = !single && list.size >= spec.max
    fun add(v: Int) { list = spec.add(list, v); text = ""; typing = false; alt = false }
    SwDialog(title, onDismiss, confirm = stringResource(R.string.ok), onConfirm = { onConfirm(list, alt) }, dismiss = stringResource(R.string.cancel),
        confirmEnabled = alt || list.isNotEmpty()) {
        Column(Modifier.verticalScroll(rememberScrollState()).testTag(MinutesTags.DIALOG), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (alternative != null) {
                Row(Modifier.fillMaxWidth().clickable { alt = false }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = !alt, onClick = { alt = false })
                    Text(alternativeOff ?: joinLabels(list.map { label(it) }), style = MaterialTheme.typography.bodyLarge)
                }
                Row(Modifier.fillMaxWidth().clickable { alt = true }.testTag(MinutesTags.ALT), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = alt, onClick = { alt = true })
                    Text(alternative, style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (!alt) {
                if (single) {
                    list.firstOrNull()?.let { Text(label(it), style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag(MinutesTags.VALUE + it)) }
                } else {
                    GroupCard(rows = list.map { v ->
                        {
                            Row(Modifier.fillMaxWidth().padding(start = Space.inner).testTag(MinutesTags.VALUE + v), verticalAlignment = Alignment.CenterVertically) {
                                Text(label(v), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
                                if (list.size > 1) IconButton(onClick = { list = list - v }, modifier = Modifier.testTag(MinutesTags.REMOVE + v)) {
                                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.minutes_remove, label(v)))
                                }
                            }
                        }
                    })
                }
                SectionLabel(addTitle, Modifier.padding(top = 4.dp))
                if (full) Text(stringResource(R.string.minutes_full, spec.max), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else {
                    val quick = spec.quick.filter { it in spec.range && (single || it !in list) }
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        quick.forEach { q ->
                            androidx.compose.foundation.layout.Box(Modifier.testTag(MinutesTags.QUICK + q)) {
                                SwChip(label(q), selected = single && list.firstOrNull() == q) { add(q) }
                            }
                        }
                        // Any other number of minutes: the field, one tap away.
                        androidx.compose.foundation.layout.Box(Modifier.testTag(MinutesTags.OTHER)) {
                            SwChip(stringResource(R.string.minutes_other), selected = typing) { typing = !typing }
                        }
                    }
                    if (typing) Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = text,
                            onValueChange = { text = it.filter(Char::isDigit).take(5) },
                            modifier = Modifier.weight(1f).testTag(MinutesTags.FIELD),
                            singleLine = true,
                            label = { Text(stringResource(R.string.minutes_field)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            supportingText = {
                                Text(stringResource(R.string.range_from_to, spec.range.first, spec.range.last) +
                                    if (spec.step > 1) " · " + stringResource(R.string.minutes_step, spec.step) else "")
                            },
                            isError = text.isNotEmpty() && typed == null,
                        )
                        SwTextButton(stringResource(R.string.minutes_add), { typed?.let(::add) }, Modifier.testTag(MinutesTags.ADD), enabled = typed != null)
                    }
                }
                note?.let { InfoNote(it) }
            }
        }
    }
}

/** A row whose value is minutes ([summary]); a tap opens [dialog] (a [MinutesDialog]), which closes with the lambda it gets. */
@Composable
fun SettingMinutesRow(text: RowText, summary: String, dialog: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingRowFrame(text, onClick = { open = true }) { RowValue(summary) }
    if (open) dialog { open = false }
}

/** Labels joined as one line: the first as it is, the others with a lower case first letter ("10 min before, at the start"). */
fun joinLabels(labels: List<String>): String = labels.mapIndexed { i, l -> if (i == 0) l else l.replaceFirstChar { it.lowercase() } }.joinToString(", ")
