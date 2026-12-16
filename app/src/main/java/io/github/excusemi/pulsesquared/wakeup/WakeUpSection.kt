package io.github.excusemi.pulsesquared.wakeup

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.ChoiceDialog
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.RowValue
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.Space
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/** What Android must allow for the alarm to ring, and whether it does. */
enum class WakePermission { EXACT, FULL_SCREEN, NOTIFICATIONS, ACTIVITY }

/** What the phone part of "Watch, then phone" shows: how it rings and stops, and what Android must allow. */
data class WakeUpUi(
    val settings: WakeUpSettings,
    val soundName: String,
    /** Each permission the alarm uses, with whether it is granted. */
    val permissions: List<Pair<WakePermission, Boolean>>,
    /** Some alarm wakes with the phone: its sound and proof rows show. */
    val phone: Boolean = true,
    /** A folder as the sound: how many audio files it holds; null when it cannot be read or no folder is chosen. */
    val folderSongs: Int? = null,
    /** The sound test now; null when none plays. */
    val soundTest: SoundTest? = null,
    /** The alarm stream is at 0: the sound test is silent. */
    val alarmVolumeZero: Boolean = false,
)

class WakeUpSectionEvents(
    val onChange: (WakeUpSettings) -> Unit = {},
    /** Opens the phone's alarm tone picker. */
    val onSound: () -> Unit = {},
    /** Opens the file picker for an audio file of the person's own. */
    val onSoundFile: () -> Unit = {},
    /** Opens the folder picker: each wake-up plays one audio file of the folder. */
    val onSoundFolder: () -> Unit = {},
    /** Starts the sound test, or stops it while it plays. */
    val onTestSound: () -> Unit = {},
    val onFix: (WakePermission) -> Unit = {},
)

/** The phone's settings ([WakeUpSettings]) as the Alarms page and the edit sheet change them, saved and planned at once. */
class WakeUpSettingsHolder(private val context: Context) {
    private val store = WakeUpStore(context)
    var settings by mutableStateOf(store.load())
        private set

    fun change(s: WakeUpSettings) {
        settings = s
        store.save(s)
        WakeUpRuntime.replan(context, why = "the wake-up settings changed")
    }
}

/** The phone section of the Alarms page, with its state and the system pickers. */
@Composable
fun WakeUpSectionHost(holder: WakeUpSettingsHolder, phone: Boolean, revision: Int) {
    val context = LocalContext.current
    var permissionRevision by remember { mutableIntStateOf(0) }
    val settings = holder.settings
    val sound = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            @Suppress("DEPRECATION")
            val uri = result.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            val old = holder.settings
            holder.change(old.copy(sound = uri?.toString(), soundFile = null, soundFolder = null))
            releaseFile(context, old)
        }
    }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Kept readable after a restart of the phone, also for files of other apps (a cloud drive).
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            .onFailure { Timber.w(it, "Wake-up: no lasting permission for the picked sound file") }
        val old = holder.settings
        holder.change(old.copy(sound = uri.toString(), soundFile = fileName(context, uri), soundFolder = null))
        if (old.sound != uri.toString()) releaseFile(context, old)
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            .onFailure { Timber.w(it, "Wake-up: no lasting permission for the picked sound folder") }
        val old = holder.settings
        holder.change(old.copy(sound = uri.toString(), soundFile = null, soundFolder = WakeUpFolder.name(context, uri)))
        if (old.sound != uri.toString()) releaseFile(context, old)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permissionRevision++ }
    // Read again on every return to the page (revision) and after a permission answer.
    val base = remember(settings, revision, permissionRevision, phone) { uiOf(context, settings, phone) }
    // The folder's song count is read off the main thread: a cloud provider can be slow or hang. Unknown: name only.
    val tree = settings.sound?.takeIf { settings.soundFolder != null }
    val songs by produceState<Int?>(null, tree, revision) {
        value = tree?.let { t -> withTimeoutOrNull(FOLDER_COUNT_MILLIS) { runInterruptible(Dispatchers.IO) { WakeUpFolder.count(context, Uri.parse(t)) } } }
    }
    val test by WakeUpSoundTest.state.collectAsState()
    // The test stops when the page is left or the app goes to the background.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) WakeUpSoundTest.stop() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); WakeUpSoundTest.stop() }
    }
    // The alarm volume is read again when a test starts or ends, so a change made meanwhile shows.
    val volumeZero = remember(revision, test?.playing) { WakeUpSoundTest.volumeZero(context) }
    val ui = base.copy(folderSongs = songs, soundTest = test, alarmVolumeZero = volumeZero)
    WakeUpSection(ui, WakeUpSectionEvents(
        onChange = holder::change,
        onSound = {
            runCatching {
                sound.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, settings.sound?.takeIf { settings.soundFile == null && settings.soundFolder == null }?.let(Uri::parse) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)))
            }
        },
        onSoundFile = { runCatching { file.launch(arrayOf("audio/*")) } },
        onSoundFolder = { runCatching { folder.launch(null) } },
        onTestSound = { if (test?.playing == true) WakeUpSoundTest.stop() else WakeUpSoundTest.start(context, holder.settings, base.soundName) },
        onFix = { p -> fix(context, p) { ask.launch(it) } },
    ))
}

