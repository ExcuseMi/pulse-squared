package io.github.excusemi.pulsesquared.runlocation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Power saving and battery optimisation while a phone GPS workout runs: the app cannot switch them off itself, so once
 * per session it asks. With the app in front a dialog ([prompt]), else a notification; each opens Battery Saver's
 * settings ("Turn off") or Android's one-tap prompt to leave the app's battery alone ("Keep GPS running"). [limited]
 * feeds the live card's line. Nothing outside a session.
 */
object GpsPower {
    /** What can stop the GPS: power saving with its location mode (null: unknown), battery optimisation of the app. */
    data class Check(val powerSave: Boolean, val locationMode: Int?, val optimised: Boolean) {
        /** Power saving on with a location mode that may stop or thin the GPS (an unknown mode counts). */
        val limitsGps: Boolean get() = powerSave && locationMode != PowerManager.LOCATION_MODE_NO_CHANGE
        val asks: Boolean get() = limitsGps || optimised
    }

    enum class Way { NONE, DIALOG, NOTIFICATION }

    /** How a session start asks about [check]: nothing, a dialog with the app in front, else a notification. Pure. */
    fun way(check: Check, inFront: Boolean, askedThisSession: Boolean): Way = when {
        askedThisSession || !check.asks -> Way.NONE
        inFront -> Way.DIALOG
        else -> Way.NOTIFICATION
    }

    private val _limited = MutableStateFlow(false)
    /** Power saving limits the GPS while a session runs (the live card's line). */
    val limited: StateFlow<Boolean> = _limited

    private val _prompt = MutableStateFlow<Check?>(null)
    /** The dialog to show now (the app was in front at the session's start); null: none. */
    val prompt: StateFlow<Check?> = _prompt

    private const val CHANNEL_ID = "workout_gps"
    private const val NOTIFICATION_ID = 0x5D_03
    private var session: Pair<String, Long>? = null
    private var receiver: BroadcastReceiver? = null
    private var notified = false

