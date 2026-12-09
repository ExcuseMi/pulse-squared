package io.github.excusemi.pulsesquared.services

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.session.ConnectionNotificationSetting
import io.github.excusemi.pulsesquared.session.LinkDropStore
import io.github.excusemi.pulsesquared.session.LinkDrops
import io.github.excusemi.pulsesquared.utils.LocalDataStorage

/**
 * Repeated link drops while the connection notification is off ([LinkDrops]): asked the Android way, a normal
 * notification on its own channel "Connection problems" (Android's notification settings control it) with
 * "Keep connected", which turns the setting on. When Android restricts the app in the background, the action opens
 * the app's own system page instead. In the app only the Device tab's banner, while the problem lasts.
 */
object ConnectionProblems {
    const val CHANNEL_ID = "connection_problems"
    const val ID = 1984
    const val ACTION_KEEP = "io.github.excusemi.pulsesquared.KEEP_CONNECTED"
    const val ACTION_NOT_NOW = "io.github.excusemi.pulsesquared.NOT_NOW"

    private class Store(private val context: Context) : LinkDropStore {
        override var drops: List<Long>
            get() = LocalDataStorage.get(context, "link_drops").orEmpty().split(',').mapNotNull { it.toLongOrNull() }
            set(v) = LocalDataStorage.put(context, "link_drops", v.joinToString(","))
        override var lastAskedMs: Long
            get() = LocalDataStorage.get(context, "link_drops_asked")?.toLongOrNull() ?: 0L
            set(v) = LocalDataStorage.put(context, "link_drops_asked", v.toString())
        override var declinedMs: Long
            get() = LocalDataStorage.get(context, "link_drops_declined")?.toLongOrNull() ?: 0L
            set(v) = LocalDataStorage.put(context, "link_drops_declined", v.toString())
    }

    private fun drops(context: Context) = LinkDrops(Store(context.applicationContext), System::currentTimeMillis)

    /** A link drop of [near] (the watch was present) with the setting as it is now. */
    fun onDrop(context: Context, near: Boolean) {
        runCatching {
            ConnectionNotificationSetting.ensureLoaded(context)
            val d = drops(context)
            if (d.onDrop(ConnectionNotificationSetting.on.value, near)) {
                val count = d.recent().size
                AppLog.log(LogSource.App, "Link dropped $count times in 24 h with the connection notification off: asking to turn it on")
                post(context, count)
            }
            refreshBanner(context)
        }
    }

    fun refreshBanner(context: Context) {
        val d = drops(context)
        ConnectionNotificationSetting.ensureLoaded(context)
        LinkDrops.showBanner(if (d.problem(ConnectionNotificationSetting.on.value)) d.recent().size else null)
    }

    /** "Keep connected": the setting on (the companion service starts its foreground state), the question gone. */
    fun keepConnected(context: Context) {
        ConnectionNotificationSetting.set(context, true)
        done(context)
    }

    /** "Not now": not asked again for a week. */
    fun notNow(context: Context) {
        drops(context).notNow()
        done(context)
    }

    private fun done(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(ID) }
        refreshBanner(context)
    }

    /** Android restricts the app in the background (the person's battery setting): then that is the cause to fix. */
    fun backgroundRestricted(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            context.getSystemService(ActivityManager::class.java)?.isBackgroundRestricted == true

    /** The app's own system page (battery and background use). */
    fun appSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun post(context: Context, count: Int) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, context.getString(R.string.channel_connection_problems), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = context.getString(R.string.channel_connection_problems_desc)
        })
        fun broadcast(action: String, code: Int) = PendingIntent.getBroadcast(
            context, code, Intent(context, ConnectionProblemReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val restricted = backgroundRestricted(context)
        val main = if (restricted) {
            PendingIntent.getActivity(context, 3, appSettingsIntent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        } else broadcast(ACTION_KEEP, 1)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_watch_later_black_24dp)
            .setContentTitle(context.getString(R.string.conn_problems_title))
            .setContentText(if (restricted) context.getString(R.string.conn_problems_restricted) else context.resources.getQuantityString(R.plurals.device_link_drops, count, count))
            .setStyle(NotificationCompat.BigTextStyle())
            .setAutoCancel(true)
            .addAction(0, context.getString(if (restricted) R.string.conn_problems_allow else R.string.conn_problems_keep), main)
            .addAction(0, context.getString(R.string.device_not_now), broadcast(ACTION_NOT_NOW, 2))
            .build()
        runCatching { nm.notify(ID, n) }
    }
}

/** The actions of the connection problems notification. */
class ConnectionProblemReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ConnectionProblems.ACTION_KEEP -> ConnectionProblems.keepConnected(context)
            ConnectionProblems.ACTION_NOT_NOW -> ConnectionProblems.notNow(context)
        }
    }
}
