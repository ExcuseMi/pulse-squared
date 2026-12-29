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
    // RestoreCleanup.NEVER_MOVES: its presence at a first start says the data was copied without Android's rules.
    private const val PREFS = "startup_line"
    private const val KEY = "version"
    private const val KEY_PID = "pid"
    private const val KEY_STARTED = "started"
    private const val KEY_ALIVE = "alive"
    /** The last sign of life is kept at most this often (each App log line counts). */
    private const val BEAT_MS = 30_000L
    private val lastBeat = java.util.concurrent.atomic.AtomicLong(0)

    /** What is kept of the process before this one: its pid, its start and its last App log line (ms). */
    data class Before(val pid: Int, val startedMs: Long, val aliveMs: Long) {
        val lastMs: Long get() = maxOf(startedMs, aliveMs)
    }

    /**
     * Android's record of how a process ended ([android.app.ApplicationExitInfo]): [status] the signal (SIGNALED) or the
     * exit code (EXIT_SELF), [rssKb] and [pssKb] its memory (0: not known), [subReason] the finer reason Android prints
     * ("10 (USER STOP)"; its getter is not public), null when not known.
     */
    data class Exit(
        val pid: Int, val atMs: Long, val reason: Int, val description: String?, val importance: Int, val pssKb: Long,
        val status: Int = 0, val rssKb: Long = 0, val subReason: String? = null,
    )

    /** The phone's power state at this start: what may have ended the process before by the person's settings; null: not known. */
    data class Power(val saver: Boolean?, val restricted: Boolean?, val bucket: Int?)

    /** [startedLocked]: the process started before the first unlock after a restart (a locked boot). */
    fun log(context: Context, startedLocked: Boolean = false) {
        runCatching {
            val app = context.applicationContext
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val previous = prefs.getString(KEY, null)
            val before = prefs.getInt(KEY_PID, 0).takeIf { it > 0 }?.let { Before(it, prefs.getLong(KEY_STARTED, 0), prefs.getLong(KEY_ALIVE, 0)) }
            val now = System.currentTimeMillis()
            val elapsed = android.os.SystemClock.elapsedRealtime()
            val bootMs = now - elapsed
            val startedMs = now - (elapsed - android.os.Process.getStartElapsedRealtime())
            prefs.edit().putString(KEY, BuildConfig.VERSION_NAME).putInt(KEY_PID, android.os.Process.myPid())
                .putLong(KEY_STARTED, startedMs).putLong(KEY_ALIVE, now).apply()
            lastBeat.set(now)
            CpuLine.start(android.os.Process.getStartElapsedRealtime(), android.os.Process.getStartUptimeMillis())
            AppLog.onLine = {
                CpuLine.tick()
                val t = System.currentTimeMillis()
                val l = lastBeat.get()
                if (t - l >= BEAT_MS && lastBeat.compareAndSet(l, t)) prefs.edit().putLong(KEY_ALIVE, t).apply()
            }
            val fullScreen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) runCatching { WakeUpNotifications.canFullScreen(app) }.getOrNull() else true
            AppLog.log(LogSource.App, line(BuildConfig.VERSION_NAME, previous, fullScreen, associations(app), runCatching { PhoneStatus.of(Events.events.value) }.getOrNull()))
            val zone = java.time.ZoneId.systemDefault()
            val cause = startCause(app)
            val updated = previous != null && previous != BuildConfig.VERSION_NAME
            AppLog.log(LogSource.App, causeLine(startedLocked, cause?.first, cause?.second, cause?.third, updated, bootMs, before, now, zone))
            beforeLine(before, previousExit(app, before), bootMs, now, zone, power(app))?.let { AppLog.log(LogSource.App, it) }
        }
    }

    /** What Android says started this process (Android 15 and later): its START_REASON_, the intent's action and component. */
    private fun startCause(app: Context): Triple<Int, String?, String?>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return null
        return runCatching {
            val am = app.getSystemService(android.app.ActivityManager::class.java) ?: return@runCatching null
            val s = am.getHistoricalProcessStartReasons(1).firstOrNull()?.takeIf { it.pid == android.os.Process.myPid() } ?: return@runCatching null
            Triple(s.reason, s.intent?.action, s.intent?.component?.className?.substringAfterLast('.'))
        }.getOrNull()
    }

    /**
     * Android's record of the end of the process before this one (Android 11 and later), asked for its pid when kept.
     * Android keeps none for a process ended by the phone shutting down: the latest record is then of an older one.
     */
    private fun previousExit(app: Context, before: Before?): Exit? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            val am = app.getSystemService(android.app.ActivityManager::class.java) ?: return@runCatching null
            val e = am.getHistoricalProcessExitReasons(app.packageName, before?.pid ?: 0, 1).firstOrNull() ?: return@runCatching null
            Exit(e.pid, e.timestamp, e.reason, e.description, e.importance, e.pss, e.status, e.rss, subReason(e.toString()))
        }.getOrNull()
    }

    private val SUB_REASON = Regex("""subreason=(\d+)(?: \(([^)]*)\))?""")

    /** Pure. The sub-reason in ApplicationExitInfo's text ("subreason=10 (USER STOP)"): "10 (USER STOP)"; null without one or for 0. */
    fun subReason(text: String?): String? {
        val m = SUB_REASON.find(text ?: return null) ?: return null
        if (m.groupValues[1] == "0") return null
        return m.groupValues[1] + (m.groupValues[2].takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "")
    }

    /** Battery saver, the app's background restriction and its standby bucket now. */
    private fun power(app: Context): Power = Power(
        saver = runCatching { app.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode }.getOrNull(),
        restricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) runCatching { app.getSystemService(android.app.ActivityManager::class.java)?.isBackgroundRestricted }.getOrNull() else null,
        bucket = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) runCatching { app.getSystemService(android.app.usage.UsageStatsManager::class.java)?.appStandbyBucket }.getOrNull() else null,
    )

    /** Pure. [exit] when it is the end of the process [before] (same pid, after its start); nothing kept: the latest record. */
    fun exitOf(before: Before?, exit: Exit?): Exit? = exit?.takeIf { before == null || (it.pid == before.pid && it.atMs >= before.startedMs) }

    /** Pure. The line about the process before: Android's reason when it kept one for that process, else its last sign of life. */
    fun beforeLine(before: Before?, exit: Exit?, bootMs: Long, nowMs: Long, zone: java.time.ZoneId, power: Power? = null): String? {
        exitOf(before, exit)?.let { return exitLine(it, java.time.Instant.ofEpochMilli(it.atMs).atZone(zone).toLocalTime(), power) }
        if (before == null) return null
        val restart = if (bootMs > before.lastMs) "; the phone was restarted at ${stamp(bootMs, nowMs, zone)}" else ""
        return "Start: the process before ended without a reason from Android (last sign of life ${stamp(before.lastMs, nowMs, zone)}$restart)"
    }

    /**
     * Pure. What started this process, as far as it is known: [startedLocked], else Android's [reason] (ApplicationStartInfo's
     * START_REASON_, Android 15 and later) with the intent's [action] and [component]; without it a phone restart since
     * [before] or an [updated] version.
     */
    fun causeLine(
        startedLocked: Boolean, reason: Int?, action: String?, component: String?, updated: Boolean,
        bootMs: Long, before: Before?, nowMs: Long, zone: java.time.ZoneId,
    ): String {
        val boot = "the phone's restart at ${stamp(bootMs, nowMs, zone)}"
        val restarted = before != null && bootMs > before.lastMs
        val what = when {
            startedLocked || action == "android.intent.action.LOCKED_BOOT_COMPLETED" -> "$boot (locked boot, before the first unlock)"
            reason == 1 || action == "android.intent.action.BOOT_COMPLETED" -> "$boot (unlocked boot)"
            action == "android.intent.action.MY_PACKAGE_REPLACED" -> "an app update"
            reason == 0 -> "an alarm"
            reason == 6 -> "opening the app"
            reason == 7 -> "opening the app from Recents"
            reason == 11 -> "opening a screen of the app"
            reason == 3 -> "a broadcast" + (action?.let { " ($it)" } ?: "")
            reason == 10 -> "a service" + (component?.let { " ($it)" } ?: "")
            reason == 5 -> "a background job"
            reason == 9 -> "a push message"
            reason == 4 -> "a content provider"
            reason == 2 -> "a backup"
            reason != null -> "the system (other)"
            restarted && nowMs - bootMs < RESTART_START_MS -> boot
            updated -> "an app update"
            else -> null
        }
        return what?.let { "Start: started by $it" } ?: "Start: what started the app is not known"
    }

    /** Without Android's reason, a start this soon after a phone restart is taken as started by it. */
    private const val RESTART_START_MS = 15 * 60_000L

    /** Pure: "10:23:40", or "Fri 10:23:40" when not today. */
    private fun stamp(ms: Long, nowMs: Long, zone: java.time.ZoneId): String {
        val t = java.time.Instant.ofEpochMilli(ms).atZone(zone)
        val today = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val pattern = if (t.toLocalDate() == today) "HH:mm:ss" else "EEE HH:mm:ss"
        return java.time.format.DateTimeFormatter.ofPattern(pattern, java.util.Locale.ENGLISH).format(t)
    }

    /**
     * Pure. Android's record [e] in words, with its codes (reason, signal or exit code, sub-reason, importance, PSS and
     * RSS, description) and the phone's [power] state now: low memory, a force stop and the person's battery saver
     * then tell apart.
     */
    fun exitLine(e: Exit, at: java.time.LocalTime, power: Power? = null): String {
        val status = when {
            e.reason == 2 -> "signal ${e.status}" + (SIGNALS[e.status]?.let { " $it" } ?: "")
            e.reason == 1 -> "exit code ${e.status}"
            e.status != 0 -> "status ${e.status}"
            else -> null
        }
        val codes = listOfNotNull("reason ${e.reason} ${REASONS[e.reason] ?: "UNKNOWN"}", status, e.subReason?.let { "sub-reason $it" }).joinToString(", ")
        val mem = listOfNotNull(e.pssKb.takeIf { it > 0 }?.let { "PSS ${it / 1024} MB" }, e.rssKb.takeIf { it > 0 }?.let { "RSS ${it / 1024} MB" })
            .takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = ", memory ") ?: ""
        val text = e.description?.trim()?.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""
        val phone = power?.let { p ->
            listOfNotNull(
                p.saver?.let { if (it) "battery saver on" else "battery saver off" },
                p.restricted?.let { if (it) "background use restricted" else "background use not restricted" },
                p.bucket?.let { "standby bucket ${BUCKETS[it] ?: it.toString()}" },
            ).takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "; phone now: ")
        } ?: ""
        return exitLine(e.reason, text, e.importance, at) + " [$codes; importance ${e.importance}$mem]$phone"
    }

    private val REASONS = mapOf(
        0 to "UNKNOWN", 1 to "EXIT_SELF", 2 to "SIGNALED", 3 to "LOW_MEMORY", 4 to "CRASH", 5 to "CRASH_NATIVE", 6 to "ANR",
        7 to "INITIALIZATION_FAILURE", 8 to "PERMISSION_CHANGE", 9 to "EXCESSIVE_RESOURCE_USAGE", 10 to "USER_REQUESTED",
        11 to "USER_STOPPED", 12 to "DEPENDENCY_DIED", 13 to "OTHER", 14 to "FREEZER", 15 to "PACKAGE_STATE_CHANGE", 16 to "PACKAGE_UPDATED",
    )
    private val SIGNALS = mapOf(6 to "(SIGABRT)", 9 to "(SIGKILL)", 11 to "(SIGSEGV)", 15 to "(SIGTERM)")
    private val BUCKETS = mapOf(5 to "exempted", 10 to "active", 20 to "working set", 30 to "frequent", 40 to "rare", 45 to "restricted", 50 to "never")

    /** Pure: the words of a REASON_ code, the description's text ("" or " (lmk)") and the importance. */
    private fun exitLine(reason: Int, text: String, importance: Int, at: java.time.LocalTime): String {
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
        return "Start: the process before ended at ${at.withNano(0)}: $why$text, it was $state"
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
