package io.github.excusemi.pulsesquared.ui.watchhealth

import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.search.searchTarget
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.catalog.Category
import io.github.excusemi.pulsesquared.catalog.CategoryIcon
import io.github.excusemi.pulsesquared.catalog.Section
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.catalog.CategoryViewModel
import io.github.excusemi.pulsesquared.ui.catalog.SettingRow
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SaveState
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import org.avmedia.gshockapi.io.NotificationSoundCodec

/**
 * Watch sound and vibration (Routines > What reaches you), in three groups: Alerts (the Watch alerts switch with the
 * routine button of "Watch sound", then a row per event of the watch itself: "Sound and vibration", "Vibration only",
 * ...), Quiet, and Other sounds (button tones, the hourly signal with its routine button, the alarms' chime of other
 * watches). Calls and notifications ([PhoneEventAlerts]) and Notification text ([NotificationTextGroup]) are on Alerts.
 * The sound and vibration modes are no rows: per event is the one model ([WatchAlerts]).
 */
@Composable
fun NotificationSettingsScreen(
    onBack: () -> Unit,
    viewModel: NotificationSettingsViewModel = hiltViewModel(),
    catalog: CategoryViewModel = hiltViewModel(),
    alarms: io.github.excusemi.pulsesquared.ui.alarms.AlarmViewModel = hiltViewModel(),
) {
    LaunchedEffect(Unit) { catalog.open(SettingsCatalog.NOTIFICATIONS.id) }
    io.github.excusemi.pulsesquared.ui.design.WhileShown(catalog.reread)
    val ui by viewModel.ui.collectAsState()
    // Opened while the watch was away: read again once it is back, while the page is on screen.
    io.github.excusemi.pulsesquared.ui.design.RereadOnReconnect(ui.needsRead, ui.working, viewModel::refresh, viewModel.reads)
    io.github.excusemi.pulsesquared.ui.design.WhileShown(alarms.reads)
    val cat by catalog.ui.collectAsState()
    val list by alarms.alarms.collectAsState()
    // The modes this page wrote with the masks: the catalog shows them as the watch has them (the beep style's rule).
    LaunchedEffect(ui.sounds) { ui.sounds?.let { catalog.loaded(WatchAlerts.modeValues(it)) } }
    val features = io.github.excusemi.pulsesquared.ui.common.LocalWatchFeatureManager.current
    val chime = list.firstOrNull()?.hasHourlyChime?.takeIf { features.isFeatureSupported("alarms.chime") }
    val canSound = canSound()
    val canVibrate = canVibrate()
    NotificationSettingsContent(ui, cat, onBack, { viewModel.refresh(); catalog.refresh(); alarms.refresh() }, catalog::change,
        { e, so, vi -> viewModel.setEvent(e, so, vi, canSound, canVibrate) },
        { viewModel.setAlerts(it, canSound, canVibrate) },
        canSound = canSound, canVibrate = canVibrate, hourly = chime, onHourly = alarms::toggleHourlyChime, hourlySave = alarms.save.collectAsState().value)
}

/** No flag says a watch cannot beep for notifications ("operation_tone.sound" is the button tone): sound stays offered. */
@Composable
internal fun canSound(): Boolean = true

/** The watch can vibrate (its button vibration flag): without it, the alerts are sound only. */
@Composable
internal fun canVibrate(): Boolean = io.github.excusemi.pulsesquared.ui.common.LocalWatchFeatureManager.current.let {
    vibrateOffered(it.getWatchName(), it.isFeatureSupported("operation_tone.vibrate"))
}

/**
 * Vibration is offered unless the watch's model is known and has none. The model not known (its link ends and its info
 * is cleared, so every flag reads false): nothing is taken away, and the page keeps its full title, not "Sound".
 */
internal fun vibrateOffered(model: String, vibrate: Boolean): Boolean = model.isBlank() || vibrate

