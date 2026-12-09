package io.github.excusemi.pulsesquared.remotehelp

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Remote help's testing session, off until turned on (the switch under Remote help, or a signed session_start while
 * Remote help is on): for [SessionWindow.LENGTH_MS] the app asks the server for commands without a pause (a long
 * poll, the server holds each ask up to 25 s), runs each one at once and sends its answer before it asks again. Only
 * during a session do the commands that use the app's screens run ([RemoteGate.UI_KINDS], [RemoteUi]). While on, a
 * notification with Stop and a bar on the app's screens say so; the shared log is uploaded every 30 s. It ends by
 * itself, with Stop, with session_stop and when Remote help is turned off; it is never kept over a restart of the app.
 */
object RemoteSession {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _window = MutableStateFlow<SessionWindow?>(null)
    @Volatile private var job: Job? = null
    @Volatile private var uploads: Job? = null

    /** The session while on, else null. */
    val window: StateFlow<SessionWindow?> = _window

    var clock: () -> Long = { System.currentTimeMillis() }

    fun isOn(): Boolean = _window.value?.isOn(clock()) == true

    /** At the start of the app: where the screens are looked for. */
    fun install(app: Context) {
        (app.applicationContext as? Application)?.let { RemoteUi.install(it) }
    }

    /** Starts a session (or starts its 30 minutes again); false when Remote help is off. [why] goes into the log line. */
    @Synchronized
    fun start(context: Context, why: String): SessionWindow? {
        val app = context.applicationContext
        if (!RemoteHelp.active(app)) return null
        val again = isOn()
        val w = SessionWindow.from(clock())
        _window.value = w
        AppLog.log(LogSource.App, "Remote session: " + (if (again) "started again" else "started") + " ($why)")
        RemoteUi.track()
        notice(app, w)
        if (job?.isActive != true) job = scope.launch { loop(app) }
        if (uploads?.isActive != true) uploads = scope.launch { uploadLoop(app) }
        return w
    }

    @Synchronized
    fun stop(context: Context, why: String) {
        val app = context.applicationContext
        _window.value ?: return
        // The loop ends at its next turn (not cancelled: a session_stop's own answer is still on its way).
        _window.value = null
        AppLog.log(LogSource.App, "Remote session: ended ($why)")
        runCatching { app.getSystemService(NotificationManager::class.java)?.cancel(NOTICE_ID) }
    }

    private suspend fun loop(app: Context) {
        var failures = 0
        while (true) {
            // Ended: the loop goes (under the lock start takes, so a start now launches a new one).
            val w = synchronized(this) { _window.value ?: run { job = null; null } } ?: return
            val now = clock()
            if (!w.isOn(now)) { stop(app, "30 minutes passed"); continue }
            if (!RemoteHelp.active(app)) { stop(app, "remote help is off"); continue }
            val r = runCatching { RemoteHelp.longPoll(app, w.waitSeconds(now)) }.onFailure { Timber.w(it, "Remote session: ask failed") }.getOrNull()
            // Asks again at once; only after a failed ask (no server) a short wait, longer each time up to 10 s.
            if (r == null) { failures++; delay((failures * 1_000L).coerceAtMost(10_000L)) } else failures = 0
        }
    }

    /** While on: the log upload every [UPLOAD_EVERY_MS] instead of every 30 minutes (when the log is shared). */
    private suspend fun uploadLoop(app: Context) {
        while (isOn()) {
            delay(UPLOAD_EVERY_MS)
            if (isOn()) runCatching { io.github.excusemi.pulsesquared.logupload.LogUpload.sendDuringSession(app) }
        }
    }

    const val UPLOAD_EVERY_MS = 30_000L

    private const val CHANNEL_ID = "remote_session"
    private const val NOTICE_ID = 4711
    const val ACTION_STOP = "io.github.excusemi.pulsesquared.REMOTE_SESSION_STOP"

    private fun notice(app: Context, w: SessionWindow) {
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, app.getString(R.string.remote_session_channel), NotificationManager.IMPORTANCE_LOW).apply {
                description = app.getString(R.string.remote_session_channel_desc)
            })
            val stop = PendingIntent.getBroadcast(app, NOTICE_ID, Intent(app, RemoteSessionReceiver::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val open = app.packageManager.getLaunchIntentForPackage(app.packageName)
                ?.let { PendingIntent.getActivity(app, NOTICE_ID, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
            val n = NotificationCompat.Builder(app, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_watch_later_black_24dp)
                .setContentTitle(app.getString(R.string.remote_session_banner, endText(app, w.until)))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setTimeoutAfter((w.until - clock()).coerceAtLeast(1_000L))
                .addAction(0, app.getString(R.string.remote_session_stop), stop)
                .build()
            nm.notify(NOTICE_ID, n)
        }.onFailure { Timber.w(it, "Remote session: no notification") }
    }

    /** "14:05" as the phone shows times. */
    fun endText(context: Context, atMs: Long): String {
        val at = java.time.Instant.ofEpochMilli(atMs).atZone(java.time.ZoneId.systemDefault())
        val h24 = android.text.format.DateFormat.is24HourFormat(context)
        return io.github.excusemi.pulsesquared.i18n.ClockText.time(at.hour, at.minute, h24)
    }
}

/** The notification's Stop. */
class RemoteSessionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == RemoteSession.ACTION_STOP) RemoteSession.stop(context, "stopped on the phone")
    }
}
