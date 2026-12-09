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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
)

class WakeUpSectionEvents(
    val onChange: (WakeUpSettings) -> Unit = {},
    val onSound: () -> Unit = {},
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
        WakeUpRuntime.replan(context)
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
            holder.change(settings.copy(sound = uri?.toString()))
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permissionRevision++ }
    // Read again on every return to the page (revision) and after a permission answer.
    val ui = remember(settings, revision, permissionRevision, phone) { uiOf(context, settings, phone) }
    WakeUpSection(ui, WakeUpSectionEvents(
        onChange = holder::change,
        onSound = {
            runCatching {
                sound.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, settings.sound?.let(Uri::parse) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)))
            }
        },
        onFix = { p -> fix(context, p) { ask.launch(it) } },
    ))
}

private fun uiOf(context: Context, settings: WakeUpSettings, phone: Boolean): WakeUpUi {
    val soundName = settings.sound?.let { runCatching { RingtoneManager.getRingtone(context, Uri.parse(it))?.getTitle(context) }.getOrNull() }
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
                add { SettingRowFrame(RowText(stringResource(R.string.wakeup_sound)), onClick = events.onSound) { RowValue(ui.soundName) } }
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
