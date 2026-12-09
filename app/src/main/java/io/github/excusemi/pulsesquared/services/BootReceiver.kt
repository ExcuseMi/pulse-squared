package io.github.excusemi.pulsesquared.services

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.excusemi.pulsesquared.wakeup.LockedWakeUp
import timber.log.Timber

/**
 * Direct boot aware: LOCKED_BOOT_COMPLETED comes before the first unlock after a restart, when only device-protected
 * storage can be read. The wake-up alarm is set again from its kept copy ([LockedWakeUp]); everything else (and the
 * full wake-up planning) waits for BOOT_COMPLETED after the unlock.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_LOCKED_BOOT_COMPLETED) return
        runCatching { if (LockedWakeUp.locked(context)) LockedWakeUp.rearm(context) }
            .onFailure { Timber.e(it, "Failed to handle the locked boot") }
    }
}
