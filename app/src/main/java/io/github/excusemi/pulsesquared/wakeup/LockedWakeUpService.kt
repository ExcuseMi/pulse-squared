package io.github.excusemi.pulsesquared.wakeup

import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.excusemi.pulsesquared.R
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Rings a wake-up while the phone is still locked after a restart ([LockedWakeUp]): the sound and vibration, a Stop,
 * capped like the full alarm. Reads nothing from credential-protected storage. When the person unlocks while it rings,
 * the full alarm takes over (its proof, snoozes and record).
 */
class LockedWakeUpService : Service() {
    private var audio: WakeUpAudio? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var ringing: Job? = null
    private var alarm: Instant? = null
    private val handler = Handler(Looper.getMainLooper())
    private val cap = Runnable { stopped(); finish("rang for 10 min, stopped") }
    private var unlock: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopped(); finish("stopped"); return START_NOT_STICKY }
            ACTION_RING -> {
                val at = Instant.ofEpochMilli(intent.getLongExtra(EXTRA_ALARM, System.currentTimeMillis()))
                foreground(at)
                if (alarm == null) {
                    alarm = at
                    val player = WakeUpAudio(this).also { audio = it }
                    val sound = intent.getStringExtra(EXTRA_SOUND)
                    // The sound opens off the main thread, within a deadline ([RingOpen]).
                    ringing = scope.launch { player.start(sound) }
                    handler.postDelayed(cap, CAP_MS)
                    listenUnlock()
                }
            }
            else -> if (alarm == null) { stopSelf(); return START_NOT_STICKY }
        }
        return START_NOT_STICKY
    }

    private fun foreground(at: Instant) {
        WakeUpNotifications.ensureChannels(this)
        val stop = PendingIntent.getService(this, 52, Intent(this, LockedWakeUpService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val t = at.atZone(java.time.ZoneId.systemDefault())
        val n = NotificationCompat.Builder(this, WakeUpNotifications.RINGING)
            .setSmallIcon(R.drawable.ic_alarm_black_24dp)
            .setContentTitle(getString(R.string.wakeup_locked_title, io.github.excusemi.pulsesquared.i18n.ClockText.time(t.hour, t.minute,
                io.github.excusemi.pulsesquared.utils.AppClock.hour24(this), resources.configuration.locales[0] ?: java.util.Locale.getDefault())))
            .setContentText(getString(R.string.wakeup_locked_text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(getString(R.string.wakeup_locked_text)))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .addAction(0, getString(R.string.wakeup_stop), stop)
            .build()
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED else 0
            ServiceCompat.startForeground(this, WakeUpNotifications.ID_SERVICE, n, type)
        } catch (e: Exception) {
            Timber.w(e, "Wake-up: locked ringing not in the foreground")
        }
    }

    private fun listenUnlock() {
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val at = alarm ?: return
                finish("unlocked, the full alarm takes over")
                // The full app starts with the unlock; then the alarm's own path rings with its proof.
                handler.post {
                    io.github.excusemi.pulsesquared.GShockApplication.ensureStarted(applicationContext)
                    runCatching { WakeUpReceiver.deliver(applicationContext, WakeEvent.Fire(at, true)) }
                }
            }
        }
        unlock = r
        ContextCompat.registerReceiver(this, r, IntentFilter(Intent.ACTION_USER_UNLOCKED), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun stopped() { alarm?.let { LockedWakeUp.stopped(this, it) } }

    private fun finish(why: String) {
        alarm?.let { LockedWakeUp.note(this, "Wake-up: the locked alarm at $it $why") }
        alarm = null
        handler.removeCallbacks(cap)
        ringing?.cancel()
        ringing = null
        audio?.stop()
        audio = null
        unlock?.let { runCatching { unregisterReceiver(it) } }
        unlock = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(cap)
        scope.cancel()
        audio?.stop()
        unlock?.let { runCatching { unregisterReceiver(it) } }
        super.onDestroy()
    }

    companion object {
        const val ACTION_RING = "io.github.excusemi.pulsesquared.WAKE_UP_LOCKED_RING"
        const val ACTION_STOP = "io.github.excusemi.pulsesquared.WAKE_UP_LOCKED_STOP"
        const val EXTRA_ALARM = "alarm"
        const val EXTRA_SOUND = "sound"
        const val CAP_MS = 10 * 60_000L

        fun start(context: Context, alarm: Instant, sound: String?): Boolean = runCatching {
            ContextCompat.startForegroundService(context, Intent(context, LockedWakeUpService::class.java).setAction(ACTION_RING)
                .putExtra(EXTRA_ALARM, alarm.toEpochMilli()).putExtra(EXTRA_SOUND, sound))
        }.onFailure { Timber.w(it, "Wake-up: locked ringing not started") }.isSuccess
    }
}
