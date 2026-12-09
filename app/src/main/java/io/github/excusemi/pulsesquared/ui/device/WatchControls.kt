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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.Category
import io.github.excusemi.pulsesquared.catalog.CategoryIcon
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.Present
import io.github.excusemi.pulsesquared.catalog.Section
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.notifications.NotificationPause
import io.github.excusemi.pulsesquared.ui.alarms.TIMER_SETTING
import io.github.excusemi.pulsesquared.ui.alarms.TIMER_QUICK_MIN
import io.github.excusemi.pulsesquared.ui.alarms.dayName
import io.github.excusemi.pulsesquared.ui.alarms.timerMinSec
import io.github.excusemi.pulsesquared.ui.alarms.timerQuickTag
import io.github.excusemi.pulsesquared.ui.catalog.CategoryViewModel
import io.github.excusemi.pulsesquared.ui.catalog.SetBy
import io.github.excusemi.pulsesquared.ui.catalog.catalogStrings
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import io.github.excusemi.pulsesquared.ui.design.SwTile
import io.github.excusemi.pulsesquared.ui.design.SwTileChoice
import io.github.excusemi.pulsesquared.ui.design.SwTilePanel
import io.github.excusemi.pulsesquared.ui.design.SwTileRoutineLine
import io.github.excusemi.pulsesquared.ui.design.TileKind
import io.github.excusemi.pulsesquared.ui.design.TimeDialog
import io.github.excusemi.pulsesquared.ui.routines.rememberHandChange
import io.github.excusemi.pulsesquared.watchface.FaceNames
import io.github.excusemi.pulsesquared.wakeup.OneOff
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakePlanner
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import io.github.excusemi.pulsesquared.wakeup.WakeUpStore
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.avmedia.gshockapi.model.Alarm

/**
 * A wake-up alarm's own day: the date of its next wake-up ([next], null: none planned), a day skipped before it
 * ([skipped], undo), today, and the time its next wake-up starts from in the time dialog.
 */
data class ControlWake(val next: LocalDate?, val skipped: LocalDate?, val today: LocalDate, val time: LocalTime, val name: String = "")

/** The next alarm as the sheet shows it: its time, what it is ("Sat · Wake-up alarm"), on or off; [wake]: a wake-up alarm's day. */
data class ControlAlarm(val time: String, val line: String, val on: Boolean, val wake: ControlWake? = null)

/** A switch of the sheet: on or off (null: not read yet) and the routine that keeps it (its line "By routine X"). */
data class ControlSwitch(val on: Boolean?, val line: String? = null, val routine: SetBy? = null)

/**
 * The face choice: the faces this watch offers, the one it shows (null: not read), the routine that keeps it and the
 * Custom face's item (null: not read), said with it ("Custom (Heart rate)").
 */
data class ControlFace(val values: List<Any>, val value: Any?, val line: String? = null, val routine: SetBy? = null, val item: Any? = null)

/** A choice of chips (light duration): its values with their words, the one set (null: not read). */
data class ControlChoice(val values: List<Pair<Any, String>>, val value: Any?)

/** What Watch controls shows; a part that is null has no tile (the watch has none, or it is not known yet). */
data class WatchControlsUi(
    val connected: Boolean,
    /** The watch has a countdown timer. */
    val hasTimer: Boolean = true,
    /** Its start time in seconds; null: not read yet. */
    val timer: Int? = null,
    /** Null: no alarm at all. */
    val alarm: ControlAlarm? = null,
    /** Notifications to the watch are paused until this time ("23:15"); null: not paused. */
    val pausedUntil: String? = null,
    val sound: ControlSwitch? = null,
    val light: ControlSwitch? = null,
    val lightDuration: ControlChoice? = null,
    val face: ControlFace? = null,
    /** The test buzz is on its way. */
    val testing: Boolean = false,
)

/** The changes (each written at once, the same way as on its own page) and the links to each setting's own page. */
class WatchControlsEvents(
    val onTimer: (Int) -> Unit = {},
    val onAlarm: (Boolean) -> Unit = {},
    /** Skips the wake-up alarm on this date (a one-off day without it). */
    val onSkip: (LocalDate) -> Unit = {},
    /** Takes the skip of this date back. */
    val onUndoSkip: (LocalDate) -> Unit = {},
    /** Another time on this date only (a one-off day). */
    val onOnce: (LocalDate, LocalTime) -> Unit = { _, _ -> },
    val onPauseHour: () -> Unit = {},
    val onPauseMorning: () -> Unit = {},
    val onResume: () -> Unit = {},
    val onSound: (Boolean) -> Unit = {},
    val onLight: (Boolean) -> Unit = {},
    val onLightDuration: (Any) -> Unit = {},
    val onFace: (Any) -> Unit = {},
    val onTestBuzz: () -> Unit = {},
    val onSync: () -> Unit = {},
    val openTimer: () -> Unit = {},
    val openAlarms: () -> Unit = {},
    val openNotifications: () -> Unit = {},
    val openSound: () -> Unit = {},
    val openLight: () -> Unit = {},
    val openFace: () -> Unit = {},
    val openRoutine: (String) -> Unit = {},
)