@Composable
fun NotificationSettingsContent(
    ui: NotificationSettingsUi,
    cat: CategoryUi,
    onBack: () -> Unit = {},
    onRefresh: () -> Unit = {},
    onChange: (String, Any) -> Unit = { _, _ -> },
    /** An event's sound and vibration; null leaves that part (the watch cannot do it). */
    onEvent: (Int, Boolean?, Boolean?) -> Unit = { _, _, _ -> },
    /** The Watch alerts switch. */
    onAlerts: (Boolean) -> Unit = {},
    /** What the watch can do: a part it cannot is never offered and never written. */
    canSound: Boolean = true,
    canVibrate: Boolean = true,
    /** The hourly signal as the watch's alarms gave it; null when the watch has none or they were not read. */
    hourly: Boolean? = null,
    onHourly: (Boolean) -> Unit = {},
    hourlySave: SaveState = SaveState.Idle,
) {
    val saves = listOf(cat.saver.save, ui.save, hourlySave)
    val shown = saves.firstOrNull { it == SaveState.Saving } ?: saves.firstOrNull { it is SaveState.Failed } ?: saves.firstOrNull { it == SaveState.Saved } ?: SaveState.Idle
    // A watch that cannot vibrate: the page is only about sound (and the other way round).
    val title = stringResource(when {
        canSound && !canVibrate -> R.string.notify_alert_sound_short
        canVibrate && !canSound -> R.string.notify_alert_vibration_short
        else -> R.string.notify_page_title
    })
    SwScreen(title, onBack = onBack, refreshing = cat.loading || (ui.working && ui.sounds == null), onRefresh = onRefresh,
        save = shown, saveLabel = stringResource(R.string.work_saving, title),
        readingLabel = stringResource(R.string.load_reading)) {
        io.github.excusemi.pulsesquared.ui.design.WatchWriteStatus({ id -> id !in NOTIFICATION_TEXT_IDS && SettingsCatalog.NOTIFICATIONS.settings.any { it.id == id } })
        // Until the watch gave the settings: the line that says so, no switch that looks off.
        if (!io.github.excusemi.pulsesquared.ui.catalog.CategoryLoadLine(cat, onRefresh)) {
            ui.message?.takeIf { cat.load == io.github.excusemi.pulsesquared.ui.design.Load.Failed }?.let { InfoNote(it, signal = true) }
            return@SwScreen
        }
        val visible = io.github.excusemi.pulsesquared.ui.catalog.shownSettings(cat).associateBy { it.id }
        fun row(id: String): (@Composable () -> Unit)? = visible[id]?.let { s -> { SettingRow(s, cat, onChange) } }
        val enabled = !ui.working && cat.connected

        // Alerts: the one switch, then each event as the watch acts on it (On: all, Off: none, Custom: the mask).
        val s = ui.sounds?.let { WatchAlerts.shown(it, canSound, canVibrate) }
        val alertRows = listOfNotNull<@Composable () -> Unit>(
            s?.let { a -> {
                // The routine "Watch sound" keeps the sound and vibration: the row says so with its button; a change by
                // hand asks once (keep it until tomorrow, or turn the routine off). Else the routine button.
                val owner = io.github.excusemi.pulsesquared.conditions.WatchSound.SETTINGS.firstNotNullOfOrNull { cat.setBy[it] }
                val hand = io.github.excusemi.pulsesquared.ui.routines.rememberHandChange(owner, io.github.excusemi.pulsesquared.conditions.WatchSound.SETTINGS.toList())
                val by = hand.by
                if (by != null) {
                    val open = io.github.excusemi.pulsesquared.ui.catalog.LocalOpenRoutine.current
                    androidx.compose.runtime.CompositionLocalProvider(io.github.excusemi.pulsesquared.ui.design.LocalRowAction provides {
                        io.github.excusemi.pulsesquared.ui.routines.OpenRoutineButton(by, open)
                    }) {
                        SettingSwitchRow(RowText(stringResource(R.string.notify_alerts_switch), hand.line), a.on) { v -> if (enabled) hand.change { onAlerts(v) } }
                    }
                } else {
                    val sub = stringResource(if (a.on) R.string.notify_alerts_on_sub else R.string.notify_alerts_off_sub)
                    val button = io.github.excusemi.pulsesquared.ui.routines.LocalRoutineButton.current
                    androidx.compose.runtime.CompositionLocalProvider(io.github.excusemi.pulsesquared.ui.design.LocalRowAction provides
                        button?.let { b -> @Composable { b(io.github.excusemi.pulsesquared.ui.routines.RoutineSubject.SOUND) } }) {
                        SettingSwitchRow(RowText(stringResource(R.string.notify_alerts_switch), sub), a.on) { if (enabled) onAlerts(it) }
                    }
                }
            } },
            row("notification_pattern"),
        )
        // The watch's silent mode is not sent over Bluetooth: said here, with the app's own scheduled way.
        if (alertRows.isNotEmpty()) GroupCard(title = stringResource(R.string.notify_group_alerts), rows = alertRows,
            note = stringResource(R.string.silent_mode_help) + " " + stringResource(R.string.silent_mode_app))
        s?.let { SilentModeWarning(it) }
        if (s != null && s.on) {
            // One part only on this watch: the short words ("Sound", "Off").
            val short = !canSound || !canVibrate
            val choices = eventChoices(if (canSound) null else false, if (canVibrate) null else false)
            EVENT_GROUPS.forEach { (group, events) ->
                GroupCard(title = stringResource(group), rows = events.filter { it in NotificationSoundCodec.EVENTS.indices }.map { event ->
                    {
                        val now = EventAlert.of(s.soundOn(event), s.vibrationOn(event))
                        val name = io.github.excusemi.pulsesquared.i18n.LibraryNames.notificationEvent(event)
                        EventRow(name, now, choices, enabled, short) { pick ->
                            if (pick != now) onEvent(event, pick.sound.takeIf { canSound }, pick.vibration.takeIf { canVibrate })
                        }
                    }
                })
            }
        }
        ui.message?.let { InfoNote(it, signal = true) }

        // Quiet: when the watch shows no notifications, the ECB models' do not disturb, and going quiet by rules.
        val quietRows = listOfNotNull<@Composable () -> Unit>(
            row("notification_off_at_night"),
            row("classic_do_not_disturb"),
        )
        val nightNote = io.github.excusemi.pulsesquared.ui.catalog.catalogStrings().note(SettingsCatalog.NOTIFICATIONS, SettingsCatalog.NOTIFICATIONS.sections.first())
            ?.takeIf { "notification_off_at_night" in visible }
        if (quietRows.isNotEmpty()) GroupCard(title = stringResource(R.string.notify_group_quiet), rows = quietRows, note = nightNote)

        // Other sounds: the button tones, the hourly signal (the catalog's, or the alarms' on other watches) and its When rule.
        val otherRows = listOfNotNull<@Composable () -> Unit>(
            row("button_tone"),
            row("button_vibration"),
            row("classic_button_tone"),
            row("classic_key_vibration"),
            row("hourly_signal"),
            hourly?.let { h -> { SettingSwitchRow(RowText(stringResource(R.string.alarms_hourly), stringResource(R.string.alarms_hourly_sub)), h, onHourly) } },
        )
        if (otherRows.isNotEmpty()) GroupCard(title = stringResource(R.string.notify_group_other), rows = otherRows)
    }
}

