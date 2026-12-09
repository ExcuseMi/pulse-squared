package io.github.excusemi.pulsesquared.ui.alarms

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import io.github.excusemi.pulsesquared.ui.design.ChoiceDialog
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.RowValue
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame
import io.github.excusemi.pulsesquared.ui.design.TimeDialog

/** One of "Same", "Off", "Other time" (then a time picker); the value shows the time when it is another one. */
@Composable
fun SmartRuleRow(title: String, rule: FreeRule, onChange: (FreeRule) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val options = listOf(stringResource(R.string.smartalarm_same), stringResource(R.string.smartalarm_off), stringResource(R.string.smartalarm_other))
    val shown = if (rule.mode == Mode.OTHER) ClockText.time(rule.minutes / 60, rule.minutes % 60, hour24()) else options[rule.mode.ordinal]
    SettingRowFrame(RowText(title), onClick = { choosing = true }) { RowValue(shown) }
    if (choosing) ChoiceDialog(title, options, rule.mode.ordinal, { i ->
        choosing = false
        when (Mode.entries[i]) {
            Mode.OTHER -> picking = true
            Mode.SAME, Mode.OFF -> onChange(rule.copy(mode = Mode.entries[i]))
        }
    }, { choosing = false })
    if (picking) TimeDialog(rule.minutes / 60, rule.minutes % 60, { h, m -> picking = false; onChange(FreeRule(Mode.OTHER, h * 60 + m)) }, { picking = false })
}