/** Where each tile of Watch controls leads (a long press): the setting's own page (the sheet is only a shortcut). */
class WatchControlsLinks(
    val timer: () -> Unit = {},
    val alarms: () -> Unit = {},
    val notifications: () -> Unit = {},
    val sound: () -> Unit = {},
    val watchSettings: () -> Unit = {},
    val routine: (String) -> Unit = {},
    /** Sync now: the same read as the sync button of Today. */
    val sync: () -> Unit = {},
)

const val WATCH_CONTROLS_ACTION_TAG = "top-watch-controls"
const val WATCH_CONTROLS_TAG = "watch-controls"
const val WATCH_CONTROLS_WHY_TAG = "watch-controls-why"
// The tiles.
const val WATCH_CONTROLS_TIMER_TAG = "watch-controls-timer"
const val WATCH_CONTROLS_ALARM_TAG = "watch-controls-alarm"
const val WATCH_CONTROLS_PAUSE_TAG = "watch-controls-pause"
const val WATCH_CONTROLS_SOUND_TAG = "watch-controls-sound"
const val WATCH_CONTROLS_LIGHT_TAG = "watch-controls-light"
const val WATCH_CONTROLS_LIGHT_DURATION_TAG = "watch-controls-light-duration"
const val WATCH_CONTROLS_FACE_TAG = "watch-controls-face"
const val WATCH_CONTROLS_TEST_TAG = "watch-controls-test"
const val WATCH_CONTROLS_SYNC_TAG = "watch-controls-sync"

// In the panels.
const val WATCH_CONTROLS_TIMER_OTHER_TAG = "watch-controls-timer-other"
const val WATCH_CONTROLS_ALARM_SWITCH_TAG = "watch-controls-alarm-switch"
const val WATCH_CONTROLS_SKIP_TAG = "watch-controls-skip"
const val WATCH_CONTROLS_UNDO_SKIP_TAG = "watch-controls-undo-skip"
const val WATCH_CONTROLS_ONCE_TAG = "watch-controls-once"
const val WATCH_CONTROLS_OPEN_ALARMS_TAG = "watch-controls-open-alarms"
const val WATCH_CONTROLS_PAUSE_HOUR_TAG = "watch-controls-pause-hour"
const val WATCH_CONTROLS_PAUSE_MORNING_TAG = "watch-controls-pause-morning"
const val WATCH_CONTROLS_RESUME_TAG = "watch-controls-resume"
const val WATCH_CONTROLS_ROUTINE_TAG = "watch-controls-routine"

/** The panel of choices under a tile's row. */
fun watchControlsPanelTag(tile: ControlTile) = "watch-controls-panel:${tile.name.lowercase()}"
fun watchControlsFaceTag(value: Any) = "watch-controls-face:$value"
fun watchControlsLightDurationTag(value: Any) = "watch-controls-light-duration:$value"

/** The search key of Watch controls: its result opens the sheet, and so does every key that starts with it. */
const val WATCH_CONTROLS_SEARCH_KEY = "device/watch_controls"

/** A search result asked for the sheet; the main screens open it. */
object WatchControlsOpen {
    private val _asked = MutableStateFlow(false)
    val asked: StateFlow<Boolean> = _asked

    fun ask() { _asked.value = true }
    fun consumed() { _asked.value = false }
}

/**
 * One key per view model of the sheet. A key shared by two view model classes makes each get replace (and clear) the
 * other on every recomposition: the new one reads the watch again, its state changes, the sheet recomposes, and the
 * sound switch flickers while a tap's write is cancelled with the cleared view model.
 */
internal object WatchControlsKeys {
    const val CATEGORY = "watch-controls-category"
    const val SOUND = "watch-controls-sound"
    const val ALARMS = "watch-controls-alarms"
    const val TEST = "watch-controls-test"

    /** In the order the sheet asks for them. */
    val ALL = listOf(CATEGORY, SOUND, ALARMS, TEST)
}

