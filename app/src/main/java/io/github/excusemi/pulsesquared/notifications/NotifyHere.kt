package io.github.excusemi.pulsesquared.notifications

import android.content.Context
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watch.AppStores

/**
 * "Send phone notifications here", per watch (several watches): on by default for every always-connected watch. A
 * watch that connects when it asks never gets phone notifications, whatever this says.
 */
object NotifyHere {
    private const val KEY = "notifications_here"

    fun on(context: Context, watch: String): Boolean =
        runCatching { AppStores.watchStore(context).get(watch, KEY)?.value }.getOrNull() != "off"

    fun set(context: Context, watch: String, on: Boolean) {
        AppStores.watchStore(context).put(watch, KEY, if (on) "on" else "off")
        AppLog.log(LogSource.App, "Notifications: phone notifications to $watch ${if (on) "on" else "off"}")
    }
}
