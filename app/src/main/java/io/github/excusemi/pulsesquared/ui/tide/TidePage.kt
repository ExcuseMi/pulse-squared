package io.github.excusemi.pulsesquared.ui.tide

import io.github.excusemi.pulsesquared.services.PhonePosition
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.North
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import kotlinx.coroutines.delay
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.tide.Place
import io.github.excusemi.pulsesquared.tide.TideCurve
import io.github.excusemi.pulsesquared.tide.TideLoader
import io.github.excusemi.pulsesquared.tide.TideLocation
import io.github.excusemi.pulsesquared.tide.TideText
import io.github.excusemi.pulsesquared.tide.Waves
import io.github.excusemi.pulsesquared.ui.common.AppButton
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.LabelAction
import io.github.excusemi.pulsesquared.ui.design.Metric
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.StatRow
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.watchhealth.ValueLine
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R

/** What the Tide page can do. */
class TidePageActions(
    val refresh: () -> Unit = {},
    val choose: (TideLocation) -> Unit = {},
    val search: (String) -> Unit = {},
    val allowLocation: () -> Unit = {},
    val openWatchTide: () -> Unit = {},
    val setWatch: () -> Unit = {},
)

/**
 * The Tide page (watches with the tide face; opened from the Tide card on Today): the tide now, the curve, the waves at the sea point nearest to the phone
 * or to a chosen place, and the watch's own tide settings one row away. Loads when opened and every 30 minutes while
 * open; kept data younger than that is used as it is.
 */
@Composable
fun TidePage(onOpenWatchTide: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, onBack: (() -> Unit)? = null, viewModel: TidePageViewModel = hiltViewModel()) {
    io.github.excusemi.pulsesquared.ui.design.WhileShown(viewModel.reads)
    val ui by viewModel.ui.collectAsState()
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { viewModel.load() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        // Asked in context: the first time the page opens on Automatic without the permission.
        // The answer loads the page; until then nothing asks the phone.
        if (ui.choice == TideLocation.Automatic && !PhonePosition.granted(context) && !asked) {
            asked = true
            launcher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        } else {
            viewModel.load()
        }
        while (true) {
            delay(TideLoader.REFRESH_MS)
            viewModel.load()
        }
    }
    LaunchedEffect(Unit) {
        while (true) { now = System.currentTimeMillis(); delay(60_000) }
    }
    TidePageContent(
        ui, now,
        TidePageActions(viewModel::load, viewModel::choose, viewModel::search, { launcher.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }, onOpenWatchTide, viewModel::setWatch),
        actions,
        surf = { io.github.excusemi.pulsesquared.ui.surf.SurfSection(ui.data?.place) },
        onBack = onBack,
    )
}

