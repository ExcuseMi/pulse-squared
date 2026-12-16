package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AlarmOff
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.NotificationsPaused
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Timelapse
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.alarms.TIMER_QUICK_MIN
import io.github.excusemi.pulsesquared.ui.alarms.timerMinSec
import io.github.excusemi.pulsesquared.ui.alarms.timerQuickTag
import io.github.excusemi.pulsesquared.ui.catalog.catalogStrings
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import io.github.excusemi.pulsesquared.ui.design.SwTile
import io.github.excusemi.pulsesquared.ui.design.SwTileChoice
import io.github.excusemi.pulsesquared.ui.design.SwTilePanel
import io.github.excusemi.pulsesquared.ui.design.SwTileRoutineLine
import io.github.excusemi.pulsesquared.ui.design.TileKind
import io.github.excusemi.pulsesquared.ui.design.TimeDialog
import java.time.LocalTime
import org.avmedia.gshockapi.model.Alarm
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** The bottom sheet with a drag handle around [WatchControlsContent]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatchControlsModal(ui: WatchControlsUi, events: WatchControlsEvents, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        WatchControlsContent(ui, events)
    }
}

/** The tiles of Watch controls, in the order of the grid. */
enum class ControlTile { TIMER, ALARM, PAUSE, SOUND, LIGHT, LIGHT_DURATION, FACE, TEST, SYNC }

/** The narrowest a tile's column gets before the grid takes fewer per row (never fewer than 4). */
private val TILE_MIN_WIDTH = 80.dp

/**
 * The sheet as a grid of tiles, like the phone's quick settings: an icon, a short label and its state. A switch (watch
 * sound, auto light) switches on a tap; a tile with choices (timer, alarm, pause, light duration, face) opens them in a
 * panel right under its row, one at a time (a second tap or another tile closes it); Test buzz and Sync run at once. A
 * long press opens the setting's own page. Without a watch the watch's tiles are faded and one line says why; the
 * alarm's day and the pause are the phone's own and stay on.
 */
@Composable
fun WatchControlsContent(ui: WatchControlsUi, events: WatchControlsEvents = WatchControlsEvents(), modifier: Modifier = Modifier,
    initiallyOpen: ControlTile? = null) {
    val enabled = ui.connected
    var open by rememberSaveable { mutableStateOf(initiallyOpen) }
    val tiles = listOfNotNull(
        ControlTile.TIMER.takeIf { ui.hasTimer }, ControlTile.ALARM, ControlTile.PAUSE,
        ControlTile.SOUND.takeIf { ui.sound != null }, ControlTile.LIGHT.takeIf { ui.light != null },
        ControlTile.LIGHT_DURATION.takeIf { ui.lightDuration != null }, ControlTile.FACE.takeIf { ui.face != null },
        ControlTile.TEST, ControlTile.SYNC,
    )
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.gutter).padding(bottom = 24.dp)
        .animateContentSize().testTag(WATCH_CONTROLS_TAG), verticalArrangement = Arrangement.spacedBy(Space.row)) {
        Column(Modifier.padding(bottom = 4.dp)) {
            Text(stringResource(R.string.wc_title), style = MaterialTheme.typography.titleLarge)
            if (!enabled) Text(stringResource(R.string.wc_not_connected), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp).testTag(WATCH_CONTROLS_WHY_TAG))
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val perRow = (maxWidth / TILE_MIN_WIDTH).toInt().coerceIn(4, 6)
            Column(verticalArrangement = Arrangement.spacedBy(Space.row)) {
                tiles.chunked(perRow).forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { t ->
                            Box(Modifier.weight(1f)) {
                                ControlTileView(t, ui, events, enabled, open == t) { open = if (open == t || !t.hasOptions) null else t }
                            }
                        }
                        repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                    open?.takeIf { it in row }?.let { t ->
                        SwTilePanel(Modifier.testTag(watchControlsPanelTag(t))) { ControlPanel(t, ui, events, enabled) }
                    }
                }
            }
        }
    }
}

/** A tap opens the tile's choices (else it switches or runs, and closes the open panel). */
private val ControlTile.hasOptions get() = when (this) {
    ControlTile.TIMER, ControlTile.ALARM, ControlTile.PAUSE, ControlTile.LIGHT_DURATION, ControlTile.FACE -> true
    ControlTile.SOUND, ControlTile.LIGHT, ControlTile.TEST, ControlTile.SYNC -> false
}

