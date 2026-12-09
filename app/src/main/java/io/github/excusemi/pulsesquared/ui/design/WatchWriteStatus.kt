package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.di.appEntry
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

const val WATCH_WRITE_STATUS_TAG = "watch-write-status"

/** What waits for the watch, by name (empty: something, name not known); null: nothing waits. [lastAt]: the last confirmed write. */
data class WatchWriteState(val waiting: List<String>? = null, val lastAt: Long? = null)

/**
 * The one status of watch writes, on every page that writes watch settings: "Waiting for the watch: <what>" while a
 * change waits for it, else "On the watch 4:46 PM" (its last confirmed write), else nothing. [ids]: the waiting
 * changes this page speaks of (the queue's ids); null: all of the watch's.
 */
@Composable
fun WatchWriteStatus(ids: ((String) -> Boolean)? = null, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val queue = remember { runCatching { context.appEntry().catalog().queue }.getOrNull() } ?: return
    val watch = io.github.excusemi.pulsesquared.session.ScreenWatch.key()
    // The watch's waiting changes and its last write, loaded into the queue's flows once.
    remember(watch) { queue.of(watch); queue.lastDoneOf(watch) }
    val all by queue.waiting.collectAsState()
    val last by queue.lastDone.collectAsState()
    val waiting = all[watch].orEmpty().keys.filter { ids?.invoke(it) ?: true }
    val names = waiting.mapNotNull { queuedName(it) }.distinct()
    val lastAt = last[watch]
    WatchWriteStatusLine(WatchWriteState(names.takeIf { waiting.isNotEmpty() }, lastAt), modifier)
}

/** A waiting change's name: a catalog setting's title, or the list it is (world cities, alarms, ...); null: not known. */
@Composable
private fun queuedName(id: String): String? = SettingsCatalog.find(id)?.let { io.github.excusemi.pulsesquared.ui.catalog.catalogStrings().title(it) } ?: when {
    id == io.github.excusemi.pulsesquared.worldtime.WorldTime.QUEUE_ID -> stringResource(R.string.worldtime_title)
    id == io.github.excusemi.pulsesquared.watchmodes.WatchModes.QUEUE_ID -> stringResource(R.string.watchmodes_title)
    id == io.github.excusemi.pulsesquared.ui.alarms.WatchAlarms.QUEUE_ID -> stringResource(R.string.alarms_title)
    id.startsWith("workout_screens_") -> stringResource(R.string.workoutscreens_title)
    id.startsWith("timer_name_") -> stringResource(R.string.alarms_timer_section)
    else -> null
}

/** The line itself, for the pages and their screenshots: a small mark, the words in ink. */
@Composable
fun WatchWriteStatusLine(state: WatchWriteState, modifier: Modifier = Modifier) {
    val text = when {
        state.waiting != null -> if (state.waiting.isEmpty()) stringResource(R.string.write_waiting)
            else stringResource(R.string.write_waiting_what, state.waiting.joinToString())
        // "Set on the watch at 20:54" today, "Set on the watch on Mon 3 Dec, 20:54" before.
        state.lastAt != null -> if (Instant.ofEpochMilli(state.lastAt).atZone(ZoneId.systemDefault()).toLocalDate() == LocalDate.now())
            stringResource(R.string.write_on_watch, whenText(state.lastAt)) else stringResource(R.string.write_on_watch_day, whenText(state.lastAt))
        else -> return
    }
    Row(modifier.padding(horizontal = 4.dp, vertical = 2.dp).testTag(WATCH_WRITE_STATUS_TAG), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (state.waiting != null) Icons.Filled.Schedule else Icons.Filled.CheckCircle, contentDescription = null, Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** "4:46 PM" today, "Mon 3 Dec, 4:46 PM" before. */
@Composable
private fun whenText(at: Long): String {
    val zone = ZoneId.systemDefault()
    val t = Instant.ofEpochMilli(at).atZone(zone)
    val time = io.github.excusemi.pulsesquared.i18n.ClockText.time(t.hour, t.minute, io.github.excusemi.pulsesquared.i18n.hour24())
    if (t.toLocalDate() == LocalDate.now(zone)) return time
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    return t.format(io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale, io.github.excusemi.pulsesquared.i18n.DateText.WEEKDAY_DAY_MONTH)) + ", " + time
}
