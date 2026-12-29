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
    /**
     * Set on the guard under a running try: Android may freeze a cached app mid-try (its coroutine delays then stop,
     * a wake lock does not prevent it), the guard wakes it. It never starts a try beside the running one.
     */
    const val EXTRA_GUARD = "guard"
    /** The guard under a try: from the try's start, well past its connect window and setup ([HOLD_MS]). */
    const val TRY_GUARD_MS = 2 * 60_000L
    /** How long a try keeps the phone awake at most: the connect window and its setup. It ends sooner by [release]. */
    const val HOLD_MS = 45_000L

    /** One alarm per watch: its address in the intent's data keeps two watches' alarms apart (one request code). */
    internal fun intent(context: Context, address: String, afterUpdate: Boolean = false, guard: Boolean = false): Intent =
        Intent(context, RedialAlarmReceiver::class.java).setAction(ACTION).setData(android.net.Uri.parse("pulsesquared://redial/" + address.uppercase()))
            .putExtra(EXTRA_ADDRESS, address.uppercase()).putExtra(EXTRA_AFTER_UPDATE, afterUpdate).putExtra(EXTRA_GUARD, guard)

    private fun pending(context: Context, address: String, flags: Int, afterUpdate: Boolean = false, guard: Boolean = false): PendingIntent? =
        PendingIntent.getBroadcast(context, REQUEST, intent(context, address, afterUpdate, guard), flags or PendingIntent.FLAG_IMMUTABLE)

    private const val REQUEST = 0x52_00

    /** Sets (or replaces: one alarm per watch) the alarm of [address]; [guard]: the guard under a running try. */
    fun set(context: Context, address: String, atMs: Long, afterUpdate: Boolean = false, guard: Boolean = false) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val p = pending(context, address, PendingIntent.FLAG_UPDATE_CURRENT, afterUpdate, guard) ?: return
        runCatching {
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()
            if (exact) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, p)
            else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, p)
        }.onFailure { Timber.w(it, "Reconnect alarm not set") }
    }

    /** Whether [address] has an alarm set, also by a process before this one. */
    fun isSet(context: Context, address: String): Boolean = pending(context, address, PendingIntent.FLAG_NO_CREATE) != null

    fun cancel(context: Context, address: String) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        pending(context, address, PendingIntent.FLAG_NO_CREATE)?.let { manager.cancel(it); it.cancel() }
    }

    /** Each watch's own lock: its alarm and its try hold the same one, and letting it go leaves another watch's alone. */
    private val locks = java.util.concurrent.ConcurrentHashMap<String, PowerManager.WakeLock>()

    /**
     * Keeps the phone awake for one try of [address] ([HOLD_MS] from now); [release] lets it go when the try ended, the
     * time is the safety. Without an address (a tap that finds its watch later) only the time ends it.
     */
    fun hold(context: Context, address: String = "") {
        runCatching {
            val manager = context.getSystemService(PowerManager::class.java) ?: return
            locks.computeIfAbsent(address.uppercase()) {
                manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PulseSquared:redial").apply { setReferenceCounted(false) }
            }.acquire(HOLD_MS)
        }.onFailure { Timber.w(it, "Reconnect: no wake lock") }
    }

    /** The try of [address] ended: the phone may sleep again. Nothing without a [hold]. */
    fun release(address: String) {
        runCatching { locks.remove(address.uppercase())?.takeIf { it.isHeld }?.release() }.onFailure { Timber.w(it, "Reconnect: wake lock not released") }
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
        RedialAlarm.hold(context, address)
        RedialAlarm.coordinator(context)?.onRedialAlarm(address, afterUpdate = intent.getBooleanExtra(RedialAlarm.EXTRA_AFTER_UPDATE, false),
            guard = intent.getBooleanExtra(RedialAlarm.EXTRA_GUARD, false))
    }
}
