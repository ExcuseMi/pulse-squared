package io.github.excusemi.pulsesquared.messages

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.design.RestrictedSettings
import io.github.excusemi.pulsesquared.ui.design.RestrictedSettingsDialog
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** Opens a source page by its key (the Email "add account" page); the app's navigation provides it. */
val LocalOpenSource = staticCompositionLocalOf<(String) -> Unit> { {} }

/** Opens where a way to send is set up (an Email page, the Messages page, a plugin's page); the app's navigation provides it. */
val LocalOpenSetup = staticCompositionLocalOf<(ChannelSetup) -> Unit> { {} }

/**
 * Why the app asks to send SMS, then Android's own request. Refused at once without Android's dialog (restricted
 * settings of an app installed from a file): the steps to allow it, and back from App info the request once more.
 */
@Composable
fun SmsPermissionDialog(onDone: () -> Unit, onEmail: (() -> Unit)? = null) {
    val context = LocalContext.current
    var asked by remember { mutableStateOf(0L) }
    var restricted by remember { mutableStateOf(false) }
    var retried by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val rationale = RestrictedSettings.activity(context)?.let {
            androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.SEND_SMS)
        } ?: false
        if (!retried && RestrictedSettings.refusedUnseen(android.os.Build.VERSION.SDK_INT, ok, rationale,
                android.os.SystemClock.elapsedRealtime() - asked, RestrictedSettings.restricted(context))) restricted = true
        else onDone()
    }
    val ask = { asked = android.os.SystemClock.elapsedRealtime(); launcher.launch(Manifest.permission.SEND_SMS) }
    if (restricted) RestrictedSettingsDialog(onRetry = { retried = true; ask() }, onDismiss = { restricted = false; if (!retried) onDone() }, sms = true, onEmail = onEmail)
    else if (!retried) SwDialog(stringResource(R.string.msg_sms_why_title), onDone, confirm = stringResource(R.string.msg_sms_why_go),
        onConfirm = ask, dismiss = stringResource(R.string.cancel)) {
        Text(stringResource(R.string.msg_sms_why), style = MaterialTheme.typography.bodyMedium)
    }
}