@Composable
fun TidePageContent(ui: TidePageUi, nowMs: Long, on: TidePageActions, actions: @Composable RowScope.() -> Unit = {}, openLocation: Boolean = false, surf: @Composable () -> Unit = {}, onBack: (() -> Unit)? = null) {
    var picking by remember { mutableStateOf(openLocation) }
    var credit by remember { mutableStateOf(false) }
    val data = ui.data
    SwScreen(stringResource(R.string.tide_title), refreshing = ui.loading, onRefresh = on.refresh, actions = actions, onBack = onBack,
        readingLabel = stringResource(R.string.load_reading)) {
        val preset = ui.choice as? TideLocation.Preset
        GroupCard(rows = listOf {
            SwListRow(
                if (preset != null) preset.place.name else stringResource(R.string.language_automatic),
                subtitle = stringResource(if (preset != null) R.string.tide_preset_place_sub else R.string.tide_phone_location_sub),
                icon = if (preset != null) Icons.Filled.Place else Icons.Filled.MyLocation,
                iconTint = Sw.colors.tide,
                onClick = { picking = true },
            )
        }, note = data?.let { d -> sourceNote(ui, d) })
        ui.problem?.let { p ->
            InfoNote(noticeText(p), signal = true)
            if (ui.needsPermission) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(stringResource(R.string.tide_allow_location), on.allowLocation)
                AppButton(stringResource(R.string.tide_choose_place), { picking = true })
            }
        }
        if (data != null) {
            val nowSec = nowMs / 1000
            val off = data.report.utcOffsetSeconds
            val feet = io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value
            val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
            TideCurve.now(data.report.levels, nowSec)?.let { t ->
                SectionLabel(stringResource(R.string.tide_now))
                SwCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Metric(TideText.metres(t.m, feet, locale), TideText.unit(feet), modifier = Modifier.weight(1f))
                        Icon(Icons.Filled.North, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp).rotate(if (t.rising) 0f else 180f))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(if (t.rising) R.string.tide_rising else R.string.tide_falling), style = MaterialTheme.typography.titleSmall)
                    }
                    // A height needs its zero: the marine source and the station constants both give it against mean sea level.
                    Text(stringResource(R.string.tide_now_reference), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    t.nextHigh?.let { StatRow(stringResource(R.string.tide_next_high), "${TideText.clock(it.atSec, off, io.github.excusemi.pulsesquared.i18n.hour24())}  ${TideText.height(it.m, feet, locale)}") }
                    t.nextLow?.let { StatRow(stringResource(R.string.tide_next_low), "${TideText.clock(it.atSec, off, io.github.excusemi.pulsesquared.i18n.hour24())}  ${TideText.height(it.m, feet, locale)}") }
                }
                SectionLabel(stringResource(R.string.tide_next_30_hours))
                SwCard { TideChart(data.report, nowSec) }
            } ?: EmptyLine(stringResource(R.string.tide_no_sea_level))
            // Waves, swell and wind only when one of them is known: no empty section.
            if (data.report.waves != null || data.report.swell != null || data.report.wind != null) {
            SectionLabel(stringResource(R.string.tide_waves))
            SwCard {
                WaveRow(stringResource(R.string.tide_waves), data.report.waves)
                data.report.swell?.let { WaveRow(stringResource(R.string.tide_swell), it) }
                data.report.wind?.let { w ->
                    // In mph with miles chosen, as the waves follow the setting in feet.
                    val miles = io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value
                    val gusts = w.gustKmh?.let { " " + stringResource(R.string.tide_gusts, TideText.windNumber(it, miles)) } ?: ""
                    DirectionRow(stringResource(R.string.tide_wind), TideText.wind(w.speedKmh, miles) + gusts, w.fromDeg) // same in every language
                }
            }
            }
            val clock = java.time.format.DateTimeFormatter.ofPattern(io.github.excusemi.pulsesquared.i18n.ClockText.pattern(io.github.excusemi.pulsesquared.i18n.hour24()), LocalConfiguration.current.locales[0]).format(java.time.Instant.ofEpochMilli(data.fetchedAtMs).atZone(java.time.ZoneId.systemDefault()))
            Text(stringResource(R.string.tide_updated, clock, ageText(TideText.age(nowMs - data.fetchedAtMs))), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (ui.loading && ui.problem == null) {
            io.github.excusemi.pulsesquared.ui.design.LoadLine(io.github.excusemi.pulsesquared.ui.design.Load.Reading, reading = stringResource(R.string.tide_loading))
        }
        // The good surf alert, for this place.
        surf()
        LabelAction(stringResource(R.string.tide_marine_credit_line), { credit = true }, selected = false)
        GroupCard(title = stringResource(R.string.tide_on_the_watch), rows = listOfNotNull(
            ui.onWatch?.let { w -> @Composable { ValueLine(stringResource(R.string.tide_watch_shows), onWatchName(w), note = onWatchNote(w)) } },
            ui.setTo?.let { s ->
                @Composable {
                    Row(Modifier.fillMaxWidth().padding(horizontal = io.github.excusemi.pulsesquared.ui.design.Space.inner, vertical = 8.dp)) {
                        AppButton(if (ui.sending) stringResource(R.string.device_sending) else stringResource(R.string.tide_set_watch_to, s.name), on.setWatch, enabled = !ui.sending)
                    }
                }
            },
            @Composable {
                SwListRow(stringResource(R.string.tide_on_watch_title), subtitle = stringResource(R.string.tide_on_watch_sub), icon = Icons.Filled.Waves,
                    iconTint = Sw.colors.tide, opens = true, onClick = on.openWatchTide)
            },
        ), note = ui.watchMessage)
    }
    if (credit) SwDialog(stringResource(R.string.tide_marine_data), { credit = false }, confirm = stringResource(R.string.today_close), onConfirm = { credit = false }) {
        Text(stringResource(R.string.tide_marine_credit), style = MaterialTheme.typography.bodySmall)
    }
    if (picking) LocationDialog(ui, { picking = false }, on)
}

@Composable
private fun WaveRow(label: String, w: Waves?) {
    if (w == null) {
        StatRow(label, stringResource(R.string.tide_no_data))
        return
    }
    val feet = io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val height = if (feet) String.format(locale, "%.0f ft", w.heightM / 0.3048) else String.format(locale, "%.1f m", w.heightM)
    DirectionRow(label, height + (w.periodS?.let { String.format(locale, "  %.0f s", it) } ?: ""), w.fromDeg)
}

/** A value with the direction as an arrow pointing where it goes, and the compass word it comes from. */
@Composable
private fun DirectionRow(label: String, value: String, fromDeg: Double?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = SwType.value)
        if (fromDeg != null) {
            Spacer(Modifier.width(10.dp))
            val from = stringResource(R.string.tide_from_direction, compassText(fromDeg))
            Icon(Icons.Filled.North, contentDescription = from, tint = Sw.colors.tide,
                modifier = Modifier.size(18.dp).rotate((fromDeg + 180).toFloat()))
            Text(from.padEnd(8), style = SwType.value, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp))
        }
    }
}

@Composable
private fun LocationDialog(ui: TidePageUi, onDismiss: () -> Unit, on: TidePageActions) {
    var query by rememberSaveable { mutableStateOf("") }
    SwDialog(stringResource(R.string.tide_location), onDismiss, confirm = stringResource(R.string.today_close), onConfirm = onDismiss) {
        Column {
            Row(Modifier.fillMaxWidth().clickable { on.choose(TideLocation.Automatic); onDismiss() }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = ui.choice == TideLocation.Automatic, onClick = { on.choose(TideLocation.Automatic); onDismiss() })
                Text(stringResource(R.string.tide_automatic_phone_location), style = MaterialTheme.typography.bodyLarge)
            }
            (ui.choice as? TideLocation.Preset)?.let { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = true, onClick = {})
                    Text(p.place.name, style = MaterialTheme.typography.bodyLarge)
                }
            }
            Text(stringResource(R.string.tide_search_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(query, { query = it }, singleLine = true, label = { Text(stringResource(R.string.tide_town_or_beach)) }, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                AppButton(if (ui.searching) "..." else stringResource(R.string.tide_search), { on.search(query) }, enabled = !ui.searching && query.trim().length >= 2)
            }
            ui.searchProblem?.let { io.github.excusemi.pulsesquared.ui.design.ProblemText(it, tint = Sw.colors.signal) }
            ui.results.forEach { p: Place ->
                Text(p.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth()
                    .clickable { on.choose(TideLocation.Preset(p)); onDismiss() }.padding(vertical = 10.dp))
            }
        }
    }
}