/**
 * The Alerts page's "How the watch alerts" group: Calls and Notifications (events 0 and 1), each sound and vibration,
 * sound only or vibration only (no Off: that is the Watch alerts switch and Quiet). Shown only once the watch's value
 * was read; written as the watch page writes an event ([WatchAlerts.withEvent]). With Watch alerts off the rows wait
 * for the switch (the kept choices stay as they are).
 */
@Composable
fun PhoneEventAlerts(ui: NotificationSettingsUi, onEvent: (Int, Boolean?, Boolean?) -> Unit = { _, _, _ -> }, canSound: Boolean = true,
    canVibrate: Boolean = true, enabled: Boolean = true, onResume: () -> Unit = {}) {
    // Back on the page: Watch alerts may have been turned on or off elsewhere meanwhile, so the rows follow the watch.
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { onResume(); onPauseOrDispose { } }
    val sounds = ui.sounds
    if (sounds == null) {
        // Not read (the watch away, or no answer): the group says so in place of its rows, never just gone.
        val connected = io.github.excusemi.pulsesquared.ui.design.LocalWatchConnected.current
        val line = when {
            ui.working -> stringResource(R.string.load_reading)
            // The failed read's note (it says to connect the watch where that is the reason).
            ui.message != null -> ui.message
            !connected -> stringResource(R.string.load_not_connected)
            else -> stringResource(R.string.load_failed)
        }
        GroupCard(androidx.compose.ui.Modifier.testTag(PHONE_ALERTS_NOT_READ_TAG), title = stringResource(R.string.notify_group_how), reading = ui.working,
            rows = listOf { io.github.excusemi.pulsesquared.ui.design.EmptyLine(line) })
        return
    }
    val s = WatchAlerts.shown(sounds, canSound, canVibrate)
    val short = !canSound || !canVibrate
    val choices = eventChoices(if (canSound) null else false, if (canVibrate) null else false) - EventAlert.OFF
    GroupCard(title = stringResource(R.string.notify_group_how), note = stringResource(if (canVibrate) R.string.notify_how_note else R.string.notify_how_note_sound) +
        " " + stringResource(R.string.silent_mode_help), rows = PHONE_EVENTS.map { (event, label) ->
        {
            val now = EventAlert.of(s.soundOn(event), s.vibrationOn(event))
            // Watch alerts off (or no watch): shown disabled; while a write runs the rows only ignore taps.
            EventRow(stringResource(label), now, choices, enabled && !ui.working && s.on, short,
                androidx.compose.ui.Modifier.searchTarget(if (event == 0) "buzz/watch_calls" else "buzz/watch_notifications"), shownEnabled = enabled && s.on) { pick ->
                if (pick != now) onEvent(event, pick.sound.takeIf { canSound }, pick.vibration.takeIf { canVibrate })
            }
        }
    })
    // Watch alerts off: the rows show what the watch does now (nothing) and wait for the switch on Watch sound.
    if (s.on) SilentModeWarning(s) else InfoNote(stringResource(R.string.notify_how_alerts_off))
    ui.message?.let { InfoNote(it, signal = true) }
}

