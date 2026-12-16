package io.github.excusemi.pulsesquared.providers.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.providers.core.FieldSpec
import io.github.excusemi.pulsesquared.providers.core.FieldType
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.SettingTextRow

/**
 * A provider's own settings, drawn by the app ([FieldSpec]): text, number, switch or choice. Values are text;
 * [onChange] gives the field's id and its new value.
 */
fun FieldRows(fields: List<FieldSpec>, values: Map<String, String>, onChange: (String, String) -> Unit): List<@Composable () -> Unit> = fields.map { f ->
    {
        val v = values[f.id] ?: f.default.orEmpty()
        // A required field that is empty or not a number where one is asked is marked under it.
        val missing = f.required && (v.isBlank() || (f.type == FieldType.NUMBER && v.trim().toDoubleOrNull() == null))
        val text = RowText(f.name, f.description, error = if (missing) stringResource(R.string.required_field) else null)
        when {
            // A pattern of the app's steps: one row with its name, the short pattern list on a tap.
            f.type == FieldType.CHOICE && f.id in io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.PATTERN_FIELDS -> {
                val context = androidx.compose.ui.platform.LocalContext.current
                val patterns = androidx.compose.runtime.remember { io.github.excusemi.pulsesquared.watch.AppStores.buzzPatterns(context).all() }
                val none = f.id in io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.NONE_FIELDS
                io.github.excusemi.pulsesquared.ui.patterns.PatternChoiceRow(f.name, patterns, v, subtitle = f.description, none = none) { onChange(f.id, it ?: v) }
            }
            else -> when (f.type) {
                FieldType.SWITCH -> SettingSwitchRow(text, v.toBooleanStrictOrNull() ?: false) { onChange(f.id, it.toString()) }
                FieldType.CHOICE -> SettingChoiceRow(text, f.choices.map { it.second }, f.choices.indexOfFirst { it.first == v }.coerceAtLeast(0)) { onChange(f.id, f.choices[it].first) }
                FieldType.NUMBER -> SettingTextRow(text, v, { onChange(f.id, it.trim()) }, number = true)
                FieldType.TEXT -> SettingTextRow(text, v, { onChange(f.id, it.trim()) })
            }
        }
    }
}
