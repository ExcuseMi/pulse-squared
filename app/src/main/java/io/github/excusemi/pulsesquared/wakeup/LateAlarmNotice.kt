package io.github.excusemi.pulsesquared.wakeup

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource

/**
 * Android does not allow exact alarms (Alarms & reminders): the wake-up is set inexact and may come late. A persistent
 * notification (a tap opens the system setting) and one App log line while it lasts; both go once it is allowed.
 */
object LateAlarmNotice {
    const val ID = 4704
    const val LINE = "Wake-up alarm may be late: allow Alarms & reminders"
    private const val PREFS = "wake_up_notice"

    /** The system page where exact alarms are allowed for this app. */
    fun settingsIntent(context: Context): Intent {
        val pkg = Uri.parse("package:${context.packageName}")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg)
            else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
    }

    fun update(context: Context, late: Boolean) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val was = prefs.getBoolean("late", false)
        val m = context.getSystemService(NotificationManager::class.java) ?: return
        if (!late) {
            if (was) {
                prefs.edit().putBoolean("late", false).apply()
                AppLog.log(LogSource.App, "Wake-up alarm: Alarms & reminders allowed again, set exact")
            }
            runCatching { m.cancel(ID) }
            return
        }
        if (!was) {
            prefs.edit().putBoolean("late", true).apply()
            AppLog.log(LogSource.App, LINE)
        }
        WakeUpNotifications.ensureChannels(context)
        val tap = PendingIntent.getActivity(context, 53, settingsIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text = context.getString(R.string.wakeup_late_text)
        val n = NotificationCompat.Builder(context, WakeUpNotifications.INFO)
            .setSmallIcon(R.drawable.ic_alarm_black_24dp)
            .setContentTitle(context.getString(R.string.wakeup_late_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(tap)
            .build()
        runCatching { m.notify(ID, n) }
    }
}