/** How long the folder's song count may take before the row shows the folder's name only. */
private const val FOLDER_COUNT_MILLIS = 4_000L

/** The shown name of a picked file; its last path part when the provider gives none. */
private fun fileName(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: uri.toString()

/** The file or folder of [old] is no longer the sound: its lasting permission is given back. */
private fun releaseFile(context: Context, old: WakeUpSettings) {
    if (old.soundFile == null && old.soundFolder == null) return
    WakeUpFolder.release(context, old.sound?.let(Uri::parse) ?: return)
}

private fun uiOf(context: Context, settings: WakeUpSettings, phone: Boolean): WakeUpUi {
    val soundName = settings.soundFolder ?: settings.soundFile
        ?: settings.sound?.let { runCatching { RingtoneManager.getRingtone(context, Uri.parse(it))?.getTitle(context) }.getOrNull() }
        ?: context.getString(R.string.wakeup_default_sound)
    return WakeUpUi(settings, soundName, permissionsOf(context), phone)
}

fun permissionsOf(context: Context): List<Pair<WakePermission, Boolean>> {
    val nm = context.getSystemService(NotificationManager::class.java)
    return listOf(
        WakePermission.EXACT to WakeUpRuntime.canSchedule(context),
        WakePermission.NOTIFICATIONS to NotificationManagerCompat.from(context).areNotificationsEnabled(),
        WakePermission.FULL_SCREEN to (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || nm?.canUseFullScreenIntent() == true),
        WakePermission.ACTIVITY to (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED),
    )
}

/** Opens the place where [p] is allowed: the system's own page, or the permission question. */
internal fun fix(context: Context, p: WakePermission, ask: (String) -> Unit) {
    val pkg = Uri.parse("package:${context.packageName}")
    val intent = when (p) {
        WakePermission.EXACT -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg) else null
        WakePermission.FULL_SCREEN -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg) else null
        WakePermission.NOTIFICATIONS -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ask(Manifest.permission.POST_NOTIFICATIONS); return
            }
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
        WakePermission.ACTIVITY -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { ask(Manifest.permission.ACTIVITY_RECOGNITION); return }
            null
        }
    } ?: Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}

