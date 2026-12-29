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
import androidx.compose.foundation.text.KeyboardActions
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
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.durationText

/**
 * Minutes picked by the person: one or more values in [range] (rounded to [step]), each once, the largest first, at most
 * [max]. Pure: the rules of [MinutesDialog].
 */
data class MinutesSpec(val range: IntRange, val max: Int = 5, val step: Int = 1, val quick: List<Int> = emptyList()) {
    /** A typed value rounded to [step] and kept in [range]; null: not a number or outside it. */
    fun parse(text: String): Int? {
        val n = text.trim().toLongOrNull()?.takeIf { it in range.first.toLong()..range.last.toLong() }?.toInt() ?: return null
        if (n !in range) return null
        return round(n)
    }

    /**
     * Hours and minutes typed ("9" and "", "1" and "30"), rounded and kept in [range] as [parse]; a blank field is 0,
     * both blank or minutes past 59: null.
     */
    fun parse(hours: String, minutes: String): Int? = parse(null, hours, minutes)

    /**
     * Days, hours and minutes typed ("2", "", ""): as [parse] of hours. [days] null: there is no days field; with one,
     * hours past 23 are null (blank days or not). Counted in Long, so long digits are out of range, not wrapped.
     */
    fun parse(days: String?, hours: String, minutes: String): Int? = if (problem(days, hours, minutes) == null) total(days, hours, minutes)?.toInt() else null

    /** Why typed days, hours and minutes are not a value; null: they are one, or all fields are blank. */
    fun problem(days: String?, hours: String, minutes: String): Problem? {
        if (days.isNullOrBlank() && hours.isBlank() && minutes.isBlank()) return null
        val h = hours.trim().ifEmpty { "0" }.toLongOrNull()
        val m = minutes.trim().ifEmpty { "0" }.toLongOrNull()
        if (m == null || m !in 0..59) return Problem.MINUTES
        if (days != null && (h == null || h !in 0..23)) return Problem.HOURS
        val t = total(days, hours, minutes) ?: return Problem.RANGE
        return if (t in range.first.toLong()..range.last.toLong()) null else Problem.RANGE
    }

    private fun total(days: String?, hours: String, minutes: String): Long? {
        val d = days.orEmpty().trim().ifEmpty { "0" }.toLongOrNull() ?: return null
        val h = hours.trim().ifEmpty { "0" }.toLongOrNull() ?: return null
        val m = minutes.trim().ifEmpty { "0" }.toLongOrNull() ?: return null
        if (d > Int.MAX_VALUE / 1440 || h > Int.MAX_VALUE / 60) return null
        return (d * 1440 + h * 60 + m).takeIf { it in range.first.toLong()..range.last.toLong() }?.let { round(it.toInt()).toLong() }
    }

    /** Why typed fields are not a value: minutes past 59, hours past 23 beside days, outside [range]. */
    enum class Problem { MINUTES, HOURS, RANGE }

    /** The longest days and hours fields: enough digits for [range]'s end (hours up to 23 beside days). */
    fun dayDigits(): Int = (range.last / 1440).toString().length
    fun hourDigits(days: Boolean): Int = if (days) 2 else (range.last / 60).toString().length

    /** Hours and minutes are typed when the range reaches [HOURS_FROM] minutes or a value is an hour or more; else minutes. */
    fun hours(values: List<Int>): Boolean = range.last >= HOURS_FROM || values.any { it >= 60 }

    /** Days as well when the range reaches [DAYS_FROM] minutes ("2 days before an event"). */
    fun days(): Boolean = range.last >= DAYS_FROM

    fun round(n: Int): Int = if (step <= 1) n else (Math.round(n.toDouble() / step) * step).toInt().coerceIn(range.first, range.last - range.last % step)

    /** [list] in range, rounded, each once, the largest first, at most [max]. */
    fun normal(list: List<Int>): List<Int> = list.filter { it in range }.map(::round).distinct().sortedDescending().take(max)

    /** [values] with [v]: added (one value only: replaced); unchanged when full. */
    fun add(values: List<Int>, v: Int): List<Int> = when {
        max == 1 -> listOf(v)
        v in values || values.size >= max -> values
        else -> normal(values + v)
    }

    companion object {
        /** A range up to this many minutes or more is typed as hours and minutes. */
        const val HOURS_FROM = 120
        /** A range up to this many minutes or more is typed as days, hours and minutes. */
        const val DAYS_FROM = 2 * 1440
    }
}

