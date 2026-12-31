package io.github.excusemi.pulsesquared.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import io.github.excusemi.pulsesquared.R
import timber.log.Timber

/**
 * The one notification of a foreground service that holds the watch link: its own channel at the lowest importance
 * (no status bar icon, no sound, collapsed), one short line, a tap opens the app and nothing else.
 */
object ConnectionNotification {
    const val CHANNEL_ID = "watch_link"
    const val IMPORTANCE = NotificationManager.IMPORTANCE_MIN
    const val ID = 1983

    fun text(context: Context, watchName: String?, connected: Boolean): String {
        val res = io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(context)
        return if (!connected) res.getString(R.string.conn_notif_waiting)
        else res.getString(R.string.conn_notif_connected, watchName?.takeIf { it.isNotBlank() } ?: res.getString(R.string.conn_notif_watch))
    }

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.channel_watch_link), IMPORTANCE).apply {
                description = context.getString(R.string.channel_watch_link_desc)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
        )
    }

    fun build(context: Context, text: String): Notification {
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.let { PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_watch_later_black_24dp)
            .setContentTitle(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    /** Makes [service] a foreground service with the notification; false when Android refuses it. */
    fun startOn(service: Service, text: String): Boolean = try {
        ensureChannel(service)
        val n = build(service, text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            service.startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            service.startForeground(ID, n)
        }
        true
    } catch (e: Exception) {
        Timber.e(e, "Failed to start foreground service")
        false
    }

    /** startForeground with the notification and no service type: only so a refused start can end cleanly. */
    fun startPlain(service: Service, text: String) {
        ensureChannel(service)
        androidx.core.app.ServiceCompat.startForeground(service, ID, build(service, text), 0)
    }

    /** New text on the shown notification; nothing when no foreground service shows it. */
    fun update(context: Context, text: String) {
        runCatching {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.activeNotifications.any { it.id == ID }) nm.notify(ID, build(context, text))
        }
    }

    /** Android's settings of the channel, where the person can hide it. */
    fun channelSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_ID)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
