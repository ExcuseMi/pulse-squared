package io.github.excusemi.pulsesquared.ui.devices

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import io.github.excusemi.pulsesquared.watch.LastSeenPoint
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import java.util.Locale

/** The parts of "Last seen". Android-free. */
object LastSeenText {
    /** [where] the place or the coordinates (null without a position), [time] when, in the reader's [Locale]. */
    data class Line(val where: String?, val time: String)

    /** Brussels and 14:32; without a position no place; another day the date with the time. */
    fun line(p: LastSeenPoint, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault(), hour24: Boolean = true): Line {
        val t = Instant.ofEpochMilli(p.atMs).atZone(zone)
        val time = io.github.excusemi.pulsesquared.i18n.ClockText.time(t.hour, t.minute, hour24, locale)
        // Date and time each localized, joined here: the joined pattern differs between locale data versions (JDK, phone).
        val date = if (t.toLocalDate() == today) null else t.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
        return Line(p.where(), date?.let { "$it, $time" } ?: time)
    }
}

/**
 * "Last seen <place>, <time>" under a watch that is not connected, with Map (a geo: link, no map SDK). Without the
 * location permission the time only, and "Add place" asks for it in context the first time the person wants it.
 */
@Composable
fun LastSeenRow(point: LastSeenPoint) {
    val context = LocalContext.current
    var asked by remember { mutableIntStateOf(0) }
    val granted = remember(asked) { io.github.excusemi.pulsesquared.services.PhonePosition.granted(context) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { asked++ }
    LastSeenContent(
        point, granted,
        onAllow = { launcher.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)) },
        onMap = { uri ->
            runCatching {
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(uri))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        },
    )
}

@Composable
fun LastSeenContent(point: LastSeenPoint, granted: Boolean, onAllow: () -> Unit, onMap: (String) -> Unit, today: LocalDate = LocalDate.now()) {
    var explain by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().testTag("last-seen"), verticalAlignment = Alignment.CenterVertically) {
        Text(
            LastSeenText.line(point, today, locale = LocalConfiguration.current.locales[0], hour24 = io.github.excusemi.pulsesquared.i18n.hour24()).let { l ->
                l.where?.let { stringResource(R.string.device_last_seen_where, it, l.time) } ?: stringResource(R.string.device_last_seen, l.time)
            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        point.geoUri()?.let { uri -> SwTextButton(stringResource(R.string.device_map), { onMap(uri) }) }
        if (!granted && !point.hasPlace) SwTextButton(stringResource(R.string.device_add_place), { explain = true })
    }
    if (explain) {
        SwDialog(stringResource(R.string.device_remember_where), { explain = false }, confirm = stringResource(R.string.device_allow),
            onConfirm = { explain = false; onAllow() }, dismiss = stringResource(R.string.device_not_now)) {
            Text(stringResource(R.string.device_last_seen_why))
        }
    }
}
