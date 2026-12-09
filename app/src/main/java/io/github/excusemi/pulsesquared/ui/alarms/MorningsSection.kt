package io.github.excusemi.pulsesquared.ui.alarms

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.LabelAction
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.wakeup.Morning
import io.github.excusemi.pulsesquared.wakeup.MorningText
import java.time.ZoneId

/** How many mornings show before "Show all". */
const val MORNINGS_SHOWN = 5

/** The record of the last mornings, newest first: one line each, a tap shows its steps. Nothing before the first. */
@Composable
fun MorningsSection(mornings: List<Morning>, zone: ZoneId = ZoneId.systemDefault()) {
    if (mornings.isEmpty()) return
    var all by rememberSaveable { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.row)) {
        SectionLabel(stringResource(R.string.mornings_title), Modifier.testTag("mornings"), action = if (mornings.size > MORNINGS_SHOWN) {
            { LabelAction(stringResource(if (all) R.string.mornings_show_less else R.string.mornings_show_all), { all = !all }) }
        } else null)
        val shown = if (all) mornings else mornings.take(MORNINGS_SHOWN)
        GroupCard(rows = shown.map { m -> @Composable {
            val key = m.alarm.toEpochMilli()
            MorningRow(m, zone, open == key) { open = if (open == key) null else key }
        } }, note = stringResource(R.string.mornings_note))
    }
}

@Composable
private fun MorningRow(m: Morning, zone: ZoneId, open: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val h24 = hour24()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val at = m.alarm.atZone(zone)
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Space.inner, vertical = 12.dp).testTag("morning:${m.alarm.toEpochMilli()}")) {
        Text(stringResource(R.string.mornings_row_title, dateText(at.toLocalDate()), ClockText.time(at.hour, at.minute, h24)),
            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Text(MorningText.line(context, m, h24, zone), style = MaterialTheme.typography.bodySmall, color = muted)
        if (open) {
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((time, what) in MorningText.steps(context, m, h24, zone)) Row {
                    Text(time, style = MaterialTheme.typography.labelMedium, color = muted, softWrap = false, modifier = Modifier.widthIn(min = 72.dp).padding(end = 8.dp))
                    Text(what, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}
