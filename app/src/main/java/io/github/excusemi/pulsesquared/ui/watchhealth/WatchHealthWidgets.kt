package io.github.excusemi.pulsesquared.ui.watchhealth

import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.RowValue
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame

private fun text(title: String, note: String?, enabled: Boolean) =
    RowText(title, note, disabledReason = if (enabled) null else (note ?: ""))

/** A row of a group: the title, an optional line under it, and the value; a tap opens [onClick]. */
@Composable
fun ValueLine(title: String, value: String, enabled: Boolean = true, note: String? = null, modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier, onClick: (() -> Unit)? = null) =
    SettingRowFrame(text(title, note, enabled), modifier = modifier, onClick = onClick) { RowValue(value) }

/** A row of a group with a switch. */
@Composable
fun SwitchLine(title: String, checked: Boolean, enabled: Boolean = true, note: String? = null, status: String? = null, onChange: (Boolean) -> Unit) =
    SettingRowFrame(text(title, note, enabled).copy(status = status), onClick = { if (enabled) onChange(!checked) }) {
        Switch(checked = checked, onCheckedChange = { if (enabled) onChange(it) }, enabled = enabled)
    }

/** [ValueLine] in a card of its own. */
@Composable
fun ValueRow(title: String, value: String, enabled: Boolean = true, note: String? = null, onClick: (() -> Unit)? = null) =
    GroupCard(rows = listOf { ValueLine(title, value, enabled, note, onClick = onClick) })

/** [SwitchLine] in a card of its own. */
@Composable
fun SwitchRow(title: String, checked: Boolean, enabled: Boolean = true, note: String? = null, onChange: (Boolean) -> Unit) =
    GroupCard(rows = listOf { SwitchLine(title, checked, enabled, note, onChange = onChange) })