/** The settings of the Alerts page's "Notification text" group, in its order. */
internal val NOTIFICATION_TEXT_IDS = listOf("notification_popup_size", "notification_language")

/** Those settings, read and written together as one category: one read of the watch. */
internal val NOTIFICATION_TEXT = Category("notification_text", "", "", CategoryIcon.NOTIFICATIONS, "accent",
    listOf(Section("text", "", NOTIFICATION_TEXT_IDS.mapNotNull { SettingsCatalog.find(it) })), generic = false)

/**
 * The Alerts page's "Notification text" group: the direction of the texts and how much of a message the pop-up shows.
 * Nothing for a watch without these settings; without values, the reading or not connected line in place of the rows.
 */
@Composable
fun NotificationTextGroup(ui: CategoryUi, onChange: (String, Any) -> Unit = { _, _ -> }, onRefresh: () -> Unit = {}, onRetrySave: (() -> Unit)? = null) {
    val rows = io.github.excusemi.pulsesquared.ui.catalog.shownSettings(ui)
    if (rows.isEmpty()) return
    val title = stringResource(R.string.notify_group_text)
    io.github.excusemi.pulsesquared.ui.design.TrackSave(ui.saver.save, stringResource(R.string.work_saving, title), onRetrySave)
    if (ui.load != io.github.excusemi.pulsesquared.ui.design.Load.Ready) io.github.excusemi.pulsesquared.ui.design.SectionLabel(title)
    if (io.github.excusemi.pulsesquared.ui.catalog.CategoryLoadLine(ui, onRefresh))
        GroupCard(title = title, rows = rows.map { s -> { SettingRow(s, ui, onChange) } }, reading = ui.loading)
    // Under the rows, so it is in view at "Try on the watch" too: a change that still waits is not in what the try shows.
    val waits = rows.filter { it.id in ui.saver.waiting }.map { io.github.excusemi.pulsesquared.ui.catalog.catalogStrings().title(it) }
    if (waits.isEmpty()) io.github.excusemi.pulsesquared.ui.design.WatchWriteStatus({ it in NOTIFICATION_TEXT_IDS })
    else io.github.excusemi.pulsesquared.ui.design.WatchWriteStatusLine(io.github.excusemi.pulsesquared.ui.design.WatchWriteState(waits))
}