/** Sync now from Watch controls: Today runs its own sync once it shows. */
object SyncNowAsk {
    private val _asked = MutableStateFlow(false)
    val asked: StateFlow<Boolean> = _asked

    fun ask() { _asked.value = true }
    fun consumed() { _asked.value = false }
}

private val LIGHT_IDS = listOf("auto_light", "classic_auto_light")
private val LIGHT_DURATION_IDS = listOf("light_duration", "classic_light_duration")

/** The catalog settings of the sheet, read and written together as one category. */
internal val WATCH_CONTROLS = Category("watch_controls", "", "", CategoryIcon.WATCH, "accent", listOf(
    Section("controls", "", (listOf(TIMER_SETTING) + LIGHT_IDS + LIGHT_DURATION_IDS + FaceNames.FACE + FaceNames.ITEM).mapNotNull { SettingsCatalog.find(it) }),
), generic = false)

/**
 * Watch controls, from the top bar of every tab: the timer, the next alarm (skip its day, another time once), a pause
 * of notifications to the watch, the watch sound, the light and the face, a test buzz and a sync, each with its state
 * and written at once through its own page's way. Its view models live while it is open.
 */
@Composable
fun WatchControlsSheet(connected: Boolean, links: WatchControlsLinks, onDismiss: () -> Unit) = SheetViewModels {
    val context = LocalContext.current
    val cat: CategoryViewModel = hiltViewModel(key = WatchControlsKeys.CATEGORY)
    val sound: io.github.excusemi.pulsesquared.ui.watchhealth.NotificationSettingsViewModel = hiltViewModel(key = WatchControlsKeys.SOUND)
    val test: io.github.excusemi.pulsesquared.testnotification.TestNotificationViewModel = hiltViewModel(key = WatchControlsKeys.TEST)
    LaunchedEffect(Unit) { cat.open(WATCH_CONTROLS); test.refresh() }
    val ui by cat.ui.collectAsState()
    val soundUi by sound.ui.collectAsState()
    val testUi by test.ui.collectAsState()
    val pausedUntil by NotificationPause.until.collectAsState()

    // The timer: only while the watch is there (no queued write), as on its page.
    val timer = SettingsCatalog.find(TIMER_SETTING)
    val hasTimer = timer != null && Present.of(timer, ui.context, SettingsCatalog.globalRules(timer)).visible

    // Auto light and the face, with the routine that keeps each (a change by hand asks once, as on their page).
    fun visible(ids: List<String>) = ids.mapNotNull { SettingsCatalog.find(it) }.firstOrNull { Present.of(it, ui.context, SettingsCatalog.globalRules(it)).visible }
    val light = visible(LIGHT_IDS)
    val lightHand = rememberHandChange(light?.let { ui.setBy[it.id] }, listOf(light?.id ?: LIGHT_IDS.first()))
    val duration = visible(LIGHT_DURATION_IDS)
    val face = SettingsCatalog.find("watch_face")?.takeIf { Present.of(it, ui.context, SettingsCatalog.globalRules(it)).visible }
    val faceHand = rememberHandChange(face?.let { ui.setBy[it.id] }, listOf("watch_face"))

    // The watch sound: the Watch alerts switch of its page, kept by the routine Watch sound.
    val soundIds = io.github.excusemi.pulsesquared.conditions.WatchSound.SETTINGS
    val soundHand = rememberHandChange(soundIds.firstNotNullOfOrNull { ui.setBy[it] }, soundIds.toList())
    val canSound = io.github.excusemi.pulsesquared.ui.watchhealth.canSound()
    val canVibrate = io.github.excusemi.pulsesquared.ui.watchhealth.canVibrate()
    val soundOn = soundUi.sounds?.let { io.github.excusemi.pulsesquared.ui.watchhealth.WatchAlerts.shown(it, canSound, canVibrate).on }

    // The next alarm: a wake-up alarm while one is on (they set the watch's own), else the watch's own.
    var revision by remember { mutableIntStateOf(0) }
    val wake = remember(revision) { runCatching { nextWake(context) }.getOrNull() }
    val own = if (wake?.managed == true) null else rememberOwnAlarm()
    val saveWake: (WakeAlarm) -> Unit = { a -> io.github.excusemi.pulsesquared.ui.alarms.saveWakeAlarm(context, a); revision++ }
    val alarm: Pair<ControlAlarm, (Boolean) -> Unit>? = when {
        wake?.managed == true -> wakeControl(wake, saveWake)
        own?.first?.on == true -> own
        wake != null -> wakeControl(wake, saveWake)
        else -> own
    }
    val wakeAlarm = wake?.alarm?.takeIf { alarm?.first?.wake != null }
    fun oneOffs(change: (List<OneOff>) -> List<OneOff>, line: String) {
        val a = wakeAlarm ?: return
        val store = WakeUpStore(context)
        store.saveOneOffs(change(store.oneOffs()))
        AppLog.log(LogSource.App, "One-off wake-up ${line.replace("%s", a.name.ifBlank { a.id })} by hand from Watch controls")
        runCatching { WakeUpRuntime.replan(context) }
        revision++
    }

    val state = WatchControlsUi(
        connected = connected,
        hasTimer = hasTimer,
        timer = (ui.saver.shown[TIMER_SETTING] as? Number)?.toInt(),
        alarm = alarm?.first,
        pausedUntil = pausedUntil?.takeIf { it > System.currentTimeMillis() }?.let { ms ->
            Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).let { ClockText.time(it.hour, it.minute, hour24()) }
        },
        sound = ControlSwitch(soundOn, soundHand.line, soundHand.by),
        light = light?.let { ControlSwitch(ui.saver.shown[it.id] as? Boolean, lightHand.line, lightHand.by) },
        lightDuration = duration?.let { s ->
            val values = Present.of(s, ui.context, SettingsCatalog.globalRules(s)).values ?: (s.control as Control.Choice).values
            ControlChoice(values.map { it to catalogStrings().option(s, it) }, ui.saver.shown[s.id])
        },
        face = face?.let { s ->
            val values = Present.of(s, ui.context, SettingsCatalog.globalRules(s)).values ?: (s.control as Control.Choice).values
            ControlFace(values, ui.saver.shown[s.id], faceHand.line, faceHand.by, ui.saver.shown[FaceNames.ITEM])
        },
        testing = testUi.sending,
    )
    fun go(link: () -> Unit) { onDismiss(); link() }
    val events = WatchControlsEvents(
        onTimer = { cat.change(TIMER_SETTING, it) },
        onAlarm = { on -> alarm?.second?.invoke(on) },
        onSkip = { d -> oneOffs({ l -> l.filterNot { it.date == d && it.alarmId == wakeAlarm?.id } + OneOff(d, wakeAlarm?.id, null) }, "set: %s skipped on $d") },
        onUndoSkip = { d -> oneOffs({ l -> l.filterNot { it.date == d && it.time == null && (it.alarmId == wakeAlarm?.id || it.alarmId == null) } }, "removed: %s back on $d") },
        onOnce = { d, t -> oneOffs({ l -> l.filterNot { it.date == d && it.alarmId == wakeAlarm?.id } + OneOff(d, wakeAlarm?.id, t) }, "set: %s at $t on $d only") },
        onPauseHour = { NotificationPause.pause(NotificationPause.oneHour(System.currentTimeMillis())) },
        onPauseMorning = {
            val end = runCatching { io.github.excusemi.pulsesquared.utils.NightGuard.known(null)["night_end"] as? String }.getOrNull()
            NotificationPause.pause(NotificationPause.morning(System.currentTimeMillis(), end))
        },
        onResume = { NotificationPause.resume() },
        onSound = { on -> soundHand.change { sound.setAlerts(on, canSound, canVibrate) } },
        onLight = { on -> light?.let { s -> lightHand.change { cat.change(s.id, on) } } },
        onLightDuration = { v -> duration?.let { s -> cat.change(s.id, v) } },
        onFace = { v -> faceHand.change { cat.change("watch_face", v) } },
        onTestBuzz = { test.send() },
        onSync = { go(links.sync) },
        openTimer = { go(links.timer) },
        openAlarms = { go(links.alarms) },
        openNotifications = { go(links.notifications) },
        openSound = { go(links.sound) },
        openLight = { go(links.watchSettings) },
        openFace = { go(links.watchSettings) },
        openRoutine = { id -> onDismiss(); links.routine(id) },
    )
    WatchControlsModal(state, events, onDismiss)
}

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

