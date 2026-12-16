package io.github.excusemi.pulsesquared.ui.healthconnect

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.ui.design.ListRowTextStart
import io.github.excusemi.pulsesquared.ui.design.Space
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.plugin.healthconnect.HealthConnectPlugin
import io.github.excusemi.pulsesquared.plugins.ui.FirstOnDialog
import io.github.excusemi.pulsesquared.plugins.ui.PluginsViewModel
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.Kind
import io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.State
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** What the row's one action does: turn the plugin on, ask its permissions, or get Health Connect. */
enum class HcAction { TURN_ON, ALLOW, INSTALL }

fun actionOf(state: State?): HcAction? = when (state) {
    State.Off -> HcAction.TURN_ON
    is State.NoPermission -> HcAction.ALLOW
    is State.Unavailable -> HcAction.INSTALL
    is State.On, null -> null
}

/**
 * Settings' Health Connect row, live: its status line from the plugin's switch, permissions and last write, and the
 * one action that fixes it. A tap opens the plugin's own page ([onOpen]).
 */
@Composable
fun HealthConnectRow(onOpen: () -> Unit, vm: PluginsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val states by vm.states.collectAsState()
    val missing by vm.permissions.collectAsState()
    val health by vm.health.collectAsState()
    val paused by vm.paused.collectAsState()
    val id = HealthConnectFeature.ID
    // A write changes the plugin's status line: read again then; the store and Health Connect off the main thread.
    val state by produceState<State?>(null, states[id], missing[id], health[id]?.okText, id in paused) {
        value = withContext(Dispatchers.IO) { runCatching { HealthConnectFeature.read(context.appEntry().pluginHub()) }.getOrNull() }
    }
    var asking by remember { mutableStateOf(false) }
    HealthConnectRowContent(state, onOpen) { a ->
        when (a) {
            HcAction.TURN_ON -> if (vm.accessShown(id)) vm.switchTo(id, true) else asking = true
            HcAction.ALLOW -> vm.requestPermissions(id)
            HcAction.INSTALL -> openStore(context)
        }
    }
    val plugin = vm.plugin(id)
    if (asking && plugin != null) FirstOnDialog(plugin, onTurnOn = { vm.markAccessShown(id); asking = false; vm.switchTo(id, true) }, onCancel = { asking = false })
}

/** Stateless, for the tests and pictures: [state] null while it is read. */
@Composable
fun HealthConnectRowContent(state: State?, onOpen: () -> Unit = {}, onAction: (HcAction) -> Unit = {}) {
    // On and off has one home, App settings > Your data (and its page): here no Turn on, only the fix of a problem.
    val action = actionOf(state)?.takeIf { it != HcAction.TURN_ON }
    SwListRow(
        HC_NAME, subtitle = state?.let { statusLine(it) }, opens = true, onClick = onOpen, modifier = Modifier.testTag("settings-health-connect"),
        icon = Icons.Filled.MonitorHeart,
        trailing = action?.let { a -> { SwButton(actionLabel(a), { onAction(a) }, kind = ButtonKind.TEXT, modifier = Modifier.testTag("health-connect-action")) } },
    )
}

/**
 * App settings > Your data: Health Connect on or off with what it does, live. Turning it on asks its permissions
 * (the hub does, as the plugin's own switch); the line under it says what is wrong, with the one fix.
 */
@Composable
fun HealthConnectSettingsRow(vm: PluginsViewModel) {
    val context = LocalContext.current
    val states by vm.states.collectAsState()
    val missing by vm.permissions.collectAsState()
    val health by vm.health.collectAsState()
    val paused by vm.paused.collectAsState()
    val id = HealthConnectFeature.ID
    val state by produceState<State?>(null, states[id], missing[id], health[id]?.okText, id in paused) {
        value = withContext(Dispatchers.IO) { runCatching { HealthConnectFeature.read(context.appEntry().pluginHub()) }.getOrNull() }
    }
    var asking by remember { mutableStateOf(false) }
    HealthConnectSwitchContent(state,
        onSwitch = { on -> if (!on) vm.switchTo(id, false) else if (vm.accessShown(id)) vm.switchTo(id, true) else asking = true },
        onAction = { a -> if (a == HcAction.INSTALL) openStore(context) else vm.requestPermissions(id) })
    val plugin = vm.plugin(id)
    if (asking && plugin != null) FirstOnDialog(plugin, onTurnOn = { vm.markAccessShown(id); asking = false; vm.switchTo(id, true) }, onCancel = { asking = false })
}

