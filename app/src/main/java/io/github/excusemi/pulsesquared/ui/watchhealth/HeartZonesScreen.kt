package io.github.excusemi.pulsesquared.ui.watchhealth

import androidx.compose.material.icons.outlined.Info
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.LibraryNames
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.ChoiceDialog
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.health.history.ZoneBar
import io.github.excusemi.pulsesquared.zones.HeartZones
import io.github.excusemi.pulsesquared.zones.MaxSource
import io.github.excusemi.pulsesquared.zones.ZoneMethod
import io.github.excusemi.pulsesquared.zones.ZoneTimes
import io.github.excusemi.pulsesquared.zones.ZonesExplained
import org.avmedia.gshockapi.io.ActivityModels

/** Watch > Workouts on the watch > Heart rate zones. */
@Composable
fun HeartZonesScreen(onBack: () -> Unit, onOpenMax: () -> Unit = {}, viewModel: HeartZonesViewModel = hiltViewModel()) {
    io.github.excusemi.pulsesquared.ui.design.WhileShown(viewModel.reads)
    val ui by viewModel.ui.collectAsState()
    HeartZonesContent(ui, viewModel.events, onBack, onOpenMax)
}

/**
 * The zones, how they are made (method, highest heart rate and where it comes from, resting heart rate for the
 * reserve), each zone's bpm; with a live heart rate a target zone per workout and the workout followed from the app.
 * The highest heart rate is set in one place, Profile and goals: its row here says it and opens it ([onOpenMax]).
 */
@Composable
internal fun HeartZonesContent(ui: ZonesUi, events: ZonesEvents, onBack: () -> Unit, onOpenMax: () -> Unit = {}) {
    var picker by remember { mutableStateOf<String?>(null) }
    val zones = ui.zones
    var about by remember { mutableStateOf(false) }
    // What a zone is, behind the info mark: the zones themselves come first.
    if (about) io.github.excusemi.pulsesquared.ui.design.SwDialog(stringResource(R.string.zones_title), { about = false }, confirm = stringResource(R.string.ok), onConfirm = { about = false }) {
        Text(stringResource(
            if (ui.settings.method == ZoneMethod.RESERVE) R.string.zones_explain_reserve else R.string.zones_explain_percent,
            ZonesExplained.percent(1), ZonesExplained.percent(2) - ZonesExplained.percent(1), ZonesExplained.percent(HeartZones.COUNT),
        ), style = MaterialTheme.typography.bodyMedium)
    }
    SwScreen(stringResource(R.string.zones_title), onBack = onBack, refreshing = ui.reading, readingLabel = stringResource(R.string.load_reading),
        actions = {
            androidx.compose.material3.IconButton(onClick = { about = true }, modifier = Modifier.testTag(ZONES_ABOUT_TAG)) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.Info, contentDescription = stringResource(R.string.zones_about))
            }
        }) {
        if (zones != null) {
            GroupCard(title = stringResource(R.string.zones_yours), rows = (HeartZones.COUNT downTo 1).map<Int, @Composable () -> Unit> { z ->
                {
                    val r = zones.range(z)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).testTag("zone-row-$z"), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(Sw.colors.zone(z)))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.zones_zone_n, z), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(ZONE_NAMES[z - 1]) + ", " + stringResource(R.string.zones_share, ZonesExplained.percent(z), ZonesExplained.percent(z + 1)), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(stringResource(R.string.zones_bpm_range, r.first, r.last), style = SwType.value)
                    }
                }
            })
        } else {
            InfoNote(stringResource(R.string.zones_need_max))
        }
        GroupCard(title = stringResource(R.string.zones_made_from), rows = listOfNotNull<@Composable () -> Unit>(
            { ValueLine(stringResource(R.string.zones_method), methodName(ui.settings.method)) { picker = "method" } },
            { ValueLine(stringResource(R.string.zones_max), zones?.let { stringResource(R.string.zones_bpm, it.max) } ?: stringResource(R.string.zones_unknown), note = stringResource(R.string.zones_max_link, maxNote(ui)),
                modifier = Modifier.testTag(ZONES_MAX_TAG), onClick = onOpenMax) },
            if (ui.settings.method == ZoneMethod.RESERVE) {
                { ValueLine(stringResource(R.string.zones_rest), ui.facts.rest?.let { stringResource(R.string.zones_bpm, it) } ?: stringResource(R.string.zones_unknown), note = stringResource(if (zones?.rest != null) R.string.zones_rest_note else R.string.zones_rest_missing)) }
            } else null,
        ))
        when (ui.live) {
            true -> if (zones != null) LiveSection(ui, events) { picker = it }
            false, null -> {
                // A watch without a live heart rate: nothing to say here (the watch alerts its zone itself); unknown: connect once.
                if (ui.live == null) InfoNote(stringResource(R.string.zones_live_unknown))
                // Without a live heart rate there is no workout to follow from the phone (it only polled the watch every
                // minute for a rough heart rate). A run started before stays visible only to stop it.
                if (zones != null && ui.running != null) WorkoutRun(ui, events, pick = { picker = it }, fromHistory = true)
            }
        }
    }
    val close = { picker = null }
    when {
        picker == "method" -> ChoiceDialog(stringResource(R.string.zones_method), ZoneMethod.entries.map { methodName(it) }, ui.settings.method.ordinal, { close(); events.onMethod(ZoneMethod.entries[it]) }, close)
        picker?.startsWith("target:") == true -> {
            val code = picker!!.removePrefix("target:").toInt()
            val options = listOf(stringResource(R.string.zones_target_none)) + (1..HeartZones.COUNT).map { stringResource(R.string.zones_zone_n, it) }
            ChoiceDialog(LibraryNames.activity(ActivityModels.H5600, code), options, ui.settings.targets[code] ?: 0, { close(); events.onTarget(code, it.takeIf { z -> z > 0 }) }, close)
        }
        picker == "start" -> ChoiceDialog(stringResource(R.string.zones_start_which), ui.activities.map { LibraryNames.activity(ActivityModels.H5600, it) }, -1, { close(); events.onStart(ui.activities[it]) }, close)
    }
}

