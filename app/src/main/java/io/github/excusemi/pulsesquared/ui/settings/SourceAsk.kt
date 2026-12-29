package io.github.excusemi.pulsesquared.ui.settings

import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.excusemi.pulsesquared.permissions.AppPermissions
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.phoneevents.SensingSupport
import io.github.excusemi.pulsesquared.ui.design.RestrictedSettings

private const val BACKGROUND = "android.permission.ACCESS_BACKGROUND_LOCATION"

/**
 * Turns on what the phone tells ([PhoneSource]), after Android's questions for the access it needs: on with all of it,
 * else off with the reason. [changed] after each. Not for one this build cannot run.
 */
@Composable
fun rememberSourceAsk(changed: () -> Unit): (PhoneSource) -> Unit {
    val app = LocalContext.current.applicationContext
    val settings = remember { PhoneEventsRuntime.settings(app) }
    val sdk = Build.VERSION.SDK_INT
    val caps = SensingSupport.caps
    val granted = PhoneEventsRuntime.granted(app)
    var asking by remember { mutableStateOf<PhoneSource?>(null) }
    var at by remember { mutableStateOf(0L) }
    fun settle() {
        val s = asking
        if (s != null && !settings.turnOn(s, sdk, granted).on && SystemClock.elapsedRealtime() - at < RestrictedSettings.FAST_MS)
            // Refused before a dialog could show: Android no longer asks, only its app info page can allow it.
            AppPermissions.open(app, AppPermissions.appInfo(app))
        asking = null
        changed()
    }
    // Background location only after the precise one, in a request of its own (Android shows it as a second step).
    val askBackground = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { settle() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val bg = asking?.permissions(sdk, caps)?.firstOrNull { it == BACKGROUND && !granted(it) }
        if (bg != null && asking?.permissions(sdk, caps)?.all { it == BACKGROUND || granted(it) } == true) { at = SystemClock.elapsedRealtime(); askBackground.launch(bg) } else settle()
    }
    return { s ->
        if (!SensingSupport.runs(s, caps)) Unit
        else if (s.permissions(sdk, caps).all(granted)) { settings.setOn(s); changed() }
        else {
            asking = s
            at = SystemClock.elapsedRealtime()
            val first = s.permissions(sdk, caps).filter { it != BACKGROUND && !granted(it) }
            if (first.isEmpty()) askBackground.launch(BACKGROUND) else ask.launch(first.toTypedArray())
        }
    }
}
