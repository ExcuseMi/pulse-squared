package io.github.excusemi.pulsesquared.ui.today

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.plugin.healthconnect.SinkStatus
import io.github.excusemi.pulsesquared.plugins.ui.FirstOnDialog
import io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.Space
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.utils.LocalDataStorage

/**
 * The start after the first watch is paired: three steps (pair, profile and step goal, the apps that notify the
 * watch) and, where the phone has Health Connect, a fourth (turn on sending to it), on Today until they are done or
 * skipped, then never again. A phone that had a watch before never gets it.
 */
object FirstRun {
    const val KEY_PENDING = "first_run_pending"
    const val KEY_DONE = "first_run_done"
    const val KEY_PROFILE = "first_run_profile"
    /** Notifications were asked for after the first pairing (once, allowed or not). */
    const val KEY_NOTIFICATIONS = "first_run_notifications"

    /** Whether the card shows, from what is stored. Pure. */
    fun shows(pending: String?, done: String?): Boolean = pending != null && done == null

    /** A watch is being added: the start is due when it is the first one. */
    fun watchAdded(context: Context, hadWatches: Boolean) {
        if (!hadWatches && LocalDataStorage.get(context, KEY_DONE) == null) LocalDataStorage.put(context, KEY_PENDING, System.currentTimeMillis().toString())
    }

    fun shows(context: Context) = shows(LocalDataStorage.get(context, KEY_PENDING), LocalDataStorage.get(context, KEY_DONE))

    /** After a restore: the card is done when the restore brings a set-up app ([setUpBy]). True when this ended it. */
    fun restored(context: Context, settings: Map<String, String>, history: Set<String>): Boolean {
        if (!setUpBy(settings, history) || LocalDataStorage.get(context, KEY_DONE) != null) return false
        finish(context)
        return true
    }

    fun finish(context: Context) = LocalDataStorage.put(context, KEY_DONE, "true")

    /**
     * Whether a restore brings a set-up app: a watch in its settings (the watch list, a watch id) or a watch's history.
     * Then the start is done: the card never shows for it, before or after the watch is paired here. Pure.
     */
    fun setUpBy(settings: Map<String, String>, history: Set<String>): Boolean =
        history.isNotEmpty() || settings["DeviceAddresses"].orEmpty().isNotBlank() ||
            settings.keys.any { it.startsWith(io.github.excusemi.pulsesquared.watch.WatchIdentity.KEY) }

    /** The Health Connect step: null (not shown) without Health Connect on the phone, else done when its plugin is on. Pure. */
    fun healthConnectStep(available: Boolean, on: Boolean): Boolean? = if (available) on else null
}

/** The live card; [onOpenProfile] opens the health settings (profile, step goal), [onOpenApps] the apps that notify the watch. */
@Composable
fun FirstRunCard(onOpenProfile: () -> Unit, onOpenApps: () -> Unit, connected: Boolean = true) {
    val context = LocalContext.current
    var changed by remember { mutableIntStateOf(0) }
    val shows = remember(changed) { runCatching { FirstRun.shows(context) }.getOrDefault(false) }
    if (!shows) return
    fun visited(k: String) = LocalDataStorage.get(context, k) != null
    val profile = remember(changed) { visited(FirstRun.KEY_PROFILE) }
    // Done once a routine that forwards phone notifications from a picked app is on; opening the step is not enough.
    val routines = remember { runCatching { io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(context) }.getOrNull() }?.all?.collectAsState()?.value.orEmpty()
    val apps = io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.chosenApps(routines).isNotEmpty()
    // Health Connect: turned on here as on its page (what it uses first, then Health Connect's own permission screen).
    val hub = remember { runCatching { context.appEntry().pluginHub() }.getOrNull() }
    val states = hub?.runtime?.states?.collectAsState()?.value.orEmpty()
    val paused = hub?.paused?.collectAsState()?.value.orEmpty()
    val available by produceState(false, hub) {
        value = hub != null && withContext(Dispatchers.IO) { HealthConnectFeature.sinkStatus(context) == SinkStatus.AVAILABLE }
    }
    val hc = FirstRun.healthConnectStep(available, HealthConnectFeature.isOn(states, paused))
    var asking by remember { mutableStateOf(false) }
    val turnOn = { hub?.let { it.markAccessShown(HealthConnectFeature.ID); it.setEnabled(HealthConnectFeature.ID, true) }; Unit }
    FirstRunContent(
        profile, apps, connected = connected,
        onProfile = { LocalDataStorage.put(context, FirstRun.KEY_PROFILE, "true"); changed++; onOpenProfile() },
        onApps = onOpenApps,
        onFinish = { FirstRun.finish(context); changed++ },
        healthConnectDone = hc,
        onHealthConnect = { if (hub?.accessShown(HealthConnectFeature.ID) == true) turnOn() else asking = true },
    )
    val plugin = hub?.runtime?.plugin(HealthConnectFeature.ID)
    if (asking && plugin != null) FirstOnDialog(plugin, onTurnOn = { asking = false; turnOn() }, onCancel = { asking = false })
    NotificationsAsk()
}