    /** Follows [PhoneDistance.state]; called once when the app starts. */
    fun install(context: Context) {
        val app = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
            PhoneDistance.state.collect { s ->
                val watch = s.watch
                if (s.phase == PhoneDistance.Phase.IDLE || watch == null) { if (session != null) ended(app) }
                else if (s.phase == PhoneDistance.Phase.RUNNING && session != (watch to s.startedAtMs)) {
                    if (session != null) ended(app)
                    session = watch to s.startedAtMs
                    started(app)
                }
            }
        }
    }

    fun read(context: Context): Check = runCatching {
        val pm = context.getSystemService(PowerManager::class.java)
        Check(pm.isPowerSaveMode, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pm.locationPowerSaveMode else null,
            !pm.isIgnoringBatteryOptimizations(context.packageName))
    }.getOrDefault(Check(false, null, false))

    private fun inFront(): Boolean = runCatching {
        val info = android.app.ActivityManager.RunningAppProcessInfo().also { android.app.ActivityManager.getMyMemoryState(it) }
        info.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }.getOrDefault(false)

    private fun started(app: Context) {
        runCatching { app.getSystemService(NotificationManager::class.java)?.cancel(LOCATION_NOTIFICATION_ID) }
        _locationPrompt.value = false
        val check = read(app)
        _limited.value = check.limitsGps
        listen(app)
        val front = inFront()
        val what = describe(check)
        when (way(check, front, askedThisSession = false)) {
            Way.NONE -> {}
            Way.DIALOG -> { _prompt.value = check; log("asked in the app ($what)") }
            Way.NOTIFICATION -> { notify(app, check); log("asked in a notification, the app is in the background ($what)") }
        }
    }

    private fun ended(app: Context) {
        session = null
        receiver?.let { r -> runCatching { app.unregisterReceiver(r) } }
        receiver = null
        _limited.value = false
        if (_prompt.value != null) { _prompt.value = null; log("the question in the app is gone, the workout ended") }
        if (notified) { cancel(app); log("the notification is gone, the workout ended") }
    }

    private fun listen(app: Context) {
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = powerSaveChanged(app)
        }
        receiver = r
        runCatching { app.registerReceiver(r, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)) }
            .onFailure { receiver = null; AppLog.failure(LogSource.Workouts, "Workout GPS: power saving changes are not followed", it) }
    }

    private fun powerSaveChanged(app: Context) {
        if (session == null) return
        val check = read(app)
        _limited.value = check.limitsGps
        log("power saving changed during the workout (${describe(check)})")
        if (check.limitsGps) return
        _prompt.value?.let { p ->
            _prompt.value = p.copy(powerSave = false, optimised = p.optimised && check.optimised).takeIf { it.asks }
            log(if (_prompt.value == null) "the question in the app is gone, power saving is off" else "the question in the app keeps only battery optimisation")
        }
        if (notified) { cancel(app); log("the notification is gone, power saving is off") }
    }

    /** The dialog was answered: [keepRunning] asked Android to leave the app's battery alone; else it is closed. */
    fun answered(keepRunning: Boolean) {
        val p = _prompt.value ?: return
        _prompt.value = if (keepRunning) p.copy(optimised = false).takeIf { it.asks } else null
        log(if (keepRunning) "Keep GPS running chosen in the app" else "the question in the app closed")
    }

    private fun describe(c: Check) = listOf(
        if (c.powerSave) "power saving on" + (if (c.limitsGps) ", it limits the GPS" else ", the GPS is not limited") else "power saving off",
        "battery optimisation ${if (c.optimised) "on" else "off"}",
    ).joinToString(", ")

    private fun log(text: String) = AppLog.log(LogSource.Workouts, "Workout GPS: $text")

    private fun notify(app: Context, check: Check) {
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, app.getString(R.string.gps_power_channel), NotificationManager.IMPORTANCE_HIGH))
            val saver = PendingIntent.getActivity(app, 0x5D_04, batterySaverIntent(app), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val keep = PendingIntent.getActivity(app, 0x5D_05, keepRunningIntent(app), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(app, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_watch_later_black_24dp)
                .setContentTitle(app.getString(if (check.limitsGps) R.string.gps_power_notification_title else R.string.gps_optimised_title))
                .setContentText(app.getString(if (check.limitsGps) R.string.gps_power_text else R.string.gps_optimised_text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setAutoCancel(true)
                .setContentIntent(if (check.limitsGps) saver else keep)
                .apply {
                    if (check.limitsGps) addAction(0, app.getString(R.string.gps_power_turn_off), saver)
                    if (check.optimised) addAction(0, app.getString(R.string.gps_keep_running), keep)
                }
                .build()
            nm.notify(NOTIFICATION_ID, n)
            notified = true
        }.onFailure { AppLog.failure(LogSource.Workouts, "Workout GPS: the notification could not be shown", it) }
    }

    private fun cancel(app: Context) {
        runCatching { app.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
        notified = false
    }

    /** Battery Saver's settings, else the battery's page, else the app's own settings. */
    fun batterySaverIntent(context: Context): Intent = firstThatOpens(context,
        Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), Intent(Intent.ACTION_POWER_USAGE_SUMMARY), appSettings(context))

    /** Android's one-tap prompt to leave the app's battery alone, else the list of apps it leaves alone. */
    @android.annotation.SuppressLint("BatteryLife")
    fun keepRunningIntent(context: Context): Intent = firstThatOpens(context,
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appSettings(context))

    private fun appSettings(context: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

    private fun firstThatOpens(context: Context, vararg intents: Intent): Intent =
        (intents.firstOrNull { runCatching { it.resolveActivity(context.packageManager) != null }.getOrDefault(false) } ?: intents.last())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Opens [intent] from the app (the dialog, the live card's line). */
    fun open(context: Context, intent: Intent) {
        runCatching { context.startActivity(intent) }.onFailure { AppLog.failure(LogSource.Workouts, "Workout GPS: the settings did not open", it) }
    }

    private const val LOCATION_NOTIFICATION_ID = 0x5D_06
    /** A workout start refused for "all the time" asks again only after this long (the watch may ask a few times). */
    private const val LOCATION_ASK_EVERY_MS = 10 * 60_000L
    private var locationAskedAtMs = 0L

    private val _locationPrompt = MutableStateFlow(false)
    /** The dialog asking for location "all the time" (a workout start was refused for it with the app in front). */
    val locationPrompt: StateFlow<Boolean> = _locationPrompt

    /** Whether a refused start asks again now. Pure. */
    fun asksForLocation(nowMs: Long, lastAskedMs: Long): Boolean = lastAskedMs == 0L || nowMs - lastAskedMs >= LOCATION_ASK_EVERY_MS

    /**
     * A watch workout's start was refused: location is not allowed all the time (without it Android gives a GPS
     * started from the background no positions). Asks in the app when it is in front, else in a notification that
     * opens the app's settings.
     */
    @Synchronized
    fun locationMissing(context: Context) {
        val app = context.applicationContext
        val now = android.os.SystemClock.elapsedRealtime()
        if (!asksForLocation(now, locationAskedAtMs)) { log("location all the time missing, asked less than 10 min ago: not again"); return }
        locationAskedAtMs = now
        if (inFront()) { _locationPrompt.value = true; log("location all the time missing: asked in the app") }
        else {
            runCatching {
                val nm = app.getSystemService(NotificationManager::class.java) ?: return
                nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, app.getString(R.string.gps_power_channel), NotificationManager.IMPORTANCE_HIGH))
                val open = PendingIntent.getActivity(app, 0x5D_07, locationSettingsIntent(app), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                nm.notify(LOCATION_NOTIFICATION_ID, NotificationCompat.Builder(app, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_watch_later_black_24dp)
                    .setContentTitle(app.getString(R.string.gps_location_notification_title))
                    .setContentText(app.getString(R.string.gps_location_how))
                    .setStyle(NotificationCompat.BigTextStyle().bigText(app.getString(R.string.workoutset_phone_location_allow_sub) + "\n" + app.getString(R.string.gps_location_how)))
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .setContentIntent(open)
                    .addAction(0, app.getString(R.string.gps_location_open), open)
                    .build())
                log("location all the time missing: asked in a notification, the app is in the background")
            }.onFailure { AppLog.failure(LogSource.Workouts, "Workout GPS: the location notification could not be shown", it) }
        }
    }

    fun locationAnswered(open: Boolean) {
        _locationPrompt.value = false
        log(if (open) "location all the time: the person opens the permission" else "location all the time: not now")
    }

    /** The app's settings page, where Permissions > Location > Allow all the time is. */
    fun locationSettingsIntent(context: Context): Intent = appSettings(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Only for tests. */
    internal fun promptForTest(c: Check?) { _prompt.value = c }
}
