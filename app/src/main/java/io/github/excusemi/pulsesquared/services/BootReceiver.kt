package io.github.excusemi.pulsesquared.services

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.excusemi.pulsesquared.GShockApplication
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.session.BootReconnect
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.wakeup.LockedWakeUp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Direct boot aware: LOCKED_BOOT_COMPLETED comes before the first unlock after a restart, when only device-protected
 * storage can be read. The wake-up alarm is set again from its kept copy ([LockedWakeUp]); everything else (and the
 * full wake-up planning) waits for BOOT_COMPLETED after the unlock. Then a kept watch that Android's presence event
 * did not bring back is connected once ([BootReconnect]).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED ->
                runCatching { if (LockedWakeUp.locked(context)) LockedWakeUp.rearm(context) }
                    .onFailure { Timber.e(it, "Failed to handle the locked boot") }
            Intent.ACTION_BOOT_COMPLETED -> reconnectKept(context.applicationContext)
        }
    }

    private fun reconnectKept(app: Context) {
        val application = app as? GShockApplication ?: return
        scope.launch {
            runCatching {
                KeepConnected.ensureLoaded(app)
                BootReconnect.check(
                    kept = KeepConnected.kept.value,
                    nameOf = { LocalDataStorage.getDeviceName(app, it).orEmpty() },
                    // An update that installs holds every new link: no try and no line then.
                    admits = { name, address ->
                        !io.github.excusemi.pulsesquared.session.LinksBeforeInstall.holds() &&
                            KeepConnected.admits(name, address, background = false, waitingFor = null)
                    },
                    linked = { application.repository.isConnectedTo(it) },
                    // Joins an attempt that runs already.
                    connect = { application.companionDeviceCoordinator.connectNow(it) },
                    log = { AppLog.log(LogSource.App, it) },
                    label = { io.github.excusemi.pulsesquared.session.WatchLabel.of(it) ?: "?" },
                )
            }.onFailure { Timber.w(it, "Reconnect after the restart failed") }
        }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
