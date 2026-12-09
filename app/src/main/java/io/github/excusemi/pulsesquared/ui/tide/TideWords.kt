package io.github.excusemi.pulsesquared.ui.tide

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.tide.Age
import io.github.excusemi.pulsesquared.tide.LevelFrom
import io.github.excusemi.pulsesquared.tide.Nearest
import io.github.excusemi.pulsesquared.tide.OnWatch
import io.github.excusemi.pulsesquared.tide.TideData
import io.github.excusemi.pulsesquared.tide.TideNotice
import io.github.excusemi.pulsesquared.tide.TideText
import java.time.Instant
import java.time.ZoneId
import io.github.excusemi.pulsesquared.i18n.DateText

/** The words for the Android-free tide values ([Age], [TideNotice], [Nearest], [OnWatch], compass), shared by both tide screens. */
@Composable
fun ageText(a: Age): String = when (a.unit) {
    Age.Unit.NOW -> stringResource(R.string.tide_age_now)
    Age.Unit.MINUTES -> pluralStringResource(R.plurals.tide_age_minutes, a.n.toInt(), a.n.toInt())
    Age.Unit.HOURS -> pluralStringResource(R.plurals.tide_age_hours, a.n.toInt(), a.n.toInt())
    Age.Unit.DAYS -> pluralStringResource(R.plurals.tide_age_days, a.n.toInt(), a.n.toInt())
}

@Composable
fun noticeText(n: TideNotice): String = when (n) {
    is TideNotice.NoNetwork -> n.kept?.let { stringResource(R.string.tide_no_network_kept, ageText(it)) } ?: stringResource(R.string.tide_no_network)
    is TideNotice.SourceDown -> stringResource(R.string.tide_source_down, n.detail) + " " +
        (n.kept?.let { stringResource(R.string.tide_showing_kept, ageText(it)) } ?: stringResource(R.string.tide_try_later))
    is TideNotice.NoSeaNearby -> stringResource(R.string.tide_no_sea, io.github.excusemi.pulsesquared.utils.Distance.whole(n.km, io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value))
    TideNotice.NoPermission -> stringResource(R.string.tide_no_permission)
    TideNotice.NoPosition -> stringResource(R.string.tide_no_position)
}

@Composable
fun nearestText(n: Nearest): String = when (n) {
    is Nearest.Station -> stringResource(R.string.tide_nearest_station, n.name, io.github.excusemi.pulsesquared.utils.Distance.whole(n.km, io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value))
    // No coordinates: "no station nearby" is what matters, the sea point's distance is in the line after it.
    is Nearest.SeaPoint -> stringResource(R.string.tide_no_station_within, io.github.excusemi.pulsesquared.utils.Distance.whole(n.withinKm, io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value))
    is Nearest.None -> stringResource(R.string.tide_no_station_within, io.github.excusemi.pulsesquared.utils.Distance.whole(n.withinKm, io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value))
}

/**
 * What the sea level is from: "Tide from Oostende, 11 km. Waves for open sea, 16 km away.", or without a station
 * "No tide station within 50 km. Estimate for open sea, 16 km away."
 */
@Composable
fun sourceNote(ui: TidePageUi, d: TideData): String {
    val from = ui.levelFrom
    val parts = if (from is LevelFrom.Station) {
        val km = d.distanceKm.toInt()
        listOf(stringResource(R.string.tide_from_station, from.name, io.github.excusemi.pulsesquared.utils.Distance.whole(from.km, io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value)),
            stringResource(if (TideText.inland(d)) R.string.tide_waves_inland else R.string.tide_waves_sea_point, io.github.excusemi.pulsesquared.utils.Distance.whole(km, io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value)))
    } else {
        listOfNotNull(ui.nearestLine?.let { nearestText(it) }, seaPointText(d))
    }
    return parts.joinToString(". ") + "."
}

/** "Estimate for open sea, 7 km away", or the inland line with the distance. */
@Composable
fun seaPointText(d: TideData): String {
    val km = d.distanceKm.toInt()
    return stringResource(if (TideText.inland(d)) R.string.tide_inland else R.string.tide_sea_point, io.github.excusemi.pulsesquared.utils.Distance.whole(km, io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value))
}

/** "N", "NNE", ... in the language of the page. */
@Composable
fun compassText(deg: Double): String = stringResource(R.string.tide_compass).split(' ')[io.github.excusemi.pulsesquared.tide.SeaPoint.compassIndex(deg)]

@Composable
fun onWatchName(w: OnWatch): String = when (val s = w.shown) {
    is OnWatch.Shown.Named -> s.name
    OnWatch.Shown.NotRead -> stringResource(R.string.tide_not_read_yet)
    // A port sent to the watch's app slot that this app kept no record of (another app): which app sent it does not
    // matter to the person, only that it is a port sent earlier.
    OnWatch.Shown.Unknown -> stringResource(if (w.from == OnWatch.From.OtherApp) R.string.tide_sent_earlier else R.string.tide_unknown)
    is OnWatch.Shown.PresetPort -> stringResource(R.string.tide_preset_port, s.port)
    is OnWatch.Shown.OwnPoint -> stringResource(R.string.tide_own_point_n, s.n)
}

/** "From this app, since 25 Nov 10:45" under the name the watch shows. */
@Composable
fun onWatchNote(w: OnWatch): String? {
    val from = when (val f = w.from) {
        null -> null
        OnWatch.From.SentNotRead -> stringResource(R.string.tide_from_sent_not_read)
        OnWatch.From.ThisApp -> stringResource(R.string.tide_from_this_app)
        OnWatch.From.OtherApp -> null
        OnWatch.From.Stored -> stringResource(R.string.tide_from_stored)
        is OnWatch.From.OwnPoint -> stringResource(R.string.tide_from_own_point, f.n)
        is OnWatch.From.Value -> stringResource(R.string.tide_from_value, f.v)
    }
    val locale = LocalConfiguration.current.locales[0]
    val since = w.sinceMs?.let { stringResource(R.string.tide_since, sinceText(it, locale, io.github.excusemi.pulsesquared.i18n.hour24())) }
    return listOfNotNull(from, since).joinToString(", ").takeIf { it.isNotEmpty() }?.replaceFirstChar { it.titlecase(locale) }
}

internal fun sinceText(atMs: Long, locale: java.util.Locale, hour24: Boolean = true): String =
    DateText.withTime(locale, DateText.DAY_MONTH, hour24).format(Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault()))
