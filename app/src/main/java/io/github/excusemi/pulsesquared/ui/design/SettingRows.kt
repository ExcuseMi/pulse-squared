package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.foundation.clickable
import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.theme.Sw

/**
 * What every setting row shows besides its control: the title, one short line under it, and when the setting
 * cannot be changed now the [disabledReason] in that line's place. [error] is the reason the last save failed.
 */
data class RowText(
    val title: String,
    val subtitle: String? = null,
    val disabledReason: String? = null,
    val error: String? = null,
    /** Its change is on its way to the watch: a small turning ring before the control until the write ends. */
    val busy: Boolean = false,
    /** A line under the subtitle of its own, how the last run went ("Last sent: 14:29"). */
    val status: String? = null,
    /** Its value is kept from an earlier read and not read back from the watch since: the value in the stale ink ([StaleInk]). */
    val stale: Boolean = false,
) {
    val enabled: Boolean get() = disabledReason == null
}

/** A small button a page puts on a setting row, between its texts and its control (the routine button); null: none. */
val LocalRowAction = androidx.compose.runtime.staticCompositionLocalOf<(@Composable () -> Unit)?> { null }

/** The frame of a setting row: texts left, [trailing] right (the last lambda), [below] under them (a slider). */
@Composable
fun SettingRowFrame(
    text: RowText,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    below: (@Composable ColumnScope.() -> Unit)? = null,
    /** False: the row is shown disabled (dimmed, no tap, disabled for TalkBack) without a [RowText.disabledReason] line. */
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    val on = enabled && text.enabled
    Column(
        modifier
            .fillMaxWidth()
            .then(when {
                onClick == null -> Modifier
                on -> Modifier.clickable(onClick = onClick)
                // A row that taps when it can: one node TalkBack reads as disabled.
                else -> Modifier.semantics(mergeDescendants = true) { disabled() }
            })
            .padding(horizontal = Space.inner, vertical = 12.dp)
            .testTag("setting:" + text.title),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).alpha(if (on) 1f else 0.55f)) {
                Text(text.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val line = text.disabledReason ?: text.subtitle
                if (line != null) {
                    Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                }
                text.status?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("row-status"))
                }
            }
            LocalRowAction.current?.let { it() }
            if (text.busy) {
                Spacer(Modifier.width(8.dp))
                RowBusy()
            }
            if (trailing != null) {
                Spacer(Modifier.width(12.dp))
                // A value kept from an earlier read: the clock before it (a switch keeps its colours, the clock says it).
                if (text.stale) { StaleMark(); Spacer(Modifier.width(6.dp)) }
                Box(Modifier.alpha(if (on) 1f else 0.55f)) { StaleInk(text.stale) { trailing() } }
            }
        }
        if (below != null) StaleInk(text.stale) { Column { below() } }
        if (text.error != null) {
            ProblemText(text.error, Modifier.padding(top = 4.dp), tint = Sw.colors.signal)
        }
    }
}

/**
 * The value text on the right of a row, quiet in the muted text colour. [action] when the value itself is what a
 * tap does (an add "+"): then in the accent colour.
 */
