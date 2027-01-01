package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import android.os.PowerManager

/**
 * Keeps the phone awake for what follows a stopped wake-up buzz: the delete of a running ring (the watch rings on up to
 * 20 s without it), its tries, and the kept messages going back. Its own lock, not the service's: that one is let go
 * in the call that stops the buzz, and the service may be destroyed right after. Always with a time limit
 * ([WakeUpRings.END_LOCK_MS]), so it is never held for ever; a new stop starts the time again.
 */
object WakeUpEndLock {
    const val TAG = "pulsesquared:wake-up-end"

    @Volatile private var lock: PowerManager.WakeLock? = null

    fun hold(context: Context) {
        runCatching {
            val l = lock ?: synchronized(this) {
                lock ?: context.applicationContext.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG)
                    .apply { setReferenceCounted(false) }.also { lock = it }
            }
            l.acquire(WakeUpRings.END_LOCK_MS)
        }
    }

    val held: Boolean get() = runCatching { lock?.isHeld == true }.getOrDefault(false)
}
