package io.github.excusemi.pulsesquared.services

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.session.ConnectFromWatch
import io.github.excusemi.pulsesquared.session.WatchLabel
import io.github.excusemi.pulsesquared.utils.AppForeground

/**
 * Shows and hides [ConnectFromWatch]'s hint: one log line when it shows, and a notification while the app is in the
 * background. The bar in the app reads [ConnectFromWatch.shown].
 */
object ConnectFromWatchNotice {
    const val CHANNEL_ID = "watch_connect_from_watch"
    const val ID = 1990

    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** A waiting watch's link ended: look again once [ConnectFromWatch.WAIT_MS] has passed. */
    fun dropped(context: Context, address: String, now: Long, intended: Boolean) {
        ConnectFromWatch.ensureLoaded(context)
        if (!ConnectFromWatch.dropped(address, now, intended)) return
        val app = context.applicationContext
        main.postDelayed({ check(app) }, ConnectFromWatch.WAIT_MS + 500)
    }

    private fun check(context: Context) {
        val a = ConnectFromWatch.due(System.currentTimeMillis()) ?: return
        val inFront = AppForeground.inFront.value
        AppLog.log(LogSource.App, "Connect from the watch: hint shown for ${WatchLabel.of(a) ?: a}, its first link after the pairing ended and it is not back after ${ConnectFromWatch.WAIT_MS / 1000} s" +
            if (inFront) "" else "; notification shown (app in the background)")
        if (!inFront) notify(context)
    }

    fun linkUp(context: Context, address: String, automatic: Boolean) {
        ConnectFromWatch.ensureLoaded(context)
        if (ConnectFromWatch.linkUp(context, address, automatic)) {
            runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(ID) }
        }
    }

    private fun notify(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, context.getString(R.string.connect_from_watch_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 0x4E_06, context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent(),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = context.getString(R.string.connect_from_watch_text)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_watch_later_black_24dp)
            .setContentTitle(context.getString(R.string.connect_from_watch_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(ID, n) }
    }
}