@Composable
fun RowValue(value: String?, action: Boolean = false) {
    Text(
        value ?: androidx.compose.ui.res.stringResource(io.github.excusemi.pulsesquared.R.string.not_set),
        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
        color = if (action && value != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.End,
        modifier = Modifier.widthIn(max = 160.dp),
    )
}

/** On or off. */
@Composable
fun SettingSwitchRow(text: RowText, checked: Boolean?, onChange: (Boolean) -> Unit) {
    val can = text.enabled && checked != null
    SettingRowFrame(text, onClick = { if (can) onChange(!(checked ?: false)) }) {
        Switch(checked = checked ?: false, onCheckedChange = { if (can) onChange(it) }, enabled = can)
    }
}

/**
 * One of [options]; a tap opens the list. [selected] is the position, null when nothing was read. [unlisted]: the
 * value held is none of the options ("1 min"): shown as it is, the list opens with nothing picked and a pick replaces it.
 * [lines] and [hint] as in [ChoiceDialog].
 */
@Composable
fun SettingChoiceRow(text: RowText, options: List<String>, selected: Int?, lines: List<String>? = null, unlisted: String? = null, hint: String? = null, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val at = selected ?: if (unlisted != null) -1 else null
    SettingRowFrame(text, onClick = { if (at != null) open = true }) { RowValue(selected?.let(options::getOrNull) ?: unlisted) }
    if (open && at != null) ChoiceDialog(text.title, options, at, { open = false; onPick(it) }, { open = false }, lines, hint = hint)
}

/** Why a value held is none of a choice's options, as a row says it under its title. */
@Composable
fun unlistedProblem(c: io.github.excusemi.pulsesquared.catalog.Control.Choice): String =
    c.numbers?.let { stringResource(R.string.choice_not_between, it.first, it.last) } ?: stringResource(R.string.choice_not_offered)

/** A whole number changed in [step]s with minus and plus, inside [range]. */
@Composable
fun SettingStepperRow(text: RowText, value: Int?, range: IntRange, onChange: (Int) -> Unit, step: Int = 1, unit: String = "") {
    val can = text.enabled && value != null
    SettingRowFrame(text) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { value?.let { onChange((it - step).coerceIn(range)) } }, enabled = can && value!! > range.first) {
                Icon(Icons.Filled.Remove, contentDescription = stringResource(R.string.less))
            }
            RowValue(value?.let { n -> String.format(androidx.compose.ui.platform.LocalConfiguration.current.locales[0], "%,d", n).let { if (unit.isEmpty()) it else "$it $unit" } })
            IconButton(onClick = { value?.let { onChange((it + step).coerceIn(range)) } }, enabled = can && value!! < range.last) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.more))
            }
        }
    }
}

/**
 * A number on a slider under the texts. [onChange] gets every position while dragging (the caller debounces the
 * write); the value text follows the thumb.
 */