/**
 * Beep and vibration both off for calls or notifications (or Watch alerts off): the watch only lights up for them, and
 * with its silent mode on not even that. The app cannot see silent mode, so it says so whenever it applies.
 */
@Composable
private fun SilentModeWarning(s: WatchAlerts.Shown) {
    if (PHONE_EVENTS.none { (event, _) -> !s.soundOn(event) && !s.vibrationOn(event) }) return
    InfoNote(stringResource(R.string.silent_mode_no_vibration), signal = true, modifier = androidx.compose.ui.Modifier.testTag(SILENT_WARNING_TAG))
}

const val SILENT_WARNING_TAG = "notify-silent-warning"

/** The Alerts page's "How the watch alerts" group while the watch's value is not read. */
const val PHONE_ALERTS_NOT_READ_TAG = "phone-alerts-not-read"

/** Calls and other notifications (events 0 and 1): on Alerts, beside how many times. */
internal val PHONE_EVENTS: List<Pair<Int, Int>> = listOf(0 to R.string.notify_how_calls, 1 to R.string.notify_how_notifications)

/**
 * The watch's own events in two groups, by the event's place in [NotificationSoundCodec.EVENTS]: what a training
 * does, what the watch itself reports. Calls and other notifications are on Alerts ([PHONE_EVENTS]). The last
 * event ("MS alert") is left out: what it stands for is not known, and a row nobody can explain is no setting.
 */
internal val EVENT_GROUPS: List<Pair<Int, List<Int>>> = listOf(
    R.string.notify_group_training to listOf(2, 3, 6, 7, 11),
    R.string.notify_group_watch to listOf(4, 5, 8, 9, 10, 12, 13),
)

/** What one event does: its sound and its vibration, as the row says it. */
internal enum class EventAlert(val sound: Boolean, val vibration: Boolean, private val long: Int, private val short: Int) {
    BOTH(true, true, R.string.notify_alert_both, R.string.notify_alert_both),
    VIBRATION(false, true, R.string.notify_alert_vibration, R.string.notify_alert_vibration_short),
    SOUND(true, false, R.string.notify_alert_sound, R.string.notify_alert_sound_short),
    OFF(false, false, R.string.notify_alert_off, R.string.notify_alert_off);

    /** [short] on a watch with one part only: "Sound" instead of "Sound only". */
    fun label(short: Boolean): Int = if (short) this.short else long

    companion object {
        fun of(sound: Boolean, vibration: Boolean) = entries.first { it.sound == sound && it.vibration == vibration }
    }
}

/**
 * The choices of an event's row: all four; a part the watch cannot do ([soundFixed], [vibrationFixed] false) is fixed,
 * so only the two that differ in the other part are offered.
 */
internal fun eventChoices(soundFixed: Boolean?, vibrationFixed: Boolean?): List<EventAlert> =
    EventAlert.entries.filter { (soundFixed == null || it.sound == soundFixed) && (vibrationFixed == null || it.vibration == vibrationFixed) }

/** One event: what it does as the value; a tap (while the watch is there) offers [choices]. */
@Composable
private fun EventRow(name: String, now: EventAlert, choices: List<EventAlert>, enabled: Boolean, short: Boolean,
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier, shownEnabled: Boolean = true, onPick: (EventAlert) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingRowFrame(RowText(name), modifier, onClick = { if (enabled) open = true }, enabled = shownEnabled) { io.github.excusemi.pulsesquared.ui.design.RowValue(stringResource(now.label(short))) }
    if (open) io.github.excusemi.pulsesquared.ui.design.ChoiceDialog(name, choices.map { stringResource(it.label(short)) }, choices.indexOf(now),
        { open = false; onPick(choices[it]) }, { open = false })
}
