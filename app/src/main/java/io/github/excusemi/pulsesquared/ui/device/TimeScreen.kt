package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.time.ReferenceClock
import io.github.excusemi.pulsesquared.time.TimeSource
import io.github.excusemi.pulsesquared.time.TimeSourceSettings
import io.github.excusemi.pulsesquared.time.TimeSyncRecord
import io.github.excusemi.pulsesquared.time.TimeSyncStatus
import io.github.excusemi.pulsesquared.time.WatchTime
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.time.TimeAction
import io.github.excusemi.pulsesquared.ui.time.TimeViewModel
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** "From the phone, last set 1:40 PM", or "From the phone, not set yet": the Time row's line on the Device tab. */
@Composable
internal fun timeLine(source: TimeSourceSettings, last: TimeSyncRecord?): String =
    stringResource(if (last == null) R.string.device_time_line_never else R.string.device_time_line,
        stringResource(if (source.source == TimeSource.NTP) R.string.device_time_from_internet else R.string.device_time_from_phone),
        lastSetWhen(last))

/** The Time page: the clock the watch should read, when it was last set, "Send time now", and where the time comes from. */
@Composable
fun TimeScreen(onBack: () -> Unit) {
    val time: TimeViewModel = hiltViewModel()
    io.github.excusemi.pulsesquared.ui.design.WhileShown(time.reads)
    val s by time.state.collectAsState()
    val context = LocalContext.current
    var timeSource by remember { mutableStateOf(LocalDataStorage.getTimeSource(context)) }
    val lastAll by TimeSyncStatus.last.collectAsState()
    val lastByWatch by TimeSyncStatus.byWatch.collectAsState()
    val lastSync = TimeSyncStatus.shown(lastByWatch, lastAll)
    val scope = rememberCoroutineScope()
    // What a sync adds to the time: a solar time.
    val extraMs = s.timeOffset
    // The reference clock: asked again when the page opens with an internet time older than a minute, read every second.
    val reference by androidx.compose.runtime.produceState(ReferenceClock(extraMs), timeSource, extraMs) {
        val watchTime = WatchTime.source ?: return@produceState
        value = watchTime.reference(extraMs)
        launch { watchTime.refresh(WatchTime.SCREEN_AGE_MS) }
        while (true) {
            delay(1_000)
            value = watchTime.reference(extraMs)
        }
    }
    TimeContent(timeSource, lastSync, s.isSendingTime, onBack, connected = io.github.excusemi.pulsesquared.ui.design.LocalWatchConnected.current,
        onSendTime = { time.onAction(TimeAction.SendTimeToWatch) }, onTimeSource = { chosen ->
        timeSource = chosen
        TimeSourceChoice.changed.value = chosen
        scope.launch { LocalDataStorage.setTimeSource(context, chosen) }
    }, reference = reference)
}

/** The time source chosen on the Time page in this run of the app, so the Device tab's row follows it at once. */
internal object TimeSourceChoice {
    val changed = MutableStateFlow<TimeSourceSettings?>(null)
}

@Composable
fun TimeContent(
    source: TimeSourceSettings,
    last: TimeSyncRecord?,
    sending: Boolean = false,
    onBack: () -> Unit = {},
    /** The watch is connected: without it "Send time now" is off and says why. */
    connected: Boolean = true,
    onSendTime: () -> Unit = {},
    onTimeSource: (TimeSourceSettings) -> Unit = {},
    /** The clock to hold the watch next to. */
    reference: ReferenceClock = ReferenceClock(),
    /** The phone's clock (a fixed one in a picture). */
    nowMs: () -> Long = System::currentTimeMillis,
) {
    val internet = source.source == TimeSource.NTP
    SwScreen(stringResource(R.string.device_time), onBack = onBack) {
        GroupCard(rows = listOf({ CardBlock { ReferenceClockBlock(reference, nowMs) } }, { CardBlock {
            Text(stringResource(if (internet) R.string.device_time_note_internet else R.string.device_time_note), style = MaterialTheme.typography.bodyMedium)
        } }, {
            SwListRow(stringResource(R.string.device_send_time), subtitle = when {
                    sending -> stringResource(R.string.device_sending)
                    !connected -> stringResource(R.string.device_send_time_away)
                    else -> null
                },
                icon = Icons.Filled.Schedule, onClick = onSendTime.takeIf { !sending && connected }, modifier = Modifier.testTag(SEND_TIME_TAG))
        }))
        AccuracyGroup(last)
        // Where the time comes from, shown plainly: internet time or the phone, a server of one's own, and the
        // milliseconds (the round trip of internet time, how far the phone's clock is off, the last set).
        GroupCard(title = stringResource(R.string.time_source_section), rows = listOf { CardBlock {
            TimeSourceRows(source, onTimeSource)
            listOfNotNull(referenceDetail(reference), lastSentDetail(last)).forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } })
    }
}