/** When the phone rings (only for "Watch, then phone"): its sound, the proof and snoozes, then what Android must allow. Stateless, for the pictures. */
@Composable
fun WakeUpSection(ui: WakeUpUi, events: WakeUpSectionEvents = WakeUpSectionEvents()) {
    val s = ui.settings
    Column(verticalArrangement = Arrangement.spacedBy(Space.row)) {
        if (ui.phone) {
            SectionLabel(stringResource(R.string.wakealarm_phone_title))
            val rows = buildList<@Composable () -> Unit> {
                add {
                    val n = WakeUpSettings.PHONE_DELAYS
                    ChoiceRow(stringResource(R.string.wakeup_phone_after), phoneAfterText(s.phoneMinutes), n.map { phoneAfterText(it) }, n.indexOf(s.phoneMinutes),
                        subtitle = stringResource(R.string.wakeup_phone_after_sub), modifier = Modifier.testTag("wakeup-phone-after")) { events.onChange(s.copy(phoneMinutes = n[it])) }
                }
                add { SoundRow(ui.soundName, folderSubtitle(ui), if (s.soundFolder != null) 2 else if (s.soundFile != null) 1 else 0, events) }
                if (s.soundFolder != null) add {
                    val n = FolderOrder.entries
                    ChoiceRow(stringResource(R.string.wakeup_folder_order), folderOrderText(s.folderOrder), n.map { folderOrderText(it) }, n.indexOf(s.folderOrder),
                        modifier = Modifier.testTag("wakeup-folder-order")) { events.onChange(s.copy(folderOrder = n[it])) }
                }
                add { SoundTestRow(ui, events.onTestSound) }
                add {
                    val n = WakeUpSettings.FADES
                    ChoiceRow(stringResource(R.string.wakeup_fade), fadeText(s.fadeSeconds), n.map { fadeText(it) }, n.indexOf(s.fadeSeconds),
                        subtitle = stringResource(R.string.wakeup_fade_sub), modifier = Modifier.testTag("wakeup-fade")) { events.onChange(s.copy(fadeSeconds = n[it])) }
                }
                val proofs = ProofKind.entries
                add {
                    ChoiceRow(stringResource(R.string.wakeup_proof), proofName(s), proofs.map { proofLabel(it) }, proofs.indexOf(s.proof),
                        subtitle = proofHint(s.proof, ui)) { events.onChange(s.copy(proof = proofs[it])) }
                }
                if (s.proof == ProofKind.STEPS) add {
                    val n = WakeUpSettings.STEPS
                    ChoiceRow(stringResource(R.string.wakeup_step_count), s.steps.toString(), n.map(Int::toString), n.indexOf(s.steps)) { events.onChange(s.copy(steps = n[it])) }
                }
                if (s.proof == ProofKind.WATCH_BUTTON) add {
                    val n = WakeUpSettings.PRESSES
                    ChoiceRow(stringResource(R.string.wakeup_press_count), s.watchPresses.toString(), n.map(Int::toString), n.indexOf(s.watchPresses)) { events.onChange(s.copy(watchPresses = n[it])) }
                }
                add {
                    val n = WakeUpSettings.SNOOZES
                    ChoiceRow(stringResource(R.string.wakeup_snooze_count), snoozeText(s.snoozes), n.map { snoozeText(it) }, n.indexOf(s.snoozes)) { events.onChange(s.copy(snoozes = n[it])) }
                }
            }
            GroupCard(rows = rows, note = stringResource(R.string.wakealarm_phone_note), modifier = Modifier.testTag("wakeup"))
        }
        // Only what Android still has to allow: with everything allowed there is nothing to show.
        val missing = ui.permissions.filter { (p, ok) -> !ok && (ui.phone || p != WakePermission.FULL_SCREEN) }
        if (missing.isNotEmpty()) {
            SectionLabel(stringResource(R.string.wakeup_permissions))
            GroupCard(rows = missing.map { (p, ok) -> { PermissionRow(p, ok) { events.onFix(p) } } },
                note = stringResource(R.string.wakeup_permissions_note))
        }
    }
}

