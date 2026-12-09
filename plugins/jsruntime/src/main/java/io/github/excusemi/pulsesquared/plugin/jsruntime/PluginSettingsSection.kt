package io.github.excusemi.pulsesquared.plugin.jsruntime

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Done
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.relocation.bringIntoViewRequester

/**
 * A JS plugin's settings on its page, in groups: those all watches share ("Settings"), then those each watch has its
 * own of in a group per watch named after it ("Settings for GBX-H5600", also with one watch: the rows name the
 * setting, the group the watch), then its pack's variables. Each setting is a row of its own: a boolean its switch, a
 * choice its value (a tap opens the options), text and number a text field (saved with Save), a calendar its list.
 */
@Composable
internal fun PluginSettingsSection(
    view: JsPluginView, calendars: List<CalendarInfo> = emptyList(), set: (key: String, value: Any?, pack: Boolean, watch: String?) -> Unit,
    /** Brought into view at a tap on the waiting switch: the required field that is empty ([JsPluginView.missing]). */
    bring: androidx.compose.foundation.relocation.BringIntoViewRequester? = null,
) {
    val s = view.settings
    if (s.isEmpty) return
    val missing = view.missing?.key
    // The empty required field: marked, and the one the page scrolls to (a per-watch one in the first watch's group).
    @Composable
    fun Marked(marked: Boolean, key: String, content: @Composable () -> Unit) {
        if (!marked) { content(); return }
        Column((if (bring != null) Modifier.bringIntoViewRequester(bring) else Modifier).testTag("setting-missing:$key")) {
            content()
            PageBlock(vertical = 0.dp, modifier = Modifier.padding(bottom = ROW_BLOCK)) { ProblemText(stringResource(R.string.jsruntime_required)) }
        }
    }
    val plain = s.own.filter { !it.perWatch }
    val each = s.own.filter { it.perWatch }
    PageGroup(stringResource(R.string.jsruntime_settings_title), modifier = Modifier.testTag("plain-settings"), rows = plain.map { f ->
        @Composable { Marked(f.key == missing, f.key) { SettingRow(view.stored.id, f, view.values[f.key], view.label, calendars, error = f.key == missing) { set(f.key, it, false, null) } } }
    })
    if (each.isNotEmpty() && view.watches.isEmpty()) {
        PageGroup(stringResource(R.string.jsruntime_settings_title), rows = listOf {
            PageBlock { Text(stringResource(R.string.jsruntime_settings_no_watch), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        })
    }
    if (each.isNotEmpty()) view.watches.forEachIndexed { i, (id, name) ->
        PageGroup(stringResource(R.string.jsruntime_settings_for_watch, name), modifier = Modifier.testTag("watch-settings:$id"), rows = each.map { f ->
            @Composable {
                val values = view.values[f.key] as? Map<*, *> ?: emptyMap<String, Any?>()
                val mark = i == 0 && f.key == missing
                Marked(mark, f.key) {
                    SettingRow(view.stored.id, f.copy(key = "${f.key}@$id"), values[id] ?: f.default, view.label, calendars, error = mark) { set(f.key, it, false, id) }
                }
            }
        })
    }
    if (s.variables.isNotEmpty()) {
        PageGroup(stringResource(R.string.jsruntime_pack_variables_title, s.packName ?: s.packId.orEmpty()), note = stringResource(R.string.jsruntime_pack_variables_hint),
            rows = s.variables.map { f ->
                @Composable { Marked(f.key == missing, f.key) { SettingRow(view.stored.id, f, view.values[f.key], view.label, calendars, error = f.key == missing) { set(f.key, it, true, null) } } }
            })
    }
}

/** The space above and under a block that is a row of a group (a text field, a calendar list), as a row's. */
private val ROW_BLOCK = 12.dp

@Composable
private fun SettingRow(id: String, f: SettingField, value: Any?, label: (String) -> String, calendars: List<CalendarInfo>, error: Boolean = false, set: (Any?) -> Unit) {
    val sub = f.description.takeIf { it.isNotBlank() }?.let(label)
    when {
        f.isCalendar -> CalendarSetting(f, value, calendars, label, set)
        f.type == SettingField.Type.TEXT || f.type == SettingField.Type.NUMBER || f.type == SettingField.Type.SECRET -> TextSetting(id, f, value, label, set, error)
        f.type == SettingField.Type.BOOLEAN -> SettingLine(label(f.label), sub, onClick = { set(value != true) }) {
            Switch(checked = value == true, onCheckedChange = { set(it) }, modifier = Modifier.testTag("setting:${f.key}"))
        }
        f.type == SettingField.Type.CHOICE -> ChoiceSetting(f, value, label, sub, set)
        else -> Unit
    }
}

/** A choice: the row shows the value picked and a tap opens the options (radio buttons), as the app's choice rows. */
@Composable
private fun ChoiceSetting(f: SettingField, value: Any?, label: (String) -> String, sub: String?, set: (Any?) -> Unit) {
    val tag = "setting:${f.key}"
    var open by remember { mutableStateOf(false) }
    SettingLine(label(f.label), sub, onClick = { open = true }, modifier = Modifier.testTag(tag)) {
        Text(
            value?.toString()?.takeIf { it.isNotEmpty() }?.let(label).orEmpty(),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 160.dp),
        )
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(label(f.label)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                f.options.forEach { o ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = value == o, onClick = { open = false; set(o) }, role = Role.RadioButton).testTag("$tag=$o"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = value == o, onClick = null)
                        Text(label(o), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.jsruntime_cancel)) } },
    )
}