/** One tile: its icon, label, state and what a tap does; [tapped] opens or closes its panel (or closes another one). */
@Composable
private fun ControlTileView(t: ControlTile, ui: WatchControlsUi, events: WatchControlsEvents, enabled: Boolean, expanded: Boolean, tapped: () -> Unit) {
    val pageLabel = stringResource(R.string.wc_open_page)
    val on = stringResource(R.string.on)
    val off = stringResource(R.string.off)
    fun word(b: Boolean?) = b?.let { if (it) on else off }
    @Composable
    fun tile(icon: ImageVector, label: String, state: String?, kind: TileKind, tag: String, active: Boolean = false, tileEnabled: Boolean = true,
             routine: String? = null, run: () -> Unit = {}, onLong: (() -> Unit)? = null, stateLines: Int = 1) =
        SwTile(icon, label, onClick = { tapped(); run() }, modifier = Modifier.fillMaxWidth().testTag(tag), state = state, kind = kind, active = active,
            enabled = tileEnabled, expanded = expanded, badge = routine != null, note = routine, onLongClick = onLong, onLongClickLabel = pageLabel,
            stateLines = stateLines)
    when (t) {
        ControlTile.TIMER -> tile(Icons.Filled.Timer, stringResource(R.string.alarms_timer_section), ui.timer?.let { timerMinSec(it) }, TileKind.OPTIONS,
            WATCH_CONTROLS_TIMER_TAG, onLong = events.openTimer)
        ControlTile.ALARM -> {
            val a = ui.alarm
            val state = when {
                a == null -> stringResource(R.string.wc_alarm_none_short)
                a.wake?.skipped != null -> stringResource(R.string.wc_skipped_short)
                else -> a.time
            }
            tile(if (a?.on == true) Icons.Filled.Alarm else Icons.Filled.AlarmOff, stringResource(R.string.wc_tile_alarm), state, TileKind.OPTIONS,
                WATCH_CONTROLS_ALARM_TAG, active = a?.on == true, onLong = events.openAlarms)
        }
        ControlTile.PAUSE -> tile(Icons.Filled.NotificationsPaused, stringResource(R.string.wc_tile_pause),
            ui.pausedUntil?.let { stringResource(R.string.wc_until, it) }, TileKind.OPTIONS, WATCH_CONTROLS_PAUSE_TAG,
            active = ui.pausedUntil != null, onLong = events.openNotifications)
        ControlTile.SOUND -> ui.sound?.let { s ->
            tile(if (s.on == false) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.wc_tile_sound),
                word(s.on), TileKind.TOGGLE, WATCH_CONTROLS_SOUND_TAG, active = s.on == true, tileEnabled = enabled && s.on != null, routine = s.line,
                run = { s.on?.let { events.onSound(!it) } }, onLong = events.openSound)
        }
        ControlTile.LIGHT -> ui.light?.let { s ->
            tile(Icons.Filled.LightMode, stringResource(R.string.wc_tile_light), word(s.on), TileKind.TOGGLE, WATCH_CONTROLS_LIGHT_TAG,
                active = s.on == true, tileEnabled = enabled && s.on != null, routine = s.line,
                run = { s.on?.let { events.onLight(!it) } }, onLong = events.openLight)
        }
        ControlTile.LIGHT_DURATION -> ui.lightDuration?.let { d ->
            tile(Icons.Filled.Timelapse, stringResource(R.string.wc_tile_light_duration), d.values.firstOrNull { it.first == d.value }?.second,
                TileKind.OPTIONS, WATCH_CONTROLS_LIGHT_DURATION_TAG, onLong = events.openLight)
        }
        ControlTile.FACE -> ui.face?.let { f ->
            // The Custom face with what it shows ("Custom (Heart rate)"), over two lines at most.
            tile(Icons.Filled.Watch, stringResource(R.string.wc_tile_face), catalogStrings().face(f.value, f.item),
                TileKind.OPTIONS, WATCH_CONTROLS_FACE_TAG, routine = f.line.takeIf { f.routine != null }, onLong = events.openFace, stateLines = 2)
        }
        ControlTile.TEST -> tile(Icons.Filled.Vibration, stringResource(R.string.wc_test_buzz), if (ui.testing) stringResource(R.string.wc_sending) else null,
            TileKind.ACTION, WATCH_CONTROLS_TEST_TAG, active = ui.testing, tileEnabled = enabled && !ui.testing, run = events.onTestBuzz)
        ControlTile.SYNC -> tile(Icons.Filled.Sync, stringResource(R.string.wc_tile_sync), null, TileKind.ACTION, WATCH_CONTROLS_SYNC_TAG,
            tileEnabled = enabled, run = events.onSync)
    }
}

