package io.github.excusemi.pulsesquared.ui.tide

import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.tide.Extreme
import io.github.excusemi.pulsesquared.tide.Level
import io.github.excusemi.pulsesquared.tide.TideCurve
import io.github.excusemi.pulsesquared.tide.TideText
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.StatRow
import io.github.excusemi.pulsesquared.ui.design.SwCard
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

const val TIDE_CARD_TAG = "today-tide"

/** Today's high and low waters. Pure. */
object TideToday {
    /** The extremes of [levels] on [day], in the place's own time ([offsetSec] from UTC). */
    fun of(levels: List<Level>, offsetSec: Int, day: LocalDate): List<Extreme> =
        TideCurve.extremes(levels).filter { Instant.ofEpochSecond(it.atSec).atOffset(ZoneOffset.ofTotalSeconds(offsetSec)).toLocalDate() == day }
}

/**
 * The Tide card on Today (watches with tide): today's highs and lows; a tap opens the full tide page. It never asks for
 * the location: without one it says to open the page.
 */
@Composable
fun TideTodayCard(onOpen: () -> Unit, viewModel: TidePageViewModel = hiltViewModel(key = "today-tide")) {
    io.github.excusemi.pulsesquared.ui.design.WhileShown(viewModel.reads)
    val ui by viewModel.ui.collectAsState()
    LaunchedEffect(Unit) { viewModel.load() }
    val data = ui.data
    val today = data?.let { d -> java.time.Instant.now().atOffset(ZoneOffset.ofTotalSeconds(d.report.utcOffsetSeconds)).toLocalDate() }
    TideTodayContent(data?.let { d -> TideToday.of(d.report.levels, d.report.utcOffsetSeconds, today!!) }, data?.report?.utcOffsetSeconds ?: 0, data?.place?.name?.let { if (it == io.github.excusemi.pulsesquared.tide.TideLocationRule.PHONE) ((ui.nearestLine as? io.github.excusemi.pulsesquared.tide.Nearest.Station)?.name ?: stringResource(R.string.tide_place_phone)) else it }, onOpen)
}

/** The next high or low water of the same place, for the small tide card; null while it is not known. */
@Composable
fun tideNextNow(viewModel: TidePageViewModel = hiltViewModel(key = "today-tide")): io.github.excusemi.pulsesquared.ui.today.TideNext? {
    io.github.excusemi.pulsesquared.ui.design.WhileShown(viewModel.reads)
    val ui by viewModel.ui.collectAsState()
    LaunchedEffect(Unit) { viewModel.load() }
    val report = ui.data?.report ?: return null
    return tideNextOf(TideCurve.extremes(report.levels), report.utcOffsetSeconds, Instant.now().epochSecond)
}

/** The first of [extremes] after [nowSec], in the words the card shows: the time as the app's clock setting has it. */
@Composable
internal fun tideNextOf(extremes: List<Extreme>, offsetSec: Int, nowSec: Long): io.github.excusemi.pulsesquared.ui.today.TideNext? {
    val next = extremes.filter { it.atSec > nowSec }.minByOrNull { it.atSec } ?: return null
    return io.github.excusemi.pulsesquared.ui.today.TideNext(TideText.clock(next.atSec, offsetSec, io.github.excusemi.pulsesquared.i18n.hour24()), next.high,
        TideText.height(next.m, io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value, androidx.compose.ui.platform.LocalConfiguration.current.locales[0]))
}

/** [extremes]: today's; null: not known yet (no place, no data). */
@Composable
fun TideTodayContent(extremes: List<Extreme>?, offsetSec: Int, place: String?, onOpen: () -> Unit = {}, hour24: Boolean = io.github.excusemi.pulsesquared.i18n.hour24()) {
    SwCard(Modifier.testTag(TIDE_CARD_TAG), onClick = onOpen) {
        SectionLabel(place?.let { stringResource(R.string.rt_tide_today_at, it) } ?: stringResource(R.string.rt_tide_today), dot = Sw.colors.tide, icon = androidx.compose.material.icons.Icons.Filled.Waves)
        when {
            extremes == null -> Text(stringResource(R.string.rt_tide_open), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            extremes.isEmpty() -> Text(stringResource(R.string.tide_no_sea_level), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> extremes.forEach { e ->
                StatRow(stringResource(if (e.high) R.string.rt_tide_high else R.string.rt_tide_low), "${TideText.clock(e.atSec, offsetSec, hour24)}  ${TideText.height(e.m, io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value, androidx.compose.ui.platform.LocalConfiguration.current.locales[0])}")
            }
        }
    }
}