/** Heavy sleeper: the phone rings at full volume and never gives up without the proof. */
@Composable
fun HeavySleeperRow(on: Boolean, onChange: (Boolean) -> Unit) {
    SettingSwitchRow(RowText(stringResource(R.string.wakeup_heavy),
        stringResource(if (on) R.string.wakeup_heavy_on_sub else R.string.wakeup_heavy_off_sub)), on, onChange)
}

/** Awake check: for an hour after the alarm, asks "Are you awake?" when no sign of being up comes. */
@Composable
fun AwakeCheckRow(on: Boolean, onChange: (Boolean) -> Unit) {
    SettingSwitchRow(RowText(stringResource(R.string.wakeup_awake_check), stringResource(R.string.wakeup_awake_check_sub)), on, onChange)
}

/** Also when I'm already up: the alarm rings even when you were up before its window ([AlarmSkip]). */
@Composable
fun AlsoWhenUpRow(on: Boolean, onChange: (Boolean) -> Unit) {
    SettingSwitchRow(RowText(stringResource(R.string.wakeup_also_when_up), stringResource(R.string.wakeup_also_when_up_sub)), on, onChange)
}

/**
 * The sound: one of the phone's alarm tones, a file or a folder of the person's own, picked after a choice between
 * the three. [kind]: 0 a tone, 1 a file, 2 a folder.
 */
@Composable
private fun SoundRow(name: String, subtitle: String?, kind: Int, events: WakeUpSectionEvents) {
    var choosing by remember { mutableStateOf(false) }
    val title = stringResource(R.string.wakeup_sound)
    SettingRowFrame(RowText(title, subtitle), onClick = { choosing = true }, modifier = Modifier.testTag("wakeup-sound")) { RowValue(name) }
    if (choosing) ChoiceDialog(title, listOf(stringResource(R.string.wakeup_sound_tones), stringResource(R.string.wakeup_sound_file),
        stringResource(R.string.wakeup_sound_folder)), kind, {
        choosing = false
        when (it) { 0 -> events.onSound(); 1 -> events.onSoundFile(); else -> events.onSoundFolder() }
    }, { choosing = false })
}

/**
 * "Test sound": plays the chosen sound as a wake-up would, at the alarm volume at once; "Stop" while it plays. The
 * line under it names what plays and why a phone tone plays instead; a silent alarm volume comes first.
 */
@Composable
private fun SoundTestRow(ui: WakeUpUi, onTap: () -> Unit) {
    val t = ui.soundTest
    val playing = t?.playing == true
    val what = when (t?.fallback) {
        null -> t?.song?.let { stringResource(R.string.wakeup_test_playing, it) }
        SoundTestFallback.FOLDER_EMPTY -> stringResource(R.string.wakeup_test_folder_empty)
        SoundTestFallback.FOLDER_GONE -> stringResource(R.string.wakeup_test_folder_gone)
        SoundTestFallback.FOLDER_NOT_ALLOWED -> stringResource(R.string.wakeup_test_folder_not_allowed)
        SoundTestFallback.CHOSEN_FAILED -> stringResource(R.string.wakeup_test_failed, t.song ?: ui.soundName)
        SoundTestFallback.NOTHING -> stringResource(R.string.wakeup_test_nothing)
    }
    val warning = if (ui.alarmVolumeZero) stringResource(R.string.wakeup_test_volume_zero) else null
    val text = RowText(stringResource(if (playing) R.string.wakeup_test_stop else R.string.wakeup_test),
        subtitle = warning ?: what ?: stringResource(R.string.wakeup_test_sub), status = if (warning != null) what else null)
    SettingRowFrame(text, onClick = onTap, modifier = Modifier.testTag("wakeup-test-sound")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (warning != null) {
                Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = Sw.colors.signal, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Icon(if (playing) Icons.Filled.Stop else Icons.Filled.PlayArrow, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp))
        }
    }
}

/** Under Sound with a folder: how many songs it holds; null while unknown. */
@Composable
private fun folderSubtitle(ui: WakeUpUi): String? {
    val songs = ui.folderSongs ?: return null
    return if (ui.settings.soundFolder == null) null else pluralStringResource(R.plurals.wakeup_sound_folder_songs, songs, songs)
}

