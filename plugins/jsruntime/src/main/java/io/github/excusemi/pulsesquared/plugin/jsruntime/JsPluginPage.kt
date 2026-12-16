package io.github.excusemi.pulsesquared.plugin.jsruntime

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import java.util.Date

/** The actions of a JS plugin's page (the runtime's, or a test's). */
internal interface JsPluginActions {
    fun setOn(on: Boolean)
    fun approve(permissions: Set<String>)
    /** The switch's approval prompt: approves [permissions] and turns it on. */
    fun approveAndTurnOn(permissions: Set<String>) { approve(permissions); setOn(true) }
    fun save(files: Map<String, String>)
    fun check()
    fun dryRun()
    fun rollback()
    /** Puts [text] on the clipboard. */
    fun copy(text: String)
    /** Sets one of its settings (a pack variable when [pack], the value of [watch] for a per-watch one). */
    fun setSetting(key: String, value: Any?, pack: Boolean, watch: String?)
    /** A button of its blocks was tapped. */
    fun button(id: String) {}
    /** What the person did with the plugin's blocks (a field, a choice, a row, a scan). */
    fun uiEvent(event: io.github.excusemi.pulsesquared.plugin.api.UiEvent) { if (event is io.github.excusemi.pulsesquared.plugin.api.UiEvent.Button) button(event.id) }
    /** Removes it (after the confirm): to the removed list, kept 7 days to restore. */
    fun remove() {}
}

@Composable
internal fun JsPluginPage(runtime: JsRuntimePlugin, id: String, onBack: () -> Unit) {
    val view = runtime.views[id] ?: run { Text(stringResource(R.string.jsruntime_gone)); return }
    val context = androidx.compose.ui.platform.LocalContext.current
    JsPluginContent(view, calendars = runtime.sharedCalendars, actions = object : JsPluginActions {
        override fun setOn(on: Boolean) = runtime.later { runtime.setOn(id, on) }
        override fun approve(permissions: Set<String>) = runtime.later { runtime.approve(id, permissions) }
        override fun approveAndTurnOn(permissions: Set<String>) = runtime.later { runtime.approveAndTurnOn(id, permissions) }
        override fun save(files: Map<String, String>) = runtime.later { runtime.saveFiles(id, files) }
        override fun check() = runtime.later { runtime.check(id) }
        override fun dryRun() = runtime.later { runtime.dryRun(id) }
        override fun rollback() = runtime.later { runtime.rollback(id) }
        override fun copy(text: String) = Clipboard.write(context, "Pulse Squared plugin", text)
        override fun setSetting(key: String, value: Any?, pack: Boolean, watch: String?) = runtime.later { runtime.setSetting(id, key, value, pack, watch) }
        override fun button(id: String) = runtime.later { runtime.uiButton(view.stored.id, id) }
        override fun uiEvent(event: io.github.excusemi.pulsesquared.plugin.api.UiEvent) = runtime.later { runtime.uiEvent(view.stored.id, event) }
        override fun remove() { runtime.later { runtime.removePlugin(id) }; onBack() }
    }, onBack = onBack)
    // Opened: its per-watch fields list the watches as they are now, its blocks are the opened watch's instance's.
    androidx.compose.runtime.LaunchedEffect(id) { runtime.later { runtime.refreshWatches(id) } }
}

/**
 * A JS plugin's page, the shape and look of an official plugin's: the switch and status, its settings, its own content,
 * what it is, what it may do (approved once), its runs, then its code with Save, Check and Dry run. Actions are tapped
 * rows, not buttons.
 */
