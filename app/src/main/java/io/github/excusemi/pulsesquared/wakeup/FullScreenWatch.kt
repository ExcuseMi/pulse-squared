package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import android.os.Build
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource

/**
 * Whether Android still lets the alarm open full screen (USE_FULL_SCREEN_INTENT, Android 14 and later), checked at
 * each start, after an update and when the app comes back: a change is one App log line with the version and the
 * installer of record, so a loss shows when it happened instead of at the next alarm.
 */
object FullScreenWatch {
    private const val PREFS = "full_screen_watch"
    private const val KEY = "allowed"

    fun check(context: Context, moment: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        runCatching {
            val app = context.applicationContext
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val last = if (prefs.contains(KEY)) prefs.getBoolean(KEY, true) else null
            val now = WakeUpNotifications.canFullScreen(app)
            val line = line(last, now, moment, BuildConfig.VERSION_NAME, installer(app)) ?: return
            prefs.edit().putBoolean(KEY, now).apply()
            AppLog.log(LogSource.App, line)
        }
    }

    /** The log line for a change from [last] (null: never checked) to [now]; null when nothing changed. */
    fun line(last: Boolean?, now: Boolean, moment: String, version: String, installer: String?): String? {
        if (last == now) return null
        val by = installer?.let { ", installed by $it" }.orEmpty()
        return when {
            last == null -> "Full-screen alarm: ${if (now) "allowed" else "not allowed"} ($moment, $version$by)"
            now -> "Full-screen alarm: allowed again ($moment, $version$by)"
            else -> "Full-screen alarm: Android took it away ($moment, $version$by); the wake-up alarm rings without its screen until it is allowed again"
        }
    }

    /** The line when the phone's alarm of [clock] rings without the full-screen permission ([allowed] false); null when allowed. */
    fun ringingLine(allowed: Boolean, clock: String): String? = if (allowed) null else
        "Wake-up: the $clock alarm rings on the phone as a notification only, not full screen: Android does not allow " +
            "this app full-screen alarms (USE_FULL_SCREEN_INTENT not granted, see the Permissions page)"

    private fun installer(app: Context): String? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) app.packageManager.getInstallSourceInfo(app.packageName).installingPackageName
        else @Suppress("DEPRECATION") app.packageManager.getInstallerPackageName(app.packageName)
    }.getOrNull()
}