/** The choices of the open tile [t]. */
@Composable
private fun ControlPanel(t: ControlTile, ui: WatchControlsUi, events: WatchControlsEvents, enabled: Boolean) {
    when (t) {
        ControlTile.TIMER -> Choices {
            TIMER_QUICK_MIN.forEach { m ->
                SwTileChoice(stringResource(R.string.alarms_timer_quick_min, m), { if (ui.timer != m * 60) events.onTimer(m * 60) },
                    Modifier.testTag(timerQuickTag(m)), selected = ui.timer == m * 60, enabled = enabled)
            }
            SwTileChoice(stringResource(R.string.wc_timer_other), events.openTimer, Modifier.testTag(WATCH_CONTROLS_TIMER_OTHER_TAG))
        }
        ControlTile.ALARM -> AlarmPanel(ui.alarm, enabled, events)
        ControlTile.PAUSE -> {
            val until = ui.pausedUntil
            if (until != null) PanelLine(stringResource(R.string.wc_paused_until, until))
            Choices {
                if (until == null) {
                    SwTileChoice(stringResource(R.string.wc_pause_hour), events.onPauseHour, Modifier.testTag(WATCH_CONTROLS_PAUSE_HOUR_TAG))
                    SwTileChoice(stringResource(R.string.wc_pause_morning), events.onPauseMorning, Modifier.testTag(WATCH_CONTROLS_PAUSE_MORNING_TAG))
                } else SwTileChoice(stringResource(R.string.wc_resume), events.onResume, Modifier.testTag(WATCH_CONTROLS_RESUME_TAG))
            }
        }
        ControlTile.LIGHT_DURATION -> ui.lightDuration?.let { d ->
            Choices {
                d.values.forEach { (v, word) ->
                    SwTileChoice(word, { if (d.value != v) events.onLightDuration(v) }, Modifier.testTag(watchControlsLightDurationTag(v)),
                        selected = d.value == v, enabled = enabled)
                }
            }
        }
        ControlTile.FACE -> ui.face?.let { f -> FacePanel(f, enabled, events) }
        ControlTile.SOUND, ControlTile.LIGHT, ControlTile.TEST, ControlTile.SYNC -> Unit
    }
}

/** The faces side by side (the Custom face with what it shows), the one shown selected; kept by a routine: its line and a way to it first. */
@Composable
private fun FacePanel(f: ControlFace, enabled: Boolean, events: WatchControlsEvents) {
    val strings = catalogStrings()
    val routine = f.routine
    if (routine != null && f.line != null) SwTileRoutineLine(f.line) {
        SwTextButton(stringResource(R.string.wc_open_routine), { events.openRoutine(routine.id) }, Modifier.testTag(WATCH_CONTROLS_ROUTINE_TAG))
    }
    Choices {
        f.values.forEach { v ->
            SwTileChoice(strings.face(v, f.item) ?: v.toString(), { if (f.value != v) events.onFace(v) }, Modifier.testTag(watchControlsFaceTag(v)),
                selected = f.value == v, enabled = enabled)
        }
    }
}

@Composable
private fun Choices(content: @Composable () -> Unit) =
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun PanelLine(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))

/**
 * The alarm's choices: its time and day with its switch (the whole alarm), Skip for its next day (skipped: Undo), another
 * time on that day only (a wake-up alarm, through the time dialog), and all alarms.
 */
@Composable
private fun AlarmPanel(a: ControlAlarm?, enabled: Boolean, events: WatchControlsEvents) {
    val w = a?.wake
    val next = w?.next
    val skipped = w?.skipped
    var picking by remember { mutableStateOf(false) }
    val label = stringResource(R.string.wc_tile_alarm)
    if (a == null) PanelLine(stringResource(R.string.wc_alarm_none))
    else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("${a.time} · ${a.line}", style = MaterialTheme.typography.bodyMedium, maxLines = 2, modifier = Modifier.weight(1f))
        Switch(checked = a.on, onCheckedChange = { events.onAlarm(it) }, enabled = enabled,
            modifier = Modifier.semantics { contentDescription = label }.testTag(WATCH_CONTROLS_ALARM_SWITCH_TAG))
    }
    if (w != null && skipped != null) PanelLine(dayWord(skipped, w.today, R.string.wc_skipped_today, R.string.wc_skipped_tomorrow, R.string.wc_skipped_day))
    Choices {
        if (w != null && skipped != null) SwTileChoice(stringResource(R.string.sg_undo), { events.onUndoSkip(skipped) }, Modifier.testTag(WATCH_CONTROLS_UNDO_SKIP_TAG))
        else if (w != null && next != null && a?.on == true) SwTileChoice(dayWord(next, w.today, R.string.wc_skip_today, R.string.wc_skip_tomorrow, R.string.wc_skip_day),
            { events.onSkip(next) }, Modifier.testTag(WATCH_CONTROLS_SKIP_TAG))
        if (w != null && next != null) SwTileChoice(dayWord(next, w.today, R.string.wc_once_today, R.string.wc_once_tomorrow, R.string.wc_once_day),
            { picking = true }, Modifier.testTag(WATCH_CONTROLS_ONCE_TAG))
        SwTileChoice(stringResource(R.string.wc_all_alarms), events.openAlarms, Modifier.testTag(WATCH_CONTROLS_OPEN_ALARMS_TAG))
    }
    if (picking && w != null && next != null) TimeDialog(w.time.hour, w.time.minute, { h, m -> picking = false; events.onOnce(next, LocalTime.of(h, m)) }, { picking = false })
}
