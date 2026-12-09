package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.LinkHealth
import io.github.excusemi.pulsesquared.session.LinkOutages
import io.github.excusemi.pulsesquared.theme.Sw
import java.time.LocalDate
import java.time.ZoneId

const val LINK_STATUS_TAG = "link-status"
const val LINK_DAY_TAG = "link-day"

/**
 * The watch header's connection line: "Connected", "Reconnecting since 02:59" while the app gets a kept watch back,
 * "Not connected since 22:10" otherwise (without a known start only the words).
 */
@Composable
fun LinkStatusText(connected: Boolean, modifier: Modifier = Modifier, watch: String? = null, text: String = linkStatusNow(connected, watch)) {
    // Colour on the dot only, the words in ink.
    androidx.compose.foundation.layout.Row(modifier, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.size(LINK_DOT).clip(androidx.compose.foundation.shape.CircleShape)
            .background(if (connected) Sw.colors.steps else Sw.colors.signal))
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(LINK_DOT_GAP))
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag(LINK_STATUS_TAG),
        )
    }
}

/** The dot before the connection words and the space after it, for a line that measures what fits beside them. */
val LINK_DOT = 6.dp
val LINK_DOT_GAP = 5.dp

/** The words of [LinkStatusText] now: "Connected", "Reconnecting since 02:59", "Not connected since 22:10". */
@Composable
fun linkStatusNow(connected: Boolean, watch: String? = null): String {
    val context = LocalContext.current
    remember { LinkOutages.ensureLoaded(context) }
    val allOutages by LinkOutages.all.collectAsState()
    val byWatch by LinkOutages.byWatch.collectAsState()
    // Several watches: the outages of the watch shown (the opened one), each watch its own.
    val outages = remember(allOutages, byWatch, watch) {
        LinkOutages.listFor(watch ?: io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context), LinkOutages.firstWatch(context), allOutages, byWatch)
    }
    val kept by KeepConnected.kept.collectAsState()
    val bluetoothOn = remember(connected) {
        runCatching {
            context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.state?.let { it == android.bluetooth.BluetoothAdapter.STATE_ON }
        }.getOrNull()
    }
    // Kept: the shown watch's own setting (several watches); a watch that connects when it asks is never "Reconnecting".
    val keptShown = DeviceRows.keptShown(kept, io.github.excusemi.pulsesquared.session.ScreenWatch.opened(),
        sync = { io.github.excusemi.pulsesquared.session.WatchRoles.isSync(it) })
    return linkStatusText(LinkHealth.status(connected, outages, keptShown, bluetoothOn))
}

@Composable
fun linkStatusText(status: LinkHealth.Status, today: LocalDate = LocalDate.now()): String {
    val since = when (status) {
        is LinkHealth.Status.Reconnecting -> status.sinceMs
        is LinkHealth.Status.NotConnected -> status.sinceMs
        LinkHealth.Status.Connected -> null
    }?.let { LinkHealth.sinceText(it, today, ZoneId.systemDefault(), LocalConfiguration.current.locales[0], io.github.excusemi.pulsesquared.i18n.hour24()) }
    return when (status) {
        LinkHealth.Status.Connected -> stringResource(R.string.device_connected)
        is LinkHealth.Status.Reconnecting -> since?.let { stringResource(R.string.link_status_reconnecting, it) } ?: stringResource(R.string.link_status_reconnecting_now)
        is LinkHealth.Status.NotConnected -> since?.let { stringResource(R.string.link_status_down_since, it) } ?: stringResource(R.string.device_not_connected)
    }
}

/** "5 h", "2 h 5 min", "25 min". */
@Composable
fun linkDurationText(ms: Long): String {
    val (h, m) = LinkHealth.hoursMinutes(ms)
    return when {
        h == 0L -> stringResource(R.string.link_duration_min, m.toInt())
        m == 0L -> stringResource(R.string.link_duration_h, h.toInt())
        else -> stringResource(R.string.link_duration_h_min, h.toInt(), m.toInt())
    }
}

/** The Watches page's line under a kept watch: "Disconnected 3 times today, longest 5 h", or that there were none. */
@Composable
fun LinkDayLine(modifier: Modifier = Modifier, nowMs: Long = System.currentTimeMillis(), watch: String? = null) {
    val context = LocalContext.current
    remember { LinkOutages.ensureLoaded(context) }
    val allOutages by LinkOutages.all.collectAsState()
    val byWatch by LinkOutages.byWatch.collectAsState()
    // Several watches: the outages of the watch shown (the opened one), each watch its own.
    val outages = remember(allOutages, byWatch, watch) {
        LinkOutages.listFor(watch ?: io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context), LinkOutages.firstWatch(context), allOutages, byWatch)
    }
    val day = LinkHealth.day(outages, nowMs, ZoneId.systemDefault())
    val text = if (day.count == 0) stringResource(R.string.link_day_none)
    else pluralStringResource(R.plurals.link_day_count, day.count, day.count, linkDurationText(day.longestMs))
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
        modifier = modifier.testTag(LINK_DAY_TAG))
}

/** When a kept watch's card offers the connection notification: it dropped its link often today and the notification is off. Pure. */
object LinkTips {
    /** Drops today from which the card says so. */
    const val DROPS = 3

    fun show(dropsToday: Int, notificationOn: Boolean): Boolean = !notificationOn && dropsToday >= DROPS
}

/**
 * The one-line tip on a kept watch's card (under its "Disconnected 3 times today") when it dropped its link [LinkTips.DROPS] times or more today and the
 * connection notification is off: keep the app running, with a tap that turns the notification on. Nothing otherwise.
 */
@Composable
fun LinkTip(modifier: Modifier = Modifier, nowMs: Long = System.currentTimeMillis(), watch: String? = null) {
    val context = LocalContext.current
    remember { LinkOutages.ensureLoaded(context) }
    val allOutages by LinkOutages.all.collectAsState()
    val byWatch by LinkOutages.byWatch.collectAsState()
    val on by io.github.excusemi.pulsesquared.session.ConnectionNotificationSetting.on.collectAsState()
    val outages = remember(allOutages, byWatch, watch) {
        LinkOutages.listFor(watch ?: io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context), LinkOutages.firstWatch(context), allOutages, byWatch)
    }
    val drops = LinkHealth.day(outages, nowMs, ZoneId.systemDefault()).count
    if (LinkTips.show(drops, on)) LinkTipContent(drops, modifier) {
        io.github.excusemi.pulsesquared.session.ConnectionNotificationSetting.set(context, true)
    }
}

@Composable
fun LinkTipContent(drops: Int, modifier: Modifier = Modifier, onTurnOn: () -> Unit) {
    androidx.compose.foundation.layout.Row(modifier.testTag(LINK_TIP_TAG), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(stringResource(R.string.link_tip), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f))
        io.github.excusemi.pulsesquared.ui.design.SwTextButton(stringResource(R.string.link_tip_turn_on), onTurnOn)
    }
}

const val LINK_TIP_TAG = "link-tip"

/** Pure helpers of the Watch tab rows. */
object DeviceRows {
    /**
     * Whether the shown watch keeps its link: one watch at a time any kept watch (as before); several watches the
     * opened watch's own setting, never for a watch that connects when it asks.
     */
    fun keptShown(kept: Set<String>, opened: String?, sync: (String) -> Boolean): Boolean {
        if (opened == null) return kept.isNotEmpty()
        if (sync(opened)) return false
        return opened.uppercase() in kept.map { it.uppercase() }
    }
}