/** Stateless, for the tests and pictures: the switch and what it does; under it the state when on or wrong ([state] null while read). */
@Composable
fun HealthConnectSwitchContent(state: State?, onSwitch: (Boolean) -> Unit = {}, onAction: (HcAction) -> Unit = {}) {
    val on = state is State.On || state is State.NoPermission
    val can = state != null && (state !is State.Unavailable)
    Column(Modifier.testTag(HC_SETTINGS_TAG).searchTarget("settings/health-connect")) {
        SwListRow(
            HC_NAME, subtitle = stringResource(R.string.hc_settings_line), icon = Icons.Filled.MonitorHeart,
            onClick = { if (can) onSwitch(!on) },
            trailing = { androidx.compose.material3.Switch(checked = on, onCheckedChange = { if (can) onSwitch(it) }, enabled = can, modifier = Modifier.testTag("health-connect-switch")) },
        )
        if (state != null && state != State.Off) {
            val fix = when (state) {
                is State.NoPermission -> HcAction.ALLOW
                is State.Unavailable -> HcAction.INSTALL
                else -> null
            }
            Row(Modifier.fillMaxWidth().padding(start = ListRowTextStart, end = Space.inner, bottom = if (fix == null) 12.dp else 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(statusLine(state), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                if (fix != null) SwButton(
                    stringResource(when {
                        fix == HcAction.ALLOW -> R.string.hc_fix
                        (state as State.Unavailable).update -> R.string.plugin_action_update
                        else -> R.string.plugin_action_install
                    }),
                    { onAction(fix) }, kind = ButtonKind.TEXT, modifier = Modifier.testTag("health-connect-fix"),
                )
            }
        }
    }
}

const val HC_SETTINGS_TAG = "settings-health-connect-switch"

@Composable
private fun actionLabel(a: HcAction): String = stringResource(when (a) {
    HcAction.TURN_ON -> R.string.misc_turn_on
    HcAction.ALLOW -> R.string.plugin_action_allow
    HcAction.INSTALL -> R.string.plugin_action_install
})

/** "Steps, sleep, heart rate, workouts · last sent 14:20", "Off", or what is wrong. */
@Composable
fun statusLine(state: State, today: LocalDate = LocalDate.now()): String = when (state) {
    State.Off -> stringResource(R.string.off)
    is State.Unavailable -> stringResource(if (state.update) R.string.hc_needs_update else R.string.hc_not_installed)
    is State.NoPermission -> if (state.stillNeeded > 0) pluralStringResource(R.plurals.hc_permissions_still_needed, state.stillNeeded, state.stillNeeded)
        else stringResource(if (state.removed) R.string.hc_permissions_removed else R.string.hc_needs_permission)
    is State.On -> {
        val kinds = state.kinds.map { stringResource(kindName(it)) }.joinToString(", ").replaceFirstChar { it.uppercase() }
        val at = state.lastWrite
        if (kinds.isEmpty() || at == null) stringResource(R.string.hc_nothing_sent)
        else stringResource(R.string.hc_sent_line, kinds, HealthConnectFeature.sentAt(at, today, io.github.excusemi.pulsesquared.i18n.hour24()))
    }
}

private fun kindName(k: Kind): Int = when (k) {
    Kind.STEPS -> R.string.hc_kind_steps
    Kind.SLEEP -> R.string.hc_kind_sleep
    Kind.HEART_RATE -> R.string.hc_kind_heart_rate
    Kind.BLOOD_OXYGEN -> R.string.hc_kind_blood_oxygen
    Kind.WORKOUTS -> R.string.hc_kind_workouts
    Kind.FOOD -> R.string.hc_kind_food
}

/** Health Connect in the Play Store (its onboarding when installed from there), as the plugin's own page does it. */
fun openStore(context: android.content.Context) {
    val market = Uri.parse("market://details?id=${HealthConnectPlugin.HC_PACKAGE}&url=healthconnect%3A%2F%2Fonboarding")
    val web = Uri.parse("https://play.google.com/store/apps/details?id=${HealthConnectPlugin.HC_PACKAGE}")
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, market).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, web).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}

/** The muted line on a night or a workout the plugin wrote; nothing otherwise. */
@Composable
fun SentNote(sent: Boolean) {
    if (sent) Text(stringResource(R.string.hc_sent_note), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("hc-sent"))
}

/** Whether [ledgerKey] was sent, read off the main thread; false without the app (a test, a preview). */
suspend fun sentNow(context: android.content.Context, ledgerKey: String?): Boolean = withContext(Dispatchers.IO) {
    runCatching { HealthConnectFeature.sent(context.appEntry().pluginHub(), ledgerKey) }.getOrDefault(false)
}

/** The name, the same in every language. */
const val HC_NAME = "Health Connect"
