package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.excusemi.pulsesquared.time.TimeAccuracy
import io.github.excusemi.pulsesquared.time.TimeSource
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.time.TimeSourceSettings
import io.github.excusemi.pulsesquared.time.TimeSyncRecord
import io.github.excusemi.pulsesquared.ui.design.StatRow
import io.github.excusemi.pulsesquared.ui.design.SwChip
import io.github.excusemi.pulsesquared.ui.design.TextDialog
import io.github.excusemi.pulsesquared.ui.watchhealth.ValueLine
import java.time.Instant
import java.time.ZoneId
import io.github.excusemi.pulsesquared.i18n.DateText

/** The Time page's source rows: internet time or the phone (a choice of two), and a time server of one's own. */
@Composable
fun TimeSourceRows(settings: TimeSourceSettings, onChange: (TimeSourceSettings) -> Unit) {
    Text(stringResource(R.string.time_source), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    // The second choice goes to a line of its own when both do not fit (Dutch at a large font size).
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SwChip(stringResource(R.string.time_source_ntp), settings.source == TimeSource.NTP) { onChange(settings.copy(source = TimeSource.NTP)) }
        SwChip(stringResource(R.string.time_source_phone), settings.source == TimeSource.PHONE) { onChange(settings.copy(source = TimeSource.PHONE)) }
    }
    if (settings.source == TimeSource.NTP) {
        var editing by remember { mutableStateOf(false) }
        ValueLine(stringResource(R.string.time_ntp_server), settings.server.ifEmpty { stringResource(R.string.time_ntp_server_none) },
            note = stringResource(R.string.time_ntp_server_note)) { editing = true }
        if (editing) {
            val bad = stringResource(R.string.time_ntp_server_bad)
            TextDialog(stringResource(R.string.time_ntp_server), settings.server, number = false,
                check = { if (TimeSourceSettings.isValid(it)) null else bad },
                onConfirm = { onChange(settings.copy(server = TimeSourceSettings.serverOf(it))); editing = false },
                onDismiss = { editing = false })
        }
    }
}

/** "Set from internet time, 1:03 PM", "Set from the phone, 1:03 PM", or "Not set yet". */
@Composable
internal fun lastSentText(last: TimeSyncRecord?): String {
    if (last == null) return stringResource(R.string.time_last_sent_never)
    val whenText = lastSetWhen(last)
    return when (last.source) {
        TimeSource.PHONE -> stringResource(R.string.time_last_sent_phone, whenText)
        TimeSource.NTP -> stringResource(R.string.time_last_sent_ntp, whenText)
    }
}

/** "Last set: +35 ms against the phone's clock"; null unless the last set was internet time. */
@Composable
internal fun lastSentDetail(last: TimeSyncRecord?): String? =
    last?.takeIf { it.source == TimeSource.NTP }?.let { stringResource(R.string.time_detail_last, signed(it.offsetMs)) }

/** "1:40 PM" today, "24 Nov, 1:40 PM" before, "never" for a watch that was not set yet. */
@Composable
internal fun lastSetWhen(last: TimeSyncRecord?): String {
    if (last == null) return stringResource(R.string.time_last_sent_never)
    val zone = ZoneId.systemDefault()
    val at = Instant.ofEpochMilli(last.atMs).atZone(zone)
    val today = java.time.LocalDate.now(zone)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val clock = io.github.excusemi.pulsesquared.i18n.ClockText.time(at.hour, at.minute, io.github.excusemi.pulsesquared.i18n.hour24(), locale)
    return if (at.toLocalDate() == today) clock else at.format(DateText.pattern(locale, DateText.DAY_MONTH)) + ", " + clock
}

private fun signed(ms: Long): String = if (ms > 0) "+$ms" else ms.toString()

const val ACCURACY_TAG = "time-accuracy"

/** "Set at 13:17 from internet time", or "Not set yet". */
@Composable
internal fun accuracyText(last: TimeSyncRecord?): String {
    if (last == null) return stringResource(R.string.time_last_sent_never)
    return if (last.source == TimeSource.PHONE) stringResource(R.string.time_accuracy_phone, lastSetWhen(last))
    else stringResource(R.string.time_accuracy_ntp, lastSetWhen(last))
}

/** Above this worst case the Time pages say the watch may be off; below it the precision is not worth a line. */
internal const val OFF_SHOWN_MS = 1_000L

/** The Last set group of the Time pages: when and from where; a line only when it may be off by more than [OFF_SHOWN_MS]. */
@Composable
internal fun AccuracyGroup(last: TimeSyncRecord?) {
    GroupCard(Modifier.testTag(ACCURACY_TAG), title = stringResource(R.string.time_accuracy_section), rows = listOf { CardBlock {
        Text(accuracyText(last), style = MaterialTheme.typography.bodyMedium)
        val bound = last?.let { TimeAccuracy.boundMs(it) }
        if (bound != null && bound > OFF_SHOWN_MS) {
            val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
            Text(stringResource(R.string.time_accuracy_off, TimeAccuracy.seconds(bound, locale)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } })
}
