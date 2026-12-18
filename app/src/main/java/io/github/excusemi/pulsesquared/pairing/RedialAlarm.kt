package io.github.excusemi.pulsesquared.pairing

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import timber.log.Timber

/**
 * The phone alarm under each wait of the redial ([io.github.excusemi.pulsesquared.session.LinkRedial]): a wait in the app
 * alone does not run while the phone sleeps (at night it can last hours), the alarm wakes it for the try. The alarm also
 * reaches a process started anew, which then goes on with the redial. Allowed while idle, so Android may bundle it.
 */
object RedialAlarm {
    const val ACTION = "io.github.excusemi.pulsesquared.REDIAL"
    const val EXTRA_ADDRESS = "address"
    /** Set by the backstop after an app update: its own log line. */
    const val EXTRA_AFTER_UPDATE = "after_update"
    /** How long a try keeps the phone awake: the connect window and its setup. */
    const val HOLD_MS = 45_000L

    /** One alarm per watch: its address in the intent's data keeps two watches' alarms apart (one request code). */
    internal fun intent(context: Context, address: String, afterUpdate: Boolean = false): Intent =
        Intent(context, RedialAlarmReceiver::class.java).setAction(ACTION).setData(android.net.Uri.parse("pulsesquared://redial/" + address.uppercase()))
            .putExtra(EXTRA_ADDRESS, address.uppercase()).putExtra(EXTRA_AFTER_UPDATE, afterUpdate)

    private fun pending(context: Context, address: String, flags: Int, afterUpdate: Boolean = false): PendingIntent? =
        PendingIntent.getBroadcast(context, REQUEST, intent(context, address, afterUpdate), flags or PendingIntent.FLAG_IMMUTABLE)

    private const val REQUEST = 0x52_00

    fun set(context: Context, address: String, atMs: Long, afterUpdate: Boolean = false) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val p = pending(context, address, PendingIntent.FLAG_UPDATE_CURRENT, afterUpdate) ?: return
        runCatching {
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()
            if (exact) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, p)
            else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, p)
        }.onFailure { Timber.w(it, "Reconnect alarm not set") }
    }

    fun cancel(context: Context, address: String) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        pending(context, address, PendingIntent.FLAG_NO_CREATE)?.let { manager.cancel(it); it.cancel() }
    }

    /** Keeps the phone awake for one try ([HOLD_MS]); released by itself. */
    fun hold(context: Context) {
        runCatching {
            context.getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PulseSquared:redial")
                ?.apply { setReferenceCounted(false) }
                ?.acquire(HOLD_MS)
        }.onFailure { Timber.w(it, "Reconnect: no wake lock") }
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface CoordinatorEntryPoint {
        fun coordinator(): CompanionDeviceCoordinator
    }

    fun coordinator(context: Context): CompanionDeviceCoordinator? = runCatching {
        EntryPointAccessors.fromApplication(context.applicationContext, CoordinatorEntryPoint::class.java).coordinator()
    }.getOrNull()
}

/** The redial's alarm: the waiting redial tries now, or a new process takes it up. */
class RedialAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != RedialAlarm.ACTION) return
        val address = intent.getStringExtra(RedialAlarm.EXTRA_ADDRESS)?.takeIf { it.isNotBlank() } ?: return
        RedialAlarm.hold(context)
        RedialAlarm.coordinator(context)?.onRedialAlarm(address, afterUpdate = intent.getBooleanExtra(RedialAlarm.EXTRA_AFTER_UPDATE, false))
    }
}
