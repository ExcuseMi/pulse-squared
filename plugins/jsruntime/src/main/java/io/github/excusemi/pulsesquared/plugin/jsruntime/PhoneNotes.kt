package io.github.excusemi.pulsesquared.plugin.jsruntime

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** `phone.notify`: a notification on the phone from the app, in its own channel; the JVM tests use a fake. */
interface PhoneNotes {
    /** Shows [title] and [message] for the plugin [pluginId] named [pluginName]; false when the app may not post notifications. */
    fun show(pluginId: String, pluginName: String, title: String, message: String): Boolean
}

/** Android's notifications, as the app posts its others ([UpdateNotice]): skipped while POST_NOTIFICATIONS is not granted. */
internal class AndroidPhoneNotes(private val context: () -> Context?) : PhoneNotes {
    override fun show(pluginId: String, pluginName: String, title: String, message: String): Boolean {
        val c = context() ?: return false
        if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val nm = c.getSystemService(NotificationManager::class.java) ?: return false
        if (!nm.areNotificationsEnabled()) return false
        nm.createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.jsruntime_plugins_channel), NotificationManager.IMPORTANCE_DEFAULT))
        // One notification per plugin: its next one takes the place of the one before.
        val id = ID_BASE + (pluginId.hashCode() and 0xFFFF)
        val open = c.packageManager.getLaunchIntentForPackage(c.packageName)?.let {
            PendingIntent.getActivity(c, id, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val n = android.app.Notification.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(message)
            .setSubText(pluginName)
            .setStyle(android.app.Notification.BigTextStyle().bigText(message))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        return runCatching { nm.notify(id, n) }.isSuccess
    }

    companion object {
        const val CHANNEL = "jsruntime_plugins"
        private const val ID_BASE = 0x5160000
    }
}
