package io.github.excusemi.pulsesquared.providers.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.excusemi.pulsesquared.R

/**
 * A source's message on the phone ("Remind on phone" or both): the app's own notification on its one channel,
 * "Reminders", for every source. The forwarder never sends the app's own notifications to the watch.
 */
object PhoneReminders {
    const val CHANNEL = "reminders"

    /** Shows [title] and [text] (source line [app]) for [sourceKey]'s message [key] on [watch]; null when shown, else why not. */
    fun show(c: Context, watch: String, sourceKey: String, key: String, app: String?, title: String, text: String): String? {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return "no notification manager"
        if (!NotificationManagerCompat.from(c).areNotificationsEnabled()) return io.github.excusemi.pulsesquared.log.StepReasons.NOTIFICATIONS_OFF
        channel(c, nm)
        val open = c.packageManager.getLaunchIntentForPackage(c.packageName)
            ?.let { PendingIntent.getActivity(c, 0x52_02, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val note = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_watch_later_black_24dp)
            .setSubText(app)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        return runCatching { nm.notify("$watch/$sourceKey/$key".hashCode(), note) }.exceptionOrNull()?.javaClass?.simpleName
    }

    private fun channel(c: Context, nm: NotificationManager) {
        nm.createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.src_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = c.getString(R.string.src_channel_desc)
        })
    }
}