@Composable
fun SettingSliderRow(text: RowText, value: Int?, range: IntRange, onChange: (Int) -> Unit, step: Int = 1, unit: String = "") {
    val can = text.enabled && value != null
    SettingRowFrame(text, trailing = { RowValue(value?.let { n -> String.format(androidx.compose.ui.platform.LocalConfiguration.current.locales[0], "%,d", n).let { if (unit.isEmpty()) it else "$it $unit" } }) }, below = {
        val steps = ((range.last - range.first) / step - 1).coerceAtLeast(0)
        Slider(
            value = (value ?: range.first).toFloat(),
            onValueChange = { v -> onChange(range.first + Math.round((v - range.first) / step) * step) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = steps,
            enabled = can,
        )
    })
}

/** A time of day, 24 or 12 hours as the phone shows it; a tap opens the time picker. */
@Composable
fun SettingTimeRow(text: RowText, time: Pair<Int, Int>?, onPick: (Int, Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingRowFrame(text, onClick = { if (time != null) open = true }) { RowValue(time?.let { io.github.excusemi.pulsesquared.i18n.ClockText.time(it.first, it.second, io.github.excusemi.pulsesquared.i18n.hour24()) }) }
    if (open && time != null) TimeDialog(time.first, time.second, { h, m -> open = false; onPick(h, m) }, { open = false }, title = text.title)
}

/**
 * A text (or, with [number], a whole number); a tap opens a field. [check] says why a value cannot be taken, null when
 * it can. [placeholder]: shown while the text is empty, in the row and the field (what an empty text stands for).
 * [clean]: what typing keeps of a text (upper case, the characters a watch shows); null keeps it as typed.
 */
@Composable
fun SettingTextRow(
    text: RowText,
    value: String?,
    onChange: (String) -> Unit,
    number: Boolean = false,
    check: (String) -> String? = { null },
    unit: String = "",
    placeholder: String? = null,
    clean: ((String) -> String)? = null,
    modifier: Modifier = Modifier,
    /** The longest text taken (a web address or a body is longer than a name). */
    maxLength: Int = 64,
    /** The value as the row shows it ("Set" for a password); null: the value itself. */
    shownAs: String? = null,
    /** The field hides what is typed (a password, a token). */
    secret: Boolean = false,
) {
    var open by remember { mutableStateOf(false) }
    // A whole number with the grouping of the app's language: "8,000 steps", as Today shows it.
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val shown = value?.let { v -> if (number) v.toLongOrNull()?.let { String.format(locale, "%,d", it) } ?: v else v }?.ifEmpty { placeholder.orEmpty() }
    SettingRowFrame(text, modifier = modifier, onClick = { if (value != null) open = true }) { RowValue(shownAs ?: shown?.let { if (unit.isEmpty()) it else "$it $unit" }) }
    if (open && value != null) TextDialog(text.title, value, number, check, { open = false; onChange(it) }, { open = false }, placeholder, clean, maxLength, secret)
}

/** Enter a text; [check] says why it cannot be taken (shown under the field), null when it can. */
@Composable
fun TextDialog(title: String, initial: String, number: Boolean, check: (String) -> String?, onConfirm: (String) -> Unit, onDismiss: () -> Unit, placeholder: String? = null, clean: ((String) -> String)? = null,
    maxLength: Int = 64, secret: Boolean = false,
    /** The keyboard, where [number] (digits only) is too strict: a decimal or a negative number. */
    keyboard: KeyboardType? = null,
    /** The unit after the field ("bpm"); [hint]: its quiet line while the value is fine (the range). */
    suffix: String? = null, hint: String? = null) {
    var value by remember { mutableStateOf(initial) }
    val problem = check(value)
    SwDialog(title, onDismiss, confirm = stringResource(R.string.ok), onConfirm = { onConfirm(value) }, dismiss = stringResource(R.string.cancel), confirmEnabled = problem == null) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = when { clean != null -> clean(it); number -> it.filter(Char::isDigit).take(7); else -> it.take(maxLength) } },
            singleLine = true,
            visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            placeholder = placeholder?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = keyboard ?: if (number) KeyboardType.Number else if (secret) KeyboardType.Password else KeyboardType.Text).let {
                if (clean != null) it.copy(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Characters) else it
            },
            suffix = suffix?.takeIf { it.isNotEmpty() }?.let { u -> { Text(u) } },
            supportingText = (problem ?: hint)?.takeIf { it.isNotEmpty() }?.let { { Text(it) } },
            isError = problem != null,
        )
    }
}

/** A calendar date; a tap opens the system date picker. */
@Composable
fun SettingDateRow(text: RowText, date: java.time.LocalDate?, onPick: (java.time.LocalDate) -> Unit) {
    var open by remember { mutableStateOf(false) }
    // In the phone's date format ("15 Jun 1990", "Jun 15, 1990"), not the stored 1990-06-15.
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val shown = date?.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(locale))
    SettingRowFrame(text, onClick = { if (date != null) open = true }) { RowValue(shown) }
    if (open && date != null) {
        val context = androidx.compose.ui.platform.LocalContext.current
        androidx.compose.runtime.DisposableEffect(Unit) {
            val dialog = android.app.DatePickerDialog(context, { _, y, m, d -> open = false; onPick(java.time.LocalDate.of(y, m + 1, d)) },
                date.year, date.monthValue - 1, date.dayOfMonth)
            dialog.setOnDismissListener { open = false }
            dialog.show()
            onDispose { dialog.setOnDismissListener(null); dialog.dismiss() }
        }
    }
}

/** The turning circle at a row's end: what was tapped runs. */
@Composable
fun RowBusy() = androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp).testTag("row-busy"), strokeWidth = 2.dp)