@Composable
private fun folderOrderText(o: FolderOrder): String = stringResource(when (o) {
    FolderOrder.RANDOM -> R.string.wakeup_folder_random
    FolderOrder.IN_ORDER -> R.string.wakeup_folder_in_order
})

@Composable
private fun fadeText(seconds: Int): String = when {
    seconds <= 0 -> stringResource(R.string.wakeup_fade_now)
    seconds % 60 == 0 -> stringResource(R.string.minutes_short, seconds / 60)
    else -> stringResource(R.string.wakeup_fade_seconds, seconds)
}

@Composable
private fun phoneAfterText(minutes: Int): String =
    if (minutes == WakeUpSettings.NEVER) stringResource(R.string.wakeup_phone_never) else stringResource(R.string.minutes_short, minutes)

@Composable
private fun snoozeText(n: Int): String = if (n == 0) stringResource(R.string.wakeup_snooze_none)
    else pluralStringResource(R.plurals.wakeup_snooze_value, n, n, WakeUpMachine.SNOOZE.toMinutes())

@Composable
private fun proofLabel(k: ProofKind): String = stringResource(when (k) {
    ProofKind.STEPS -> R.string.wakeup_proof_steps
    ProofKind.UPRIGHT -> R.string.wakeup_proof_upright
    ProofKind.SUM -> R.string.wakeup_proof_sum
    ProofKind.WATCH_BUTTON -> R.string.wakeup_proof_watch
})

@Composable
private fun proofName(s: WakeUpSettings): String = when (s.proof) {
    ProofKind.STEPS -> pluralStringResource(R.plurals.wakeup_proof_steps_value, s.steps, s.steps)
    ProofKind.WATCH_BUTTON -> pluralStringResource(R.plurals.wakeup_proof_watch_value, s.watchPresses, s.watchPresses)
    else -> proofLabel(s.proof)
}

/** What happens when the phone cannot check the chosen proof. */
@Composable
private fun proofHint(k: ProofKind, ui: WakeUpUi): String? = when (k) {
    ProofKind.STEPS -> if (ui.permissions.any { it.first == WakePermission.ACTIVITY && !it.second }) stringResource(R.string.wakeup_proof_steps_missing) else null
    ProofKind.WATCH_BUTTON -> stringResource(R.string.wakeup_proof_watch_sub)
    else -> null
}

@Composable
internal fun ChoiceRow(title: String, value: String, options: List<String>, selected: Int, subtitle: String? = null, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    SettingRowFrame(RowText(title, subtitle), onClick = { choosing = true }, modifier = modifier) { RowValue(value) }
    if (choosing) ChoiceDialog(title, options, selected, { choosing = false; onPick(it) }, { choosing = false })
}

@Composable
internal fun PermissionRow(p: WakePermission, granted: Boolean, onFix: () -> Unit) {
    val (title, why) = when (p) {
        WakePermission.EXACT -> R.string.wakeup_perm_exact to R.string.wakeup_perm_exact_why
        WakePermission.FULL_SCREEN -> R.string.wakeup_perm_fullscreen to R.string.wakeup_perm_fullscreen_why
        WakePermission.NOTIFICATIONS -> R.string.wakeup_perm_notifications to R.string.wakeup_perm_notifications_why
        WakePermission.ACTIVITY -> R.string.wakeup_perm_activity to R.string.wakeup_perm_activity_why
    }
    SettingRowFrame(RowText(stringResource(title), stringResource(why)), onClick = if (granted) null else onFix,
        modifier = Modifier.testTag("wakeup-permission:${p.name}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Allowed is quiet (a green check, muted text); only what still needs a fix stands out.
            if (granted) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = Sw.colors.steps, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.wakeup_perm_ok), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = Sw.colors.signal, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.wakeup_perm_fix), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}