/** Target zones per workout, and a workout followed from the app (the watch does not say live that one runs). */
@Composable
private fun LiveSection(ui: ZonesUi, events: ZonesEvents, pick: (String) -> Unit) {
    GroupCard(title = stringResource(R.string.zones_targets), note = stringResource(R.string.zones_targets_note), rows = ui.activities.map<Int, @Composable () -> Unit> { code ->
        { ValueLine(LibraryNames.activity(ActivityModels.H5600, code), ui.settings.targets[code]?.let { stringResource(R.string.zones_zone_n, it) } ?: stringResource(R.string.zones_target_none)) { pick("target:$code") } }
    })
    WorkoutRun(ui, events, pick, fromHistory = false)
}

const val ZONE_LIVE_MARK_TAG = "zone-live-mark"

/**
 * The workout followed from the app: its start, or while it runs the heart rate, the time per zone and Stop.
 * [fromHistory]: the watch has no live heart rate, the heart rate comes from the history read every minute.
 */
@Composable
private fun WorkoutRun(ui: ZonesUi, events: ZonesEvents, pick: (String) -> Unit, fromHistory: Boolean) {
    val run = ui.running
    Column(Modifier.fillMaxWidth().testTag("zone-live"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (run == null) {
            InfoNote(stringResource(if (fromHistory) R.string.zones_start_note_history else R.string.zones_start_note))
            SwButton(stringResource(R.string.zones_start), { pick("start") }, kind = ButtonKind.FILLED)
        } else {
            val name = LibraryNames.activity(ActivityModels.H5600, run.activity)
            val zone = run.zone?.takeIf { it in 1..HeartZones.COUNT }
            val now = run.bpm?.let { b -> if (zone != null) stringResource(R.string.zones_now, b, zone) else stringResource(R.string.zones_now_below, b) }
                ?: stringResource(R.string.zones_waiting_hr)
            Text(name + (run.target?.let { ", " + stringResource(R.string.zones_target_n, it) } ?: ""), style = MaterialTheme.typography.titleMedium)
            // The words in ink, the zone's colour on a dot beside them.
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (run.bpm != null && zone != null) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(Sw.colors.zone(zone)).testTag(ZONE_LIVE_MARK_TAG))
                    Spacer(Modifier.width(8.dp))
                }
                Text(now, style = SwType.value, color = if (run.bpm != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (run.time.total > 0) {
                ZoneBar(run.time, 12.dp)
                Text((1..HeartZones.COUNT).joinToString("  ") { "$it: " + ZoneTimes.minutes(run.time.of(it)) }, style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (fromHistory) InfoNote(stringResource(R.string.zones_every_minute))
            SwButton(stringResource(R.string.zones_stop), events.onStop)
        }
    }
}

@Composable
private fun methodName(m: ZoneMethod): String = stringResource(if (m == ZoneMethod.RESERVE) R.string.zones_method_reserve else R.string.zones_method_percent)

@Composable
private fun maxNote(ui: ZonesUi): String {
    val z = ui.zones ?: return stringResource(R.string.zones_need_max)
    return when (z.maxSource) {
        MaxSource.OWN -> stringResource(R.string.zones_max_from_own)
        MaxSource.WATCH -> stringResource(R.string.zones_max_from_watch)
        MaxSource.AGE -> stringResource(R.string.zones_max_from_age, 220 - z.max)
    }
}

private val ZONE_NAMES = listOf(R.string.zones_name_1, R.string.zones_name_2, R.string.zones_name_3, R.string.zones_name_4, R.string.zones_name_5)

const val ZONES_ABOUT_TAG = "zones-about"
/** The highest heart rate's row: a link to Profile and goals. */
const val ZONES_MAX_TAG = "zones-max"
