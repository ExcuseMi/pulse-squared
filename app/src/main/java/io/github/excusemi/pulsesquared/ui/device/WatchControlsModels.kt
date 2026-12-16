package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Watch
import io.github.excusemi.pulsesquared.ui.catalog.SetBy
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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
