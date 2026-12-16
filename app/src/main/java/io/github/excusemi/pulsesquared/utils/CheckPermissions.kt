package io.github.excusemi.pulsesquared.utils

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.permissions.AppPermissions
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.SwButton

/**
 * The permissions asked when the app starts. Only what the watch link cannot work without ([essential]) holds the
 * app back; the others ([optional]: notifications, location from Android 12) are asked with it on the first start
 * and may be denied: the Permissions page and Today's notice show what is missing. Pure.
 */
object StartPermissions {
    /** Bluetooth's own permissions from Android 12; before that a Bluetooth search needs location. */
    fun essential(sdk: Int): List<String> =
        if (sdk >= Build.VERSION_CODES.S) listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)

    fun optional(sdk: Int): List<String> = buildList {
        if (sdk >= Build.VERSION_CODES.S) {
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.REQUEST_COMPANION_PROFILE_WATCH)
        }
        if (sdk >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** Whether the watch link can work: each essential one allowed (before Android 12: either location). */
    fun linkAllowed(sdk: Int, granted: (String) -> Boolean): Boolean =
        if (sdk >= Build.VERSION_CODES.S) essential(sdk).all(granted) else essential(sdk).any(granted)

    /**
     * What to ask now: nothing once the link can work (an optional one denied is not asked again at each start);
     * else every essential and optional one still missing, as on the first start.
     */
    fun toAsk(sdk: Int, granted: (String) -> Boolean): List<String> =
        if (linkAllowed(sdk, granted)) emptyList() else (essential(sdk) + optional(sdk)).filterNot(granted)

    /** The essential permission's name as the Permissions page shows it. */
    fun essentialTitle(sdk: Int): Int = if (sdk >= Build.VERSION_CODES.S) R.string.perm_bluetooth else R.string.perm_location
}

/** Where the start's permissions are: [ASKING] Android's dialogs are up, [DENIED] the link's own were denied. */
enum class StartPermissionPhase { ASKING, READY, DENIED, DENIED_FOR_GOOD }

const val START_PERMISSIONS_TAG = "start-permissions"

/**
 * Shows [onPermissionsGranted] once the watch link's permissions are allowed. Never closes the app: while Android's
 * dialogs are up, and when the link's own are denied, a short explanation shows (with Allow, or Android's settings
 * page when Android no longer asks).
 */
@Composable
fun CheckPermissions(onPermissionsGranted: @Composable () -> Unit) {
    val context = LocalContext.current
    val activity = context as Activity
    val sdk = Build.VERSION.SDK_INT
    fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    var phase by rememberSaveable {
        mutableStateOf(if (StartPermissions.linkAllowed(sdk, ::has)) StartPermissionPhase.READY else StartPermissionPhase.ASKING)
    }
    // Asked once per start: a turned screen does not ask again while Android's dialog is up.
    var asked by rememberSaveable { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        val denied = results.filterValues { !it }.keys.map { it.substringAfterLast('.') }
        phase = when {
            StartPermissions.linkAllowed(sdk, ::has) -> StartPermissionPhase.READY
            StartPermissions.essential(sdk).any { activity.shouldShowRequestPermissionRationale(it) } -> StartPermissionPhase.DENIED
            else -> StartPermissionPhase.DENIED_FOR_GOOD
        }
        AppLog.log(LogSource.App, "Permissions at start: ${if (denied.isEmpty()) "all allowed" else "denied ${denied.joinToString()}"}; " +
            if (phase == StartPermissionPhase.READY) "the app goes on" else "the watch link waits for ${StartPermissions.essential(sdk).joinToString { it.substringAfterLast('.') }}")
    }

    LaunchedEffect(Unit) {
        if (asked) return@LaunchedEffect
        asked = true
        val ask = StartPermissions.toAsk(sdk, ::has)
        if (ask.isEmpty()) phase = StartPermissionPhase.READY else launcher.launch(ask.toTypedArray())
    }

    // Back from Android's settings page with the permission allowed: go on.
    androidx.lifecycle.compose.LifecycleResumeEffect(phase) {
        if (phase != StartPermissionPhase.READY && phase != StartPermissionPhase.ASKING && StartPermissions.linkAllowed(sdk, ::has)) {
            AppLog.log(LogSource.App, "Permissions at start: the watch link's permissions are allowed now; the app goes on")
            phase = StartPermissionPhase.READY
        }
        onPauseOrDispose { }
    }

    if (phase == StartPermissionPhase.READY) {
        onPermissionsGranted()
    } else {
        StartPermissionsContent(
            phase = phase,
            essential = stringResource(StartPermissions.essentialTitle(sdk)),
            onAllow = { launcher.launch(StartPermissions.essential(sdk).toTypedArray()) },
            onSettings = {
                AppLog.log(LogSource.App, "Permissions at start: opened the app's page in Android settings")
                AppPermissions.open(context, AppPermissions.appInfo(context))
            },
        )
    }
}

/** The explanation behind Android's dialogs, and what to do when the watch link's permission was denied. */
@Composable
fun StartPermissionsContent(phase: StartPermissionPhase, essential: String, onAllow: () -> Unit, onSettings: () -> Unit) {
    Surface(Modifier.fillMaxSize().testTag(START_PERMISSIONS_TAG), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            Text(stringResource(R.string.start_perm_title), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground)
            Text(stringResource(R.string.start_perm_text, essential), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground)
            when (phase) {
                StartPermissionPhase.DENIED -> {
                    Text(stringResource(R.string.start_perm_denied, essential), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground)
                    SwButton(stringResource(R.string.perm_allow), onAllow, Modifier.testTag("start-perm-allow"), ButtonKind.FILLED)
                }
                StartPermissionPhase.DENIED_FOR_GOOD -> {
                    Text(stringResource(R.string.start_perm_denied_settings, essential), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground)
                    SwButton(stringResource(R.string.start_perm_open_settings), onSettings, Modifier.testTag("start-perm-settings"), ButtonKind.FILLED)
                }
                else -> Unit
            }
        }
    }
}
