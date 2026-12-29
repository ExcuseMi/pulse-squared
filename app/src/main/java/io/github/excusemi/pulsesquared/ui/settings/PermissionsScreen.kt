package io.github.excusemi.pulsesquared.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.permissions.AppPermission
import io.github.excusemi.pulsesquared.permissions.AppPermissions
import io.github.excusemi.pulsesquared.permissions.PermissionState
import io.github.excusemi.pulsesquared.permissions.PermissionStatus
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Counts up on every return to a screen (ON_RESUME): what reads Android's state reads it again then. */
@Composable
fun rememberResumeCount(): Int {
    val owner = LocalLifecycleOwner.current
    var count by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) count++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return count
}

/** Every row now, read again on each return to the screen and after [extra] changes; null while first read. */
@Composable
fun rememberPermissions(extra: Any? = null): List<PermissionStatus>? {
    val context = LocalContext.current
    val resumed = rememberResumeCount()
    val rows by produceState<List<PermissionStatus>?>(null, resumed, extra) {
        value = withContext(Dispatchers.IO) { runCatching { AppPermissions.read(context) }.getOrNull() }
    }
    return rows
}

/** Asks Android for a permission; once Android no longer shows its dialog, the app's info page opens instead. [onAnswer]: after each answer. */
@Composable
fun rememberPermissionAsk(onAnswer: () -> Unit = {}): (AppPermission) -> Unit {
    val context = LocalContext.current
    var asked by remember { mutableStateOf<Pair<AppPermission, Long>?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        onAnswer()
        val (p, at) = asked ?: return@rememberLauncherForActivityResult
        asked = null
        val ok = result.values.all { it }
        val fast = android.os.SystemClock.elapsedRealtime() - at < io.github.excusemi.pulsesquared.ui.design.RestrictedSettings.FAST_MS
        AppLog.log(LogSource.App, "Permissions: ${p.name} ${if (ok) "allowed" else "refused"}${if (!ok && fast) ", no dialog shown: app info opened" else ""}")
        // Refused before a dialog could show: Android no longer asks, only its app info page can allow it.
        if (!ok && fast) AppPermissions.open(context, AppPermissions.appInfo(context))
    }
    return { p ->
        AppPermissions.request(context, p) { names ->
            asked = p to android.os.SystemClock.elapsedRealtime()
            ask.launch(names)
        }
    }
}

/**
 * App settings > Permissions: every permission and special access the app uses, with what it is for here and its
 * state. Allow asks at once (Android's dialog) or opens Android's own page; back on the page the states are read again.
 */
@Composable
fun PermissionsScreen(onBack: () -> Unit) {
    var answered by remember { mutableIntStateOf(0) }
    val ask = rememberPermissionAsk { answered++ }
    PermissionsContent(rememberPermissions(answered).orEmpty(), onBack, ask)
}

/** The page, stateless: missing first, then not needed now, then allowed, each a named group. */
@Composable
fun PermissionsContent(rows: List<PermissionStatus>, onBack: () -> Unit = {}, onAllow: (AppPermission) -> Unit = {}) {
    SwScreen(stringResource(R.string.perm_title), onBack = onBack) {
        val ordered = AppPermissions.ordered(rows)
        listOf(
            PermissionState.MISSING to R.string.perm_group_missing,
            PermissionState.NOT_NEEDED to R.string.perm_group_optional,
            PermissionState.GRANTED to R.string.perm_group_allowed,
        ).forEach { (state, title) ->
            val part = ordered.filter { it.state == state }
            if (part.isNotEmpty()) GroupCard(
                title = stringResource(title),
                rows = part.map { s -> { PermissionRow(s) { onAllow(s.permission) } } },
                note = if (state == PermissionState.MISSING) stringResource(R.string.perm_note) else null,
                modifier = Modifier.testTag("perm-group:${state.name}"),
            )
        }
    }
}