/** "Skip tomorrow", "Skip today", "Skip Sat": the day word of [d] in the string of its kind. */
@Composable
private fun dayWord(d: LocalDate, today: LocalDate, todayRes: Int, tomorrowRes: Int, dayRes: Int): String = when (d) {
    today -> stringResource(todayRes)
    today.plusDays(1) -> stringResource(tomorrowRes)
    else -> stringResource(dayRes, dayName(d))
}

/**
 * The wake-up alarm the sheet shows: the next one that is on, else the first; [managed]: one is on. [skipped]: a day
 * without it before its next wake-up (a one-off day without a time), [today] the phone's date.
 */
private class WakePick(val alarm: WakeAlarm, val next: ZonedDateTime?, val managed: Boolean, val skipped: LocalDate?, val today: LocalDate)

private fun nextWake(context: android.content.Context): WakePick? {
    val now = ZonedDateTime.now()
    val i = WakeUpRuntime.inputs(context, now)
    val next = WakePlanner.nextOf(now, i.alarms, i.oneOffs, i.free, i.appts).mapValues { it.value.at }
    val on = i.alarms.filter { it.on }.minByOrNull { next[it.id]?.toEpochSecond() ?: Long.MAX_VALUE }
    return (on ?: i.alarms.firstOrNull())?.let { a -> WakePick(a, next[a.id], on != null, skippedBefore(i.oneOffs, a.id, now.toLocalDate(), next[a.id]?.toLocalDate()), now.toLocalDate()) }
}