/**
 * A calendar setting: the calendars shared with plugins by name (phone or link, with the Work mark), saved at a tap.
 * One ([SettingField.Type.CALENDAR]) is a radio button each with "None" first, several a check box each. A picked
 * calendar that is not shared any more stays listed, so it can be taken out.
 */
@Composable
private fun CalendarSetting(f: SettingField, value: Any?, calendars: List<CalendarInfo>, label: (String) -> String, set: (Any?) -> Unit) {
    val tag = "setting:${f.key}"
    val many = f.type == SettingField.Type.CALENDARS
    val picked = if (many) (value as? List<*>).orEmpty().filterIsInstance<String>() else listOfNotNull((value as? String)?.takeIf { it.isNotEmpty() })
    val gone = picked.filter { id -> calendars.none { it.id == id } }
    fun tap(id: String?) = when {
        !many -> set(id.orEmpty())
        id == null -> Unit
        id in picked -> set(picked - id)
        else -> set(picked + id)
    }
    PageBlock(vertical = ROW_BLOCK) {
        Text(label(f.label), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        if (calendars.isEmpty() && gone.isEmpty()) {
            Text(stringResource(R.string.jsruntime_cal_pick_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("$tag-empty"))
        } else {
            if (!many) CalendarPickRow("$tag=", stringResource(R.string.jsruntime_cal_pick_none), null, picked.isEmpty(), many) { tap(null) }
            calendars.forEach { c ->
                val source = stringResource(if (c.source == CalendarSource.PHONE) R.string.jsruntime_cal_source_phone else R.string.jsruntime_cal_source_link)
                CalendarPickRow("$tag=${c.id}", c.name, if (c.work) source + " · " + stringResource(R.string.jsruntime_cal_work) else source, c.id in picked, many) { tap(c.id) }
            }
            gone.forEach { id -> CalendarPickRow("$tag=$id", stringResource(R.string.jsruntime_cal_pick_gone), null, true, many) { tap(if (many) id else null) } }
        }
        if (f.description.isNotBlank()) Text(label(f.description), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun CalendarPickRow(tag: String, name: String, sub: String?, selected: Boolean, many: Boolean, onTap: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, onClick = onTap, role = if (many) Role.Checkbox else Role.RadioButton).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (many) androidx.compose.material3.Checkbox(checked = selected, onCheckedChange = null) else RadioButton(selected = selected, onClick = null)
        androidx.compose.foundation.layout.Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A text, number or secret: its field, and once edited a Save row under it (a tapped row, as the app's other actions). */
@Composable
private fun TextSetting(id: String, f: SettingField, value: Any?, label: (String) -> String, set: (Any?) -> Unit, error: Boolean = false) {
    val tag = "setting:${f.key}"
    val shown = value?.toString().orEmpty()
    val secret = f.type == SettingField.Type.SECRET
    var text by remember(id, f.key, shown) { mutableStateOf(shown) }
    val number = f.type == SettingField.Type.NUMBER
    val bad = number && text != shown && f.accept(text) == null
    PageBlock(vertical = ROW_BLOCK) {
        OutlinedTextField(
            text, { text = it }, label = { Text(label(f.label)) }, singleLine = true, isError = bad || (error && text == shown),
            keyboardOptions = when {
                number -> KeyboardOptions(keyboardType = KeyboardType.Decimal)
                secret -> KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)
                else -> KeyboardOptions.Default
            },
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            supportingText = if (bad) { { Text(rangeWords(f)) } } else null,
            modifier = Modifier.fillMaxWidth().testTag(tag),
        )
        if (f.description.isNotBlank()) Text(label(f.description), style = MaterialTheme.typography.bodySmall)
    }
    if (text != shown && !bad) TapRow(stringResource(R.string.jsruntime_save), icon = Icons.Filled.Done, onClick = { set(text) }, modifier = Modifier.testTag("$tag-save"))
}

@Composable
private fun rangeWords(f: SettingField): String = when {
    f.min != null && f.max != null -> stringResource(R.string.jsruntime_number_between, fmt(f.min), fmt(f.max))
    f.min != null -> stringResource(R.string.jsruntime_number_at_least, fmt(f.min))
    f.max != null -> stringResource(R.string.jsruntime_number_at_most, fmt(f.max))
    else -> stringResource(R.string.jsruntime_number)
}

private fun fmt(d: Double): String = if (d == Math.floor(d)) d.toLong().toString() else d.toString()

/** A watch as the app's screens name it: its model ("GBX-H5600"), else its own name without "CASIO", else that name. */
internal fun watchLabel(model: String, name: String): String =
    model.ifBlank { name.removePrefix("CASIO").trim() }.ifBlank { name }
