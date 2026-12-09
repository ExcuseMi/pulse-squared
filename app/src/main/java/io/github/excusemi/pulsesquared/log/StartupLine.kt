package io.github.excusemi.pulsesquared.log

import android.companion.CompanionDeviceManager
import android.content.Context
import android.os.Build
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.phoneevents.PhoneStatus
import io.github.excusemi.pulsesquared.wakeup.WakeUpNotifications

/**
 * One App log line at every start of the app's process: the version and the one that ran before, what Android allows
 * (the full-screen alarm, the watch's companion association) and the phone's state as kept from before the start. A
 * permission lost over an update, or a state that came back wrong, then shows at the start it happened.
 */
object StartupLine {
    private const val PREFS = "startup_line"
    private const val KEY = "version"

    fun log(context: Context) {
        runCatching {
            val app = context.applicationContext
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val previous = prefs.getString(KEY, null)
            prefs.edit().putString(KEY, BuildConfig.VERSION_NAME).apply()
            val fullScreen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) runCatching { WakeUpNotifications.canFullScreen(app) }.getOrNull() else true
            AppLog.log(LogSource.App, line(BuildConfig.VERSION_NAME, previous, fullScreen, associations(app), runCatching { PhoneStatus.of(Events.events.value) }.getOrNull()))
            previousExit(app)?.let { AppLog.log(LogSource.App, it) }
        }
    }

    /** Why Android ended the process before this one (Android 11 and later), as one line; null when not known. */
    private fun previousExit(app: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            val am = app.getSystemService(android.app.ActivityManager::class.java) ?: return@runCatching null
            val e = am.getHistoricalProcessExitReasons(app.packageName, 0, 1).firstOrNull() ?: return@runCatching null
            exitLine(e.reason, e.description, e.importance, e.pss, java.time.Instant.ofEpochMilli(e.timestamp).atZone(java.time.ZoneId.systemDefault()).toLocalTime())
        }.getOrNull()
    }

    /** Pure. [reason]: ApplicationExitInfo's REASON_ code; [pssKb]: the process's memory at its end (0: not known). */
    fun exitLine(reason: Int, description: String?, importance: Int, pssKb: Long, at: java.time.LocalTime): String {
        val why = when (reason) {
            1 -> "it ended itself"
            2 -> "killed by a signal"
            3 -> "low memory"
            4 -> "crash"
            5 -> "native crash"
            6 -> "not responding (ANR)"
            7 -> "start failed"
            8 -> "a permission changed"
            9 -> "too much resource use"
            10 -> "stopped by the person"
            11 -> "stopped by the person (force stop)"
            12 -> "a process it depends on ended"
            13 -> "other (by the system)"
            14 -> "freezer"
            15 -> "the app's package state changed"
            16 -> "the app was updated"
            else -> "not known"
        }
        val state = when {
            importance <= 100 -> "foreground"
            importance <= 125 -> "foreground service"
            importance <= 200 -> "visible"
            importance <= 230 -> "perceptible"
            importance <= 300 -> "service"
            else -> "cached"
        }
        val mem = if (pssKb > 0) ", memory ${pssKb / 1024} MB" else ""
        val text = description?.trim()?.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""
        return "Start: the process before ended at ${at.withNano(0)}: $why$text, it was $state$mem"
    }

    /** How many watches Android has associated with the app; null when it could not be asked. */
    private fun associations(app: Context): Int? = runCatching {
        val cdm = app.getSystemService(CompanionDeviceManager::class.java) ?: return@runCatching null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) cdm.myAssociations.size else @Suppress("DEPRECATION") cdm.associations.size
    }.getOrNull()

    /** Pure. [previous]: the version of the start before (null: the first start that kept one). No names of places. */
    fun line(version: String, previous: String?, fullScreen: Boolean?, associations: Int?, phone: PhoneStatus?): String {
        val before = when (previous) {
            null -> "first start with this line"
            version -> "same version as the start before"
            else -> "before it $previous"
        }
        val screen = when (fullScreen) { true -> "allowed"; false -> "not allowed"; null -> "not known" }
        val watch = when (associations) { null -> "not known"; 0 -> "none"; 1 -> "1 watch"; else -> "$associations watches" }
        fun word(b: Boolean?, yes: String, no: String) = when (b) { true -> yes; false -> no; null -> "not known" }
        val kept = if (phone == null) "not read" else listOf(
            word(phone.driving, "driving", "not driving"), word(phone.asleep, "asleep", "awake"), word(phone.atHome, "at home", "not at home"),
            "in ${phone.areas.size} area${if (phone.areas.size == 1) "" else "s"}", "activity ${phone.activity ?: "not known"}",
        ).joinToString(", ")
        return "Start: version $version ($before); full-screen alarm $screen; companion association $watch; phone state as kept: $kept"
    }
}