@Composable
internal fun JsPluginContent(view: JsPluginView, actions: JsPluginActions, onBack: () -> Unit, calendars: List<CalendarInfo> = emptyList()) {
    BackHandler(onBack = onBack)
    val m = view.manifest
    val main = m?.main ?: Manifest.DEFAULT_MAIN
    var code by remember(view.stored.id) { mutableStateOf(view.stored.files.files[main].orEmpty()) }
    var manifestText by remember(view.stored.id) { mutableStateOf(view.stored.files.manifestText.orEmpty()) }
    val asked = m?.permissions.orEmpty()
    var picked by remember(view.stored.id, view.stored.approved) { mutableStateOf(view.stored.approved.intersect(asked.toSet())) }
    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = MaterialTheme.typography.bodySmall.fontSize)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var confirmRemove by remember(view.stored.id) { mutableStateOf(false) }
    // Nothing it asks for approved (a restore brings it so): turning it on asks for the approval first.
    val needsApproval = asked.isNotEmpty() && view.stored.approved.none { it in asked }
    var askApproval by remember(view.stored.id) { mutableStateOf(false) }
    if (askApproval) AlertDialog(
        onDismissRequest = { askApproval = false },
        text = {
            Column {
                Text(stringResource(R.string.jsruntime_turn_on_ask, view.label(NAME_KEY).takeIf { it != NAME_KEY } ?: m?.name ?: view.stored.id), style = MaterialTheme.typography.bodyMedium)
                asked.forEach { p -> Text("\u2022 " + permissionWords(p), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
            }
        },
        confirmButton = { TextButton(onClick = { askApproval = false; actions.approveAndTurnOn(asked.toSet()) }, modifier = Modifier.testTag("js-approve-on")) { Text(stringResource(R.string.jsruntime_approve_turn_on)) } },
        dismissButton = { TextButton(onClick = { askApproval = false }) { Text(stringResource(R.string.jsruntime_cancel)) } },
    )
    val bring = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        text = { Text(stringResource(R.string.jsruntime_remove_confirm, view.label(NAME_KEY).takeIf { it != NAME_KEY } ?: m?.name ?: view.stored.id)) },
        confirmButton = { TextButton(onClick = { confirmRemove = false; actions.remove() }, modifier = Modifier.testTag("js-remove-ok")) { Text(stringResource(R.string.jsruntime_remove)) } },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.jsruntime_cancel)) } },
    )
    PageScreen(view.label(NAME_KEY).takeIf { it != NAME_KEY } ?: m?.name ?: view.stored.id, onBack, beta = m?.beta == true) {
        PageGroup(rows = buildList {
            add {
                // A required setting empty: the switch waits for it, says which one, and a tap shows the field.
                val blocked = !view.stored.on && view.missingLine != null
                Row(
                    Modifier.fillMaxWidth().then(if (blocked) Modifier.clickable { scope.launch { bring.bringIntoView() } } else Modifier)
                        .padding(horizontal = PageSpace.inner, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(if (view.stored.on) R.string.jsruntime_on else R.string.jsruntime_off), style = MaterialTheme.typography.titleSmall)
                        (if (blocked) view.missingLine else view.note ?: view.waitLine)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag("js-switch-line")) }
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = view.stored.on, onCheckedChange = { on -> if (on && needsApproval) askApproval = true else actions.setOn(on) }, enabled = !blocked, modifier = Modifier.testTag("js-switch"))
                }
            }
            add {
                PageBlock {
                    Text(view.stats, style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag("js-stats"))
                    Text(sourceWords(view.stored.source), style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag("js-source"))
                    if (view.waiting) Text(stringResource(R.string.jsruntime_page_waiting), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            view.previousVersion?.let { v -> add { TapRow(stringResource(R.string.jsruntime_rollback, v), icon = Icons.Filled.Refresh, onClick = actions::rollback, modifier = Modifier.testTag("js-rollback")) } }
            add { TapRow(stringResource(R.string.jsruntime_remove_plugin), subtitle = stringResource(R.string.jsruntime_remove_plugin_sub), icon = Icons.Filled.Delete, onClick = { confirmRemove = true }, modifier = Modifier.testTag("js-remove")) }
            // A feature of the app sets the same watch setting (auto light after dark), or does what this plugin does
            // (calendar reminders): one of the two has to go.
            if (view.stored.on) JsRuntimePlugin.settingOwner?.conflict(JsRuntimePlugin.clashKeys(m))?.let { clash ->
                add { PageBlock { ProblemText(clash, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("js-setting-clash")) } }
            }
        })
        // Several watches: the plugin's switch per watch (the app draws it); one instance per watch it is on for.
        JsRuntimePlugin.watchSwitches?.invoke(view.stored.id)
        // What it can do in a routine, ready-made (the app draws it).
        JsRuntimePlugin.routineIdeas?.invoke(view.stored.id)

        // Its settings right under the switch, before what it shows.
        PluginSettingsSection(view, calendars, actions::setSetting, bring)

        // Its own blocks (ui.show) after its settings, drawn by the app; a button reaches it only while it runs. What it
        // puts last (a data credit as a note) is the small line under its content.
        view.ui?.takeIf { it.blocks.isNotEmpty() }?.let { u ->
            // Off, what it showed last is not current: said above it, with the time it was shown.
            if (!view.stored.on) Text(
                u.at?.let { stringResource(R.string.jsruntime_ui_old_at, android.text.format.DateFormat.getTimeFormat(androidx.compose.ui.platform.LocalContext.current).format(Date(it))) }
                    ?: stringResource(R.string.jsruntime_ui_old),
                style = MaterialTheme.typography.bodySmall, color = muted,
                modifier = Modifier.padding(horizontal = PageSpace.inner, vertical = 4.dp).testTag("js-ui-old"))
            io.github.excusemi.pulsesquared.plugin.api.LocalBlockRenderer.current?.Blocks(u.blocks, (actions::uiEvent).takeIf { view.stored.on && view.note == null })
        }
        m?.let {
            PageCard {
                Text(stringResource(R.string.jsruntime_version, it.version, it.spi), style = MaterialTheme.typography.bodySmall, color = muted)
                view.label(DESCRIPTION_KEY).takeIf { d -> d != DESCRIPTION_KEY }.orEmpty().ifBlank { it.description }.takeIf { d -> d.isNotBlank() }?.let { d -> Text(d, style = MaterialTheme.typography.bodyMedium) }
            }
        }


        PageGroup(stringResource(R.string.jsruntime_may_do), rows = buildList {
            add {
                PageBlock {
                    if (asked.isEmpty()) Text(stringResource(R.string.jsruntime_no_permissions), style = MaterialTheme.typography.bodySmall, color = muted)
                    asked.forEach { p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = p in picked, onCheckedChange = { on -> picked = if (on) picked + p else picked - p })
                            Text(permissionWords(p), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            if (asked.isNotEmpty() && picked != view.stored.approved.intersect(asked.toSet())) {
                add { TapRow(stringResource(R.string.jsruntime_approve), icon = Icons.Filled.Check, onClick = { actions.approve(picked) }, modifier = Modifier.testTag("js-approve")) }
            }
        })

        // What it did last, one line: a tap opens the app's Activity with all this plugin did (the app draws it).
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val last = view.runs.firstOrNull { !it.dry }?.let { r ->
            val what = if (r.kind in EVENT_KINDS) eventWords(r.kind) else r.kind
            val time = android.text.format.DateFormat.getTimeFormat(ctx).format(Date(r.at))
            r.error?.let { stringResource(R.string.jsruntime_last_failed, what, time) } ?: stringResource(R.string.jsruntime_run, what, time)
        }
        JsRuntimePlugin.lastLine?.invoke(view.stored.id, last) ?: PageGroup(rows = listOf {
            PageBlock { Text(stringResource(R.string.jsruntime_last, last ?: stringResource(R.string.jsruntime_none_yet)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("js-last")) }
        })

        PageGroup(main, rows = buildList {
            add {
                PageBlock {
                    OutlinedTextField(code, { code = it }, textStyle = mono, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp).testTag("js-code"))
                    Text(Manifest.FILE, style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(manifestText, { manifestText = it }, textStyle = mono, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp))
                }
            }
            add { TapRow(stringResource(R.string.jsruntime_save), icon = Icons.Filled.Done, onClick = { actions.save(mapOf(Manifest.FILE to manifestText, main to code)) }, modifier = Modifier.testTag("js-save")) }
            add { TapRow(stringResource(R.string.jsruntime_check), icon = Icons.Filled.Search, onClick = actions::check, modifier = Modifier.testTag("js-check")) }
            add { TapRow(stringResource(R.string.jsruntime_dry_run), icon = Icons.Filled.PlayArrow, onClick = actions::dryRun, modifier = Modifier.testTag("js-dry")) }
            if (view.check.isNotEmpty()) add { PageBlock { view.check.forEach { Text(it, style = mono) } } }
            // What each run printed, with its errors: for whoever writes the plugin (the page shows one "Last:" line).
            if (view.runs.isNotEmpty()) add {
                PageBlock(Modifier.testTag("js-runs")) {
                    Text(stringResource(R.string.jsruntime_last_runs), style = MaterialTheme.typography.titleSmall)
                    view.runs.forEach { r ->
                        Column {
                            val what = if (r.kind in EVENT_KINDS) eventWords(r.kind) else r.kind
                            val time = android.text.format.DateFormat.getTimeFormat(androidx.compose.ui.platform.LocalContext.current).format(Date(r.at))
                            Text(if (r.dry) stringResource(R.string.jsruntime_dry_run_of, what, time) else stringResource(R.string.jsruntime_run, what.replaceFirstChar { it.uppercase() }, time), style = MaterialTheme.typography.bodyMedium)
                            r.lines.forEach { Text(it, style = mono) }
                            r.error?.let { ProblemText(stringResource(R.string.jsruntime_error, it), style = mono) }
                        }
                    }
                }
            }
        })
    }
}

/** A permission in words: "Receive: a press of the Find Phone button", "Show notifications on the watch", "Change setting step_goal". */
@Composable
internal fun permissionWords(p: String): String = when {
    p.startsWith(Manifest.EVENT_PREFIX) -> stringResource(R.string.jsruntime_receive, eventWords(p.removePrefix(Manifest.EVENT_PREFIX)))
    p == JsApi.PHONE_NOTIFY -> stringResource(R.string.jsruntime_phone_notify)
    p.startsWith(JsApi.SET_SETTING + ":") -> stringResource(R.string.jsruntime_set_setting, p.substringAfter(':'))
    p.startsWith(JsFetch.PREFIX) -> stringResource(R.string.jsruntime_fetch, p.removePrefix(JsFetch.PREFIX))
    p == JsTimers.PERMISSION -> stringResource(R.string.jsruntime_timers)
    p == JsStorage.PERMISSION -> stringResource(R.string.jsruntime_storage)
    p == JsCalendar.PERMISSION -> stringResource(R.string.jsruntime_read_calendar)
    p == JsBluetooth.PERMISSION -> stringResource(R.string.jsruntime_bluetooth)
    p == JsWorkoutFile.PERMISSION -> stringResource(R.string.jsruntime_files_workouts)
    p == JsSignIn.PERMISSION -> stringResource(R.string.jsruntime_signin)
    p == JsFood.PERMISSION -> stringResource(R.string.jsruntime_food_write)
    p.startsWith(JsState.PREFIX) -> stringResource(R.string.jsruntime_read, p.removePrefix(JsState.PREFIX).let { k -> READ_KINDS[k]?.let { stringResource(it) } ?: k.lowercase().replace('_', ' ') })
    p.startsWith(JsMqtt.PREFIX) -> stringResource(R.string.jsruntime_mqtt, p.removePrefix(JsMqtt.PREFIX))
    p.startsWith(JsMessages.EMIT_PREFIX) -> stringResource(R.string.jsruntime_emits, p.removePrefix(JsMessages.EMIT_PREFIX))
    p.startsWith(JsMessages.LISTEN_PREFIX) -> stringResource(R.string.jsruntime_listens, p.removePrefix(JsMessages.LISTEN_PREFIX))
    p == JsUi.PERMISSION_TODAY -> stringResource(R.string.jsruntime_ui_today)
    p.startsWith(JsHistory.PREFIX) -> stringResource(R.string.jsruntime_history, p.removePrefix(JsHistory.PREFIX).let { k -> RECORD_KINDS[k]?.let { stringResource(it) } ?: k })
    else -> p
}

/** An event kind in words ("a press of the Find Phone button"); a kind with no name yet as it is written, in lower case. */
@Composable
internal fun eventWords(kind: String): String = EVENT_KINDS[kind]?.let { stringResource(it) } ?: kind.lowercase().replace('_', ' ')

/** Where a plugin came from, in words: "Official", "From <repository>", "User, Plugins folder: arrive_home" (an older one), "Example". */
@Composable
internal fun sourceWords(s: PluginSource): String = when (s.kind) {
    PluginSource.Kind.EXAMPLE -> stringResource(R.string.jsruntime_source_example)
    PluginSource.Kind.FOLDER -> stringResource(R.string.jsruntime_source_folder, s.path.orEmpty())
    PluginSource.Kind.IMPORT -> stringResource(R.string.jsruntime_source_import)
    PluginSource.Kind.CHANNEL -> if (s.channelUrl == Channels.OFFICIAL_ID) stringResource(R.string.jsruntime_source_official) else stringResource(R.string.jsruntime_source_channel, s.channel ?: s.channelUrl.orEmpty())
}

/** A JS plugin's page for [view] with no actions behind its buttons: for the app's screenshot tests. [calendars]: the shared calendars a calendar setting lists. */
@Composable
fun JsPluginPreview(view: JsPluginView, calendars: List<CalendarInfo> = emptyList()) = JsPluginContent(view, calendars = calendars, actions = object : JsPluginActions {
    override fun setOn(on: Boolean) {}
    override fun approve(permissions: Set<String>) {}
    override fun save(files: Map<String, String>) {}
    override fun check() {}
    override fun dryRun() {}
    override fun rollback() {}
    override fun copy(text: String) {}
    override fun setSetting(key: String, value: Any?, pack: Boolean, watch: String?) {}
}, onBack = {})

/** The key of a manifest's strings that gives its description in the app's language; else the manifest's own. */
internal const val DESCRIPTION_KEY = "plugin.description"

/** The key of a manifest's strings that gives its name in the app's language; else the manifest's own. */
internal const val NAME_KEY = "plugin.name"

/** The names of the kinds of data a plugin may read ([JsState]) and of the stored records ([JsHistory]), in the app's language. */
internal val READ_KINDS = mapOf(
    "STEPS" to R.string.jsruntime_kind_steps,
    "HEART_RATE" to R.string.jsruntime_kind_heart_rate,
    "SLEEP" to R.string.jsruntime_kind_sleep,
    "BLOOD_OXYGEN" to R.string.jsruntime_kind_blood_oxygen,
    "WORKOUTS" to R.string.jsruntime_kind_workouts,
    "BATTERY_AND_TEMPERATURE" to R.string.jsruntime_kind_battery_and_temperature,
    "WATCH_SETTINGS" to R.string.jsruntime_kind_watch_settings,
    "BODY_PROFILE" to R.string.jsruntime_kind_body_profile,
    "WATCH_INFO" to R.string.jsruntime_kind_watch_info,
    "PHONE" to R.string.jsruntime_kind_phone,
    "PHONE_BATTERY" to R.string.jsruntime_kind_phone_battery,
    "PHONE_LOCATION" to R.string.jsruntime_kind_phone_location,
    "PHONE_STATE" to R.string.jsruntime_kind_phone_state,
)
/** The names of the event kinds a plugin may receive, in the app's language. */
internal val EVENT_KINDS = mapOf(
    "WATCH_CONNECTION_CHANGED" to R.string.jsruntime_event_watch_connection_changed,
    "WATCH_VALUES_CHANGED" to R.string.jsruntime_event_watch_values_changed,
    "WATCH_SETTING_CHANGED" to R.string.jsruntime_event_watch_setting_changed,
    "WATCH_BUTTON_PRESSED" to R.string.jsruntime_event_watch_button_pressed,
    "WATCH_WORKOUT_RECEIVED" to R.string.jsruntime_event_watch_workout_received,
    "WATCH_LAST_SEEN_CHANGED" to R.string.jsruntime_event_watch_last_seen_changed,
    "WATCH_INFO_CHANGED" to R.string.jsruntime_event_watch_info_changed,
    "PHONE_NOTIFICATION_RECEIVED" to R.string.jsruntime_event_phone_notification_received,
    "DRIVING_STARTED" to R.string.jsruntime_event_driving_started,
    "DRIVING_STOPPED" to R.string.jsruntime_event_driving_stopped,
    "PHONE_ACTIVITY_CHANGED" to R.string.jsruntime_event_phone_activity_changed,
    "SLEEP_STARTED" to R.string.jsruntime_event_sleep_started,
    "SLEEP_STOPPED" to R.string.jsruntime_event_sleep_stopped,
    "HOME_ENTERED" to R.string.jsruntime_event_home_entered,
    "HOME_LEFT" to R.string.jsruntime_event_home_left,
    "AREA_ENTERED" to R.string.jsruntime_event_area_entered,
    "AREA_LEFT" to R.string.jsruntime_event_area_left,
    "DND_CHANGED" to R.string.jsruntime_event_dnd_changed,
    "HOLIDAY_STARTED" to R.string.jsruntime_event_holiday_started,
    "HOLIDAY_ENDED" to R.string.jsruntime_event_holiday_ended,
    "CHARGING_CHANGED" to R.string.jsruntime_event_charging_changed,
    "PHONE_BATTERY_CHANGED" to R.string.jsruntime_event_phone_battery_changed,
    "WATCH_READ_REQUESTED" to R.string.jsruntime_event_watch_read_requested,
    "WATCH_READ_DONE" to R.string.jsruntime_event_watch_read_done,
    "WATCH_READ_FAILED" to R.string.jsruntime_event_watch_read_failed,
    "WATCH_HEALTH_READ_REQUESTED" to R.string.jsruntime_event_watch_health_read_requested,
    "WATCH_HEALTH_READ_DONE" to R.string.jsruntime_event_watch_health_read_done,
    "WATCH_HEALTH_READ_FAILED" to R.string.jsruntime_event_watch_health_read_failed,
    "WATCH_SETTING_CHANGE_REQUESTED" to R.string.jsruntime_event_watch_setting_change_requested,
    "WATCH_SETTING_CHANGE_DONE" to R.string.jsruntime_event_watch_setting_change_done,
    "WATCH_SETTING_CHANGE_FAILED" to R.string.jsruntime_event_watch_setting_change_failed,
    "WATCH_NOTIFICATION_REQUESTED" to R.string.jsruntime_event_watch_notification_requested,
    "WATCH_NOTIFICATION_DONE" to R.string.jsruntime_event_watch_notification_done,
    "WATCH_NOTIFICATION_FAILED" to R.string.jsruntime_event_watch_notification_failed,
    "WATCH_COMMAND_REQUESTED" to R.string.jsruntime_event_watch_command_requested,
    "WATCH_COMMAND_DONE" to R.string.jsruntime_event_watch_command_done,
    "WATCH_COMMAND_FAILED" to R.string.jsruntime_event_watch_command_failed,
    "PLUGIN_ERROR_RECEIVED" to R.string.jsruntime_event_plugin_error_received,
    "PLUGIN_STATUS_CHANGED" to R.string.jsruntime_event_plugin_status_changed,
    "APP_ERROR_RECEIVED" to R.string.jsruntime_event_app_error_received,
    "PLUGIN_STATE_CHANGED" to R.string.jsruntime_event_plugin_state_changed,
    "TIDE_PORT_CHANGED" to R.string.jsruntime_event_tide_port_changed,
    "LOCALE_CHANGED" to R.string.jsruntime_event_locale_changed,
    "UNITS_CHANGED" to R.string.jsruntime_event_units_changed,
    "TIMEZONE_CHANGED" to R.string.jsruntime_event_timezone_changed,
    "WATCH_MODEL_CHANGED" to R.string.jsruntime_event_watch_model_changed,
    "NOTIFICATION_RECEIVED" to R.string.jsruntime_event_notification_received,
    "CONDITION_CHANGED" to R.string.jsruntime_event_condition_changed,
    "WAKEUP_ALARM_STOPPED" to R.string.jsruntime_event_wakeup_alarm_stopped,
    "AWAKE_CHECK_CONFIRMED" to R.string.jsruntime_event_awake_check_confirmed,
    "AWAKE_CHECK_MISSED" to R.string.jsruntime_event_awake_check_missed,
    "TRIGGER_FIRED" to R.string.jsruntime_event_trigger_fired,
    "CALENDAR_EVENT_SOON" to R.string.jsruntime_event_calendar_event_soon,
)
private val RECORD_KINDS = mapOf(
    "days" to R.string.jsruntime_records_days,
    "hours" to R.string.jsruntime_records_hours,
    "heart_rate" to R.string.jsruntime_records_heart_rate,
    "nights" to R.string.jsruntime_records_nights,
    "workouts" to R.string.jsruntime_records_workouts,
    "oxygen" to R.string.jsruntime_records_oxygen,
    "food" to R.string.jsruntime_records_food,
)
