package io.github.excusemi.pulsesquared.ui.design

import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.excusemi.pulsesquared.R

/**
 * Android 13 and later block some settings (SMS, notification access) for apps installed from a file until the
 * person allows "restricted settings" on the app's info page. Android then refuses at once, without its dialog.
 */
object RestrictedSettings {
    /** Faster than a person can read and tap Android's dialog: it never showed. */
    const val FAST_MS = 600L

    private const val OP = "android:access_restricted_settings"

    fun applies(sdk: Int): Boolean = sdk >= Build.VERSION_CODES.TIRAMISU

    /**
     * A permission request refused without Android's dialog: refused, nothing to explain first, answered faster than a
     * tap, on a phone that restricts, and the app is (or may be, [restricted] null) restricted. Pure.
     */
    fun refusedUnseen(sdk: Int, granted: Boolean, rationale: Boolean, elapsedMs: Long, restricted: Boolean?): Boolean =
        applies(sdk) && !granted && !rationale && elapsedMs in 0 until FAST_MS && restricted != false

    /** Back from notification access without it, on a phone that restricts, and the app is (or may be) restricted. Pure. */
    fun accessBlocked(sdk: Int, granted: Boolean, restricted: Boolean?): Boolean = applies(sdk) && !granted && restricted != false

    /** Whether this app's restricted settings are blocked: true, false, or null when Android does not say. */
    fun restricted(context: Context): Boolean? {
        if (!applies(Build.VERSION.SDK_INT)) return false
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = runCatching { ops?.unsafeCheckOpNoThrow(OP, Process.myUid(), context.packageName) }.getOrNull()
        if (mode == AppOpsManager.MODE_ERRORED) return true
        // Installed from a store: never restricted. From a file: newer Androids keep the block elsewhere, so unknown.
        val source = runCatching { context.packageManager.getInstallSourceInfo(context.packageName).packageSource }.getOrNull()
        return when (source) {
            PackageInstaller.PACKAGE_SOURCE_STORE -> false
            PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE, PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE -> if (mode == AppOpsManager.MODE_ALLOWED && Build.VERSION.SDK_INT < 35) false else null
            else -> if (mode == AppOpsManager.MODE_ALLOWED) false else null
        }
    }

    /** This app's info page, where ⋮ holds "Allow restricted settings". */
    fun openAppInfo(context: Context) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun activity(context: Context): Activity? {
        var c: Context? = context
        while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
        return null
    }
}

/** Runs the action given to the returned function once, when the screen comes back after leaving (another app's page). */
@Composable
fun rememberOnReturn(): (() -> Unit) -> Unit {
    val owner = LocalLifecycleOwner.current
    val state = remember { ReturnState() }
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_PAUSE -> if (state.action != null) state.left = true
                Lifecycle.Event.ON_RESUME -> if (state.left) {
                    val a = state.action
                    state.action = null
                    state.left = false
                    a?.invoke()
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return remember { { a -> state.action = a; state.left = false } }
}

private class ReturnState {
    var action: (() -> Unit)? = null
    var left = false
}

/**
 * Why in one line, the steps to allow restricted settings, with Open app info; back from there the dialog closes and
 * [onRetry] asks again. [onEmail]: a way around it, sending by email in place of SMS (no Android setting needed).
 */
@Composable
fun RestrictedSettingsDialog(onRetry: () -> Unit, onDismiss: () -> Unit, sms: Boolean = false, onEmail: (() -> Unit)? = null) {
    val context = LocalContext.current
    val onReturn = rememberOnReturn()
    val retry by rememberUpdatedState(onRetry)
    val close by rememberUpdatedState(onDismiss)
    SwDialog(stringResource(R.string.restricted_title), onDismiss, confirm = stringResource(R.string.restricted_open),
        onConfirm = {
            onReturn { retry(); close() }
            RestrictedSettings.openAppInfo(context)
        }, dismiss = stringResource(R.string.cancel)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.restricted_why), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(if (sms) R.string.restricted_steps_sms else R.string.restricted_steps), style = MaterialTheme.typography.bodyMedium)
            if (onEmail != null) {
                Text(stringResource(R.string.restricted_email_line), style = MaterialTheme.typography.bodyMedium)
                SwTextButton(stringResource(R.string.restricted_email), { close(); onEmail() }, androidx.compose.ui.Modifier.testTag(RESTRICTED_EMAIL_TAG))
            }
        }
    }
}

const val RESTRICTED_EMAIL_TAG = "restricted-email"
