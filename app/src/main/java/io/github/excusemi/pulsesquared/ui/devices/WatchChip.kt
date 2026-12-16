package io.github.excusemi.pulsesquared.ui.devices

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.ui.battery.BatteryGlyph
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import io.github.excusemi.pulsesquared.i18n.DateText
import java.time.format.FormatStyle
import java.util.Locale

/** The short status word: the top bar has little room ("Waiting" stands for "Waiting for the watch"). */
@StringRes
fun chipText(status: WatchStatus): Int = when (status) {
    WatchStatus.CONNECTED -> R.string.battery_chip_connected
    WatchStatus.WAITING -> R.string.battery_chip_waiting
    WatchStatus.NOT_CONNECTED -> R.string.battery_chip_not_connected
}

/** When a watch was last seen, short: the time today, "yesterday", the weekday within a week, else the date. */
object SeenText {
    fun of(atMs: Long, today: LocalDate, zone: ZoneId, locale: Locale, yesterday: String, hour24: Boolean = true): String {
        val at = Instant.ofEpochMilli(atMs).atZone(zone)
        val d = at.toLocalDate()
        return when {
            d == today -> io.github.excusemi.pulsesquared.i18n.ClockText.time(at.hour, at.minute, hour24, locale)
            d == today.minusDays(1) -> yesterday
            d.isAfter(today.minusDays(7)) -> at.format(DateText.pattern(locale, DateText.WEEKDAY)).trimEnd('.')
            else -> at.format(DateText.pattern(locale, DateText.DAY_MONTH)).trimEnd('.')
        }
    }
}

/**
 * The opened watch at the start of the top bar's action row, one row: its battery (a glyph and the percentage, amber when low,
 * red when it must be charged; the H5600 family the glyph alone), then its connection (a dot and a short word; "Seen 14:05" when it is away). Without a
 * battery reading only the connection shows. A tap does [onClick]: with several watches the watch picker
 * ([WatchPickerSheet]), else the Battery page, or the Device tab without a reading.
 */
@Composable
fun WatchChip(
    status: WatchStatus,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    battery: BatteryNow? = null,
    /** When the phone last had the watch, for a watch that is not connected. */
    seenAtMs: Long? = null,
    today: LocalDate = LocalDate.now(),
    /** Several watches: how many other watches are connected (shown as "+2" in the text ink). */
    others: Int = 0,
    /** What a tap does, for a screen reader (several watches: it opens the watch picker). */
    clickLabel: String? = null,
) {
    val color = statusColor(status)
    val locale = LocalConfiguration.current.locales[0]
    val seenWhen = seenAtMs?.takeIf { status == WatchStatus.NOT_CONNECTED && it > 0 }
        ?.let { SeenText.of(it, today, ZoneId.systemDefault(), locale, stringResource(R.string.battery_chip_yesterday), io.github.excusemi.pulsesquared.i18n.hour24()) }
    val word = seenWhen?.let { stringResource(R.string.battery_chip_seen, it) } ?: stringResource(chipText(status))
    // The bar has room for one short word (a small phone at a large font cuts more); a screen reader gets the full words.
    val spoken = when {
        seenWhen != null -> stringResource(R.string.device_last_seen, seenWhen)
        status == WatchStatus.WAITING -> stringResource(R.string.device_waiting)
        else -> word
    }
    val othersSpoken = if (others > 0) androidx.compose.ui.platform.LocalContext.current.resources.getQuantityString(R.plurals.multi_others_spoken, others, others) else null
    val description = listOfNotNull(battery?.let { stringResource(R.string.battery_watch_line, io.github.excusemi.pulsesquared.battery.BatteryTexts.line(androidx.compose.ui.platform.LocalContext.current.resources, it)) }, spoken, othersSpoken).joinToString(", ")
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = clickLabel ?: stringResource(if (battery != null) R.string.battery_open_page else R.string.battery_open_device), onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 8.dp)
            .testTag("watch_chip"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (battery == null) {
            StatusLine(word, color, big = true)
            Others(others)
            return@Row
        }
        // One row: the glyph, then the connection, on the text's centre line.
        BatteryGlyph(battery, Modifier.testTag("watch_battery"), ink = MaterialTheme.colorScheme.onSurfaceVariant)
        // The level in ink ("60%"), its colour on the glyph only; the H5600's bars are the glyph alone.
        if (!battery.steps) {
            Spacer(Modifier.width(4.dp))
            Text(io.github.excusemi.pulsesquared.battery.BatteryTexts.level(androidx.compose.ui.platform.LocalContext.current.resources, battery),
                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1,
                modifier = Modifier.testTag("watch_battery_text"))
        }
        Spacer(Modifier.width(8.dp))
        StatusLine(word, color, big = true)
        Others(others)
    }
}

@Composable
private fun Others(n: Int) {
    if (n <= 0) return
    Spacer(Modifier.width(6.dp))
    Text(stringResource(R.string.multi_more_connected, n), style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.testTag("watch_chip_others"))
}

@Composable
private fun StatusLine(word: String, color: androidx.compose.ui.graphics.Color, big: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(if (big) 8.dp else 6.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(if (big) 6.dp else 5.dp))
        Text(word, style = if (big) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1,
            modifier = Modifier.testTag("watch_status_text"))
    }
}