/** The tags of [MinutesDialog]'s parts. */
object MinutesTags {
    const val DIALOG = "minutes-dialog"
    const val FIELD = "minutes-field"
    /** The hours field and the minutes beside it, when the dialog types hours ([MinutesSpec.hours]). */
    const val HOURS = "minutes-hours"
    const val HOUR_MINUTES = "minutes-hour-minutes"
    const val DAYS = "minutes-days"
    const val RANGE = "minutes-range"
    const val ADD = "minutes-add"
    const val ALT = "minutes-alt"
    const val VALUE = "minutes-value:"
    const val REMOVE = "minutes-remove:"
    const val QUICK = "minutes-quick:"
    const val OTHER = "minutes-other"
}

/**
 * Edits minutes ([MinutesSpec]): the values as rows, each with remove (not the last one), then [addTitle] with the quick
 * picks as chips and a minutes field with Add (hours and minutes when [MinutesSpec.hours], days too when
 * [MinutesSpec.days]: chips and range as durations, "9 h", "2 days");
 * OK also takes a typed value not added yet. With one value ([MinutesSpec.max] 1) there is no list and no Add: the value
 * shows, a chip picks it, Other opens the field at it and OK (or Done on the keyboard) saves what it holds; outside the
 * range OK is off and the range shows.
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
    // Kept over a rotation: the values, the choice and what is typed.
    var list by rememberSaveable(stateSaver = listSaver<List<Int>, Int>({ it }, { it })) { mutableStateOf(spec.normal(values).ifEmpty { values.take(1) }) }
    var alt by rememberSaveable { mutableStateOf(alternative != null && alternativeOn) }
    var text by rememberSaveable { mutableStateOf("") }
    var dText by rememberSaveable { mutableStateOf("") }
    var hText by rememberSaveable { mutableStateOf("") }
    var mText by rememberSaveable { mutableStateOf("") }
    var typing by rememberSaveable { mutableStateOf(false) }
    val hours = remember { spec.hours(values) }
    val days = spec.days()
    val typed = if (hours) spec.parse(if (days) dText else null, hText, mText) else spec.parse(text)
    val single = spec.max == 1
    val full = !single && list.size >= spec.max
    val blank = if (hours) dText.isEmpty() && hText.isEmpty() && mText.isEmpty() else text.isEmpty()
    val bad = typing && !blank && typed == null
    val problem = if (!bad) null else if (hours) spec.problem(if (days) dText else null, hText, mText) ?: MinutesSpec.Problem.RANGE else MinutesSpec.Problem.RANGE
    // What OK keeps: one value is what the fields hold (blank: nothing, OK off); several also take a typed value not
    // added yet, and a wrong one turns OK off rather than being dropped.
    val result = when {
        !typing -> list
        single -> listOfNotNull(typed)
        typed == null -> list
        else -> spec.add(list, typed)
    }
    val canConfirm = alt || (result.isNotEmpty() && !bad)
    fun confirm() { if (canConfirm) onConfirm(if (alt) list else result, alt) }
    fun clearFields() { text = ""; dText = ""; hText = ""; mText = "" }
    fun add(v: Int) { list = spec.add(list, v); clearFields(); typing = false; alt = false }
    // One value: the field starts at it, so 7 h becomes 9 h by changing one digit.
    fun startTyping() {
        typing = !typing
        clearFields()
        val v = list.firstOrNull()
        if (typing && single && v != null) {
            if (hours) {
                val d = if (days) v / 1440 else 0
                dText = d.takeIf { it > 0 }?.toString().orEmpty()
                hText = ((v - d * 1440) / 60).toString(); mText = (v % 60).takeIf { it > 0 }?.toString().orEmpty()
            } else text = v.toString()
        }
    }
    // Done on the keyboard: one value confirms the dialog, several add the typed one.
    val done = KeyboardActions(onDone = { if (single) confirm() else typed?.let(::add) })
    val rangeText = if (hours) stringResource(R.string.range_text, durationText(spec.range.first), durationText(spec.range.last))
        else stringResource(R.string.range_from_to, spec.range.first, spec.range.last)
    val supporting = when (problem) {
        MinutesSpec.Problem.HOURS -> stringResource(R.string.minutes_err_hours)
        MinutesSpec.Problem.MINUTES -> stringResource(R.string.minutes_err_minutes)
        else -> rangeText + if (spec.step > 1) " · " + stringResource(R.string.minutes_step, spec.step) else ""
    }
    // TalkBack reads the range, or what is wrong, with each field.
    val fieldSemantics = Modifier.semantics { if (bad) error(supporting) else stateDescription = supporting }
    SwDialog(title, onDismiss, confirm = stringResource(R.string.ok), onConfirm = { confirm() }, dismiss = stringResource(R.string.cancel),
        confirmEnabled = canConfirm) {
        Column(Modifier.verticalScroll(rememberScrollState()).testTag(MinutesTags.DIALOG), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (alternative != null) {
                Row(Modifier.fillMaxWidth().clickable { alt = false }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = !alt, onClick = { alt = false })
                    Text(alternativeOff ?: joinLabels(result.map { label(it) }, androidx.compose.ui.platform.LocalConfiguration.current.locales[0]), style = MaterialTheme.typography.bodyLarge)
                }
                Row(Modifier.fillMaxWidth().clickable { alt = true }.testTag(MinutesTags.ALT), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = alt, onClick = { alt = true })
                    Text(alternative, style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (!alt) {
                if (single) {
                    // The value as OK keeps it: the picked chip, or what the fields hold.
                    result.firstOrNull()?.let { Text(label(it), style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag(MinutesTags.VALUE + it)) }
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
                    SectionLabel(addTitle, Modifier.padding(top = 4.dp))
                }
                if (full) Text(stringResource(R.string.minutes_full, spec.max), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else {
                    val quick = spec.quick.filter { it in spec.range && (single || it !in list) }
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        quick.forEach { q ->
                            androidx.compose.foundation.layout.Box(Modifier.testTag(MinutesTags.QUICK + q)) {
                                SwChip(if (hours) durationText(q) else label(q), selected = single && !typing && list.firstOrNull() == q) { add(q) }
                            }
                        }
                        // Any other value: the field, one tap away.
                        androidx.compose.foundation.layout.Box(Modifier.testTag(MinutesTags.OTHER)) {
                            SwChip(stringResource(R.string.minutes_other), selected = typing) { startTyping() }
                        }
                    }
                    if (typing) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (hours) {
                                if (days) OutlinedTextField(
                                    value = dText,
                                    onValueChange = { dText = it.filter(Char::isDigit).take(spec.dayDigits()) },
                                    modifier = Modifier.weight(1f).testTag(MinutesTags.DAYS).then(fieldSemantics),
                                    singleLine = true,
                                    label = { Text(stringResource(R.string.minutes_days_field)) },
                                    suffix = { Text(stringResource(R.string.minutes_unit_d)) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                                    isError = bad,
                                )
                                OutlinedTextField(
                                    value = hText,
                                    onValueChange = { hText = it.filter(Char::isDigit).take(spec.hourDigits(days)) },
                                    modifier = Modifier.weight(1f).testTag(MinutesTags.HOURS).then(fieldSemantics),
                                    singleLine = true,
                                    label = { Text(stringResource(R.string.minutes_hours_field)) },
                                    suffix = { Text(stringResource(R.string.minutes_unit_h)) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                                    isError = bad,
                                )
                                OutlinedTextField(
                                    value = mText,
                                    onValueChange = { mText = it.filter(Char::isDigit).take(2) },
                                    modifier = Modifier.weight(1f).testTag(MinutesTags.HOUR_MINUTES).then(fieldSemantics),
                                    singleLine = true,
                                    label = { Text(stringResource(R.string.minutes_field)) },
                                    suffix = { Text(stringResource(R.string.minutes_unit_min)) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                                    keyboardActions = done,
                                    isError = bad,
                                )
                            } else OutlinedTextField(
                                value = text,
                                onValueChange = { text = it.filter(Char::isDigit).take(spec.range.last.toString().length) },
                                modifier = Modifier.weight(1f).testTag(MinutesTags.FIELD).then(fieldSemantics),
                                singleLine = true,
                                label = { Text(stringResource(R.string.minutes_field)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                                keyboardActions = done,
                                isError = bad,
                            )
                            // Several values: Add puts the typed one in the list (OK takes it too). One value: OK saves it.
                            if (!single && !days) SwTextButton(stringResource(R.string.minutes_add), { typed?.let(::add) }, Modifier.testTag(MinutesTags.ADD), enabled = typed != null)
                        }
                        // Three fields leave no room beside them: Add under them, at the end.
                        if (!single && days) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            SwTextButton(stringResource(R.string.minutes_add), { typed?.let(::add) }, Modifier.testTag(MinutesTags.ADD), enabled = typed != null)
                        }
                        Text(supporting, style = MaterialTheme.typography.bodySmall,
                            color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp).testTag(MinutesTags.RANGE))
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
fun joinLabels(labels: List<String>, locale: java.util.Locale = java.util.Locale.ENGLISH): String =
    labels.mapIndexed { i, l -> if (i == 0) l else io.github.excusemi.pulsesquared.i18n.MidSentence.first(l, locale) }.joinToString(", ")
