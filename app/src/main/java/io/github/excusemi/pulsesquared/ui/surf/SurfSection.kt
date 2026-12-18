package io.github.excusemi.pulsesquared.ui.surf

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.surf.NotifyAt
import io.github.excusemi.pulsesquared.surf.SurfAlertPlan
import io.github.excusemi.pulsesquared.surf.SurfText
import io.github.excusemi.pulsesquared.surf.SurfWindow
import io.github.excusemi.pulsesquared.surf.TideDirection
import io.github.excusemi.pulsesquared.surf.TidePhase
import io.github.excusemi.pulsesquared.tide.Place
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.SettingTimeRow
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwChip
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import java.time.Instant
import java.time.ZoneOffset
import io.github.excusemi.pulsesquared.i18n.DateText

/** The Tide tab's Surf card for the place it shows. */
@Composable
fun SurfSection(place: Place?, viewModel: SurfViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsState()
    LaunchedEffect(place) { viewModel.show(place) }
    // Shown again (back to the tab, the app in front): an old forecast is read again ([SurfViewModel.FORECAST_MS]).
    androidx.lifecycle.compose.LifecycleResumeEffect(place) { viewModel.resumed(); onPauseOrDispose { } }
    if (place != null) SurfSectionContent(ui, viewModel.actions)
}

/**
 * The good surf alert (off by default): the tide phases, rising or falling, the lowest waves and the hours, and when the
 * one watch notification goes out; the next good windows at this spot.
 */
@Composable
fun SurfSectionContent(ui: SurfUi, on: SurfActions) {
    val w = recentWords()
    val h24 = hour24()
    val minClock: (Int) -> String = { m -> ClockText.time(m / 60, m % 60, h24) }
    val p = ui.prefs
    val rows = mutableListOf<@Composable () -> Unit>()
    rows += {
        val sub = when {
            ui.onHere -> SurfText.prefsLine(p, w, minClock)
            ui.alert.on && ui.alert.spot != null -> stringResource(R.string.surf_alert_on_for, ui.alert.spot.name)
            else -> stringResource(R.string.surf_alert_sub)
        }
        SettingSwitchRow(RowText(stringResource(R.string.surf_alert), sub), ui.onHere, on.setOn)
    }
    if (ui.onHere) {
        rows += {
            ChipRow(stringResource(R.string.surf_tide_phase)) {
                TidePhase.entries.forEach { ph ->
                    SwChip(SurfText.phase(ph, w).replaceFirstChar { it.uppercase() }, ph in p.phases) {
                        val next = if (ph in p.phases) p.phases - ph else p.phases + ph
                        if (next.isNotEmpty()) on.setPrefs(p.copy(phases = next))
                    }
                }
            }
        }
        rows += {
            ChipRow(stringResource(R.string.surf_tide_going)) {
                listOf(TideDirection.RISING to R.string.surf_dir_rising, TideDirection.FALLING to R.string.surf_dir_falling, TideDirection.EITHER to R.string.surf_dir_either)
                    .forEach { (d, label) -> SwChip(stringResource(label), p.direction == d) { on.setPrefs(p.copy(direction = d)) } }
            }
        }
        rows += {
            ChipRow(stringResource(R.string.surf_lowest_waves)) {
                SwChip(stringResource(R.string.surf_waves_any), p.minWaveM == null) { on.setPrefs(p.copy(minWaveM = null)) }
                WAVE_STEPS.forEach { m -> SwChip(SurfText.metres(m, w), p.minWaveM == m) { on.setPrefs(p.copy(minWaveM = m)) } }
            }
        }
        rows += { SettingTimeRow(RowText(stringResource(R.string.surf_from)), p.fromMin / 60 to p.fromMin % 60) { hh, mm -> on.setPrefs(p.copy(fromMin = hh * 60 + mm)) } }
        rows += { SettingTimeRow(RowText(stringResource(R.string.surf_to)), p.toMin / 60 to p.toMin % 60) { hh, mm -> on.setPrefs(p.copy(toMin = hh * 60 + mm)) } }
        rows += {
            val options = listOf(
                stringResource(R.string.surf_notify_evening, minClock(SurfAlertPlan.EVENING_MIN)),
                stringResource(R.string.surf_notify_morning, minClock(SurfAlertPlan.MORNING_MIN)),
            )
            SettingChoiceRow(RowText(stringResource(R.string.surf_notify)), options, p.notify.ordinal) { on.setPrefs(p.copy(notify = NotifyAt.entries[it])) }
        }
        rows += {
            io.github.excusemi.pulsesquared.ui.patterns.PatternChoiceRow(stringResource(R.string.bz_pattern), ui.patterns, p.pattern,
                androidx.compose.ui.Modifier.testTag(SURF_PATTERN_TAG)) { on.setPrefs(p.copy(pattern = it ?: io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL)) }
        }
    }
    ui.next?.let { next -> rows += { NextWindows(next, ui.offsetSeconds) } }
    GroupCard(title = stringResource(R.string.surf_title), rows = rows)
}

private val WAVE_STEPS = listOf(0.5, 1.0, 1.5, 2.0)

@Composable
private fun ChipRow(title: String, chips: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 10.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
    }
}

@Composable
private fun NextWindows(next: List<SurfWindow>, offsetSeconds: Int) {
    val w = recentWords()
    val h24 = hour24()
    val locale = LocalConfiguration.current.locales[0]
    val off = ZoneOffset.ofTotalSeconds(offsetSeconds)
    val clock: (Long) -> String = { s -> Instant.ofEpochSecond(s).atOffset(off).let { ClockText.time(it.hour, it.minute, h24, locale) } }
    val day = DateText.pattern(locale, DateText.WEEKDAY_DAY_MONTH)
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.surf_next_windows), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        if (next.isEmpty()) {
            Text(stringResource(R.string.surf_no_window), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        next.take(MAX_SHOWN).forEach { win ->
            Text(stringResource(R.string.surf_window_on_day, day.format(Instant.ofEpochSecond(win.startSec).atOffset(off)), SurfText.window(win, w, clock)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private const val MAX_SHOWN = 4

/** The good surf alert's Alert pattern row. */
const val SURF_PATTERN_TAG = "surf-pattern"