/** The first day skipped of the alarm [id] (or of every alarm) from [today] until its next wake-up [next]; null: none. */
internal fun skippedBefore(oneOffs: List<OneOff>, id: String, today: LocalDate, next: LocalDate?): LocalDate? =
    oneOffs.filter { (it.alarmId == id || it.alarmId == null) && it.time == null && it.date >= today && (next == null || it.date < next) }
        .minByOrNull { it.date }?.date
        // Not past the day after tomorrow without a next wake-up: an old skip far away is no "skipped tomorrow".
        ?.takeIf { next != null || it <= today.plusDays(1) }

@Composable
private fun wakeControl(w: WakePick, save: (WakeAlarm) -> Unit): Pair<ControlAlarm, (Boolean) -> Unit> {
    val a = w.alarm
    val at = w.next
    val time = if (a.on && at != null) ClockText.time(at.hour, at.minute, hour24()) else ClockText.time(a.time.hour, a.time.minute, hour24())
    val kind = a.name.ifBlank { stringResource(R.string.wc_alarm_wake) }
    val line = if (a.on && at != null) "${dayName(at.toLocalDate())} · $kind" else kind
    val wake = ControlWake(at?.toLocalDate()?.takeIf { a.on }, w.skipped.takeIf { a.on }, w.today, at?.toLocalTime() ?: a.time, a.name)
    return ControlAlarm(time, line, a.on, wake) to { on: Boolean -> save(a.copy(on = on)) }
}

/** The watch's own alarm that rings next (else the first), with its switch, as the page of the watch's alarms sets it. */
@Composable
private fun rememberOwnAlarm(): Pair<ControlAlarm, (Boolean) -> Unit>? {
    val vm: io.github.excusemi.pulsesquared.ui.alarms.AlarmViewModel = hiltViewModel(key = WatchControlsKeys.ALARMS)
    val list by vm.alarms.collectAsState()
    val i = nextOwnAlarm(list, LocalTime.now()) ?: return null
    val a = list[i]
    val name = a.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.wc_alarm_watch)
    return ControlAlarm(ClockText.time(a.hour, a.minute, hour24()), name, a.enabled) to { on: Boolean -> vm.toggleAlarm(i, on) }
}

/** The index of the watch's alarm that rings next after [now] (the first one when none is on); null without alarms. */
internal fun nextOwnAlarm(alarms: List<Alarm>, now: LocalTime): Int? {
    if (alarms.isEmpty()) return null
    val on = alarms.withIndex().filter { it.value.enabled }
    if (on.isEmpty()) return 0
    val nowMin = now.hour * 60 + now.minute
    return on.minBy { (it.value.hour * 60 + it.value.minute - nowMin - 1).mod(24 * 60) }.index
}

/** View models that live only while [content] shows: closed, the sheet keeps nothing running. */
@Composable
private fun SheetViewModels(content: @Composable () -> Unit) {
    val parent = checkNotNull(LocalViewModelStoreOwner.current)
    val owner = remember(parent) { SheetStore(parent) }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) { content() }
}

private class SheetStore(parent: ViewModelStoreOwner) : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
    private val base = parent as? HasDefaultViewModelProviderFactory
    override val viewModelStore = ViewModelStore()
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory
        get() = base?.defaultViewModelProviderFactory ?: ViewModelProvider.NewInstanceFactory()
    override val defaultViewModelCreationExtras: CreationExtras
        get() = MutableCreationExtras(base?.defaultViewModelCreationExtras ?: CreationExtras.Empty).apply {
            set(androidx.lifecycle.VIEW_MODEL_STORE_OWNER_KEY, this@SheetStore)
        }
}