/**
 * After the first pairing: Android's notifications permission, asked once with why (the watch link, alarms,
 * reminders), not at the app's first start.
 */
@Composable
private fun NotificationsAsk() {
    val context = LocalContext.current
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return
    var show by remember {
        mutableStateOf(LocalDataStorage.get(context, FirstRun.KEY_NOTIFICATIONS) == null &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Notifications permission after pairing: ${if (ok) "allowed" else "denied"}")
    }
    if (!show) return
    val done = { LocalDataStorage.put(context, FirstRun.KEY_NOTIFICATIONS, "true"); show = false }
    io.github.excusemi.pulsesquared.ui.design.SwDialog(stringResource(R.string.perm_notifications), onDismiss = done,
        confirm = stringResource(R.string.perm_allow), onConfirm = { done(); launcher.launch(android.Manifest.permission.POST_NOTIFICATIONS) },
        dismiss = stringResource(R.string.device_not_now)) { Text(stringResource(R.string.perm_notifications_why)) }
}

/**
 * Stateless, for the pictures: the paired step done (and whether the watch is connected now), the profile done once opened, the apps once a routine forwards from one; Skip, or Done when all are.
 * [healthConnectDone] null: no Health Connect step; else done once its plugin is on (a tap turns it on).
 */
@Composable
fun FirstRunContent(
    profileDone: Boolean, appsDone: Boolean, connected: Boolean = true, onProfile: () -> Unit = {}, onApps: () -> Unit = {}, onFinish: () -> Unit = {},
    healthConnectDone: Boolean? = null, onHealthConnect: () -> Unit = {},
) {
    // One compact card: the title with "1 of 4 done" and Skip (Done once all are) on one line, a thin bar, then the steps.
    val steps = listOfNotNull(true, profileDone, appsDone, healthConnectDone)
    val all = profileDone && appsDone && healthConnectDone != false
    GroupCard(Modifier.testTag("first-run"), rows = listOf<@Composable () -> Unit>(
            {
                androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().padding(start = Space.inner, end = 6.dp, top = 6.dp, bottom = 14.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.firstrun_title), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.firstrun_progress, steps.count { it }, steps.size), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("first-run-progress"))
                        }
                        SwButton(stringResource(if (all) R.string.firstrun_done else R.string.firstrun_skip), onFinish,
                            kind = if (all) ButtonKind.FILLED else ButtonKind.TEXT, modifier = Modifier.padding(end = if (all) 10.dp else 0.dp).testTag("first-run-finish"))
                    }
                    io.github.excusemi.pulsesquared.ui.design.SwProgressBar(steps.count { it } / steps.size.toFloat(), Modifier.padding(top = 8.dp, end = 10.dp))
                }
            },
            { Step(stringResource(R.string.firstrun_pair), stringResource(if (connected) R.string.firstrun_pair_done else R.string.firstrun_pair_away), Icons.Filled.CheckCircle, true, null, "first-run-pair") },
            { Step(stringResource(R.string.firstrun_profile), stringResource(R.string.firstrun_profile_sub), Icons.Filled.Person, profileDone, onProfile, "first-run-profile", opens = true) },
            { Step(stringResource(R.string.firstrun_apps), stringResource(R.string.firstrun_apps_sub), Icons.Filled.Notifications, appsDone, onApps, "first-run-apps", opens = true) },
        ) + listOfNotNull(healthConnectDone?.let { done -> @Composable {
            Step(stringResource(R.string.firstrun_hc), stringResource(if (done) R.string.firstrun_hc_done else R.string.firstrun_hc_sub), Icons.Filled.MonitorHeart, done,
                onHealthConnect.takeIf { !done }, "first-run-health-connect")
        } }))
}

@Composable
private fun Step(title: String, line: String, icon: androidx.compose.ui.graphics.vector.ImageVector, done: Boolean, onClick: (() -> Unit)?, tag: String, opens: Boolean = false) {
    SwListRow(title, subtitle = line, icon = if (done) Icons.Filled.CheckCircle else icon, iconTint = if (done) Sw.colors.steps else MaterialTheme.colorScheme.primary,
        onClick = onClick, opens = opens, modifier = Modifier.testTag(tag))
}