/** One row: the name, what it is for here, its state with a mark, and Allow while it is not allowed. */
@Composable
fun PermissionRow(s: PermissionStatus, onAllow: () -> Unit) {
    SwListRow(
        stringResource(s.permission.title),
        subtitle = stringResource(s.permission.purpose),
        subtitleLines = 3,
        modifier = Modifier.testTag("perm:${s.permission.name}").searchTarget("permissions/${s.permission.name.lowercase()}"),
        below = { PermissionStateLine(s.state) },
        trailing = if (s.granted) null else {
            { SwButton(stringResource(R.string.perm_allow), onAllow, Modifier.testTag("perm-allow:${s.permission.name}"), kind = ButtonKind.TEXT) }
        },
    )
}

/** The state in words, in ink; the colour only on its mark. */
@Composable
private fun PermissionStateLine(state: PermissionState) {
    val (icon, tint, text) = when (state) {
        PermissionState.GRANTED -> Triple(Icons.Filled.CheckCircle, Sw.colors.steps, R.string.perm_state_granted)
        PermissionState.MISSING -> Triple(Icons.Filled.ErrorOutline, Sw.colors.signal, R.string.perm_state_missing)
        PermissionState.NOT_NEEDED -> Triple(Icons.Filled.RemoveCircleOutline, MaterialTheme.colorScheme.onSurfaceVariant, R.string.perm_state_not_needed)
    }
    Row(Modifier.padding(top = 4.dp).testTag("perm-state:${state.name}"), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** App settings' row: what Android allows, with a count mark of the ones that need the person. */
@Composable
fun PermissionsSettingsRow(attention: Int, onClick: () -> Unit) {
    SwListRow(
        stringResource(R.string.perm_title),
        subtitle = if (attention > 0) pluralStringResource(R.plurals.perm_settings_attention, attention, attention) else stringResource(R.string.perm_settings_sub),
        icon = Icons.Filled.VerifiedUser, opens = true, onClick = onClick,
        titleMark = if (attention > 0) { { CountMark(attention) } } else null,
        modifier = Modifier.testTag(SETTINGS_PERMISSIONS_TAG).searchTarget("settings/permissions"),
    )
}

/** Permissions as a tile of App settings ([io.github.excusemi.pulsesquared.ui.design.TileGrid]): the same words and count as [PermissionsSettingsRow]. */
@Composable
fun permissionsTile(attention: Int, onClick: () -> Unit) = io.github.excusemi.pulsesquared.ui.design.ActionTile(
    stringResource(R.string.perm_title), Icons.Filled.VerifiedUser, onClick,
    subtitle = if (attention > 0) pluralStringResource(R.plurals.perm_settings_attention, attention, attention) else stringResource(R.string.perm_settings_sub),
    mark = if (attention > 0) { { CountMark(attention) } } else null,
    modifier = Modifier.testTag(SETTINGS_PERMISSIONS_TAG).searchTarget("settings/permissions"),
)

/** A small round mark in the signal colour with a count. */
@Composable
fun CountMark(n: Int) {
    Box(
        Modifier.testTag(PERMISSIONS_COUNT_TAG).defaultMinSize(20.dp, 20.dp).clip(CircleShape).background(Sw.colors.signal).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) { Text(n.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.surface) }
}

/**
 * Today's one notice while something that is on misses a permission (the full-screen alarm while a phone alarm is
 * set): the names of what is missing, a tap opens the Permissions page. Nothing shows when all is allowed.
 */
@Composable
fun PermissionsNotice(missing: List<AppPermission>, onOpen: () -> Unit) {
    if (missing.isEmpty()) return
    val names = missing.map { stringResource(it.title) }.joinToString(", ")
    SwCard(Modifier.testTag(PERMISSIONS_NOTICE_TAG), onClick = onOpen) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = Sw.colors.signal, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.perm_notice_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.perm_notice_line, names), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Today's notice, live: read on each return to Today. */
@Composable
fun PermissionsNoticeHost(onOpen: () -> Unit) {
    val rows = rememberPermissions() ?: return
    PermissionsNotice(rows.filter { it.state == PermissionState.MISSING }.map { it.permission }, onOpen)
}

const val SETTINGS_PERMISSIONS_TAG = "settings-permissions"
const val PERMISSIONS_COUNT_TAG = "permissions-count"
const val PERMISSIONS_NOTICE_TAG = "permissions-notice"
