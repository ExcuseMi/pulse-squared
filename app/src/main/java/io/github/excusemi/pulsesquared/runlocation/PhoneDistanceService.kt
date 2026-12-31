package io.github.excusemi.pulsesquared.runlocation

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.utils.LocalDataStorage

/**
 * The phone's GPS while a watch workout asks for it ([PhoneDistance]): a foreground service of type location with an
 * ongoing notification, started at the workout's start or resume and stopped when it ends (its stop or a fail-safe).
 * It holds a partial wake lock while it runs: the positions and the distances every 3 s go on with the screen off.
 */
class PhoneDistanceService : Service() {
    private val language = io.github.excusemi.pulsesquared.i18n.LanguageResources()
    override fun getResources(): android.content.res.Resources = language.of(baseContext, super.getResources())

    private var manager: LocationManager? = null
    private val listener = LocationListener { loc -> onLocation(loc) }
    private val handler = android.os.Handler(Looper.getMainLooper())
    private var wakeLock: android.os.PowerManager.WakeLock? = null

    /** Every second: [PhoneDistance.tick] ends a session the watch left without a stop; the service ends with it. */
    private val ticker = object : Runnable {
        override fun run() {
            if (PhoneDistance.tick()) { refreshNotification(); handler.postDelayed(this, TICK_MS) }
            else {
                AppLog.log(LogSource.Workouts, "Phone distance: the GPS service ends, no workout runs")
                stopSelf()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        val started = runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type) }
        if (started.isFailure) {
            val e = started.exceptionOrNull()!!
            AppLog.failure(LogSource.Workouts, "Phone distance: the phone's GPS service was refused (type location; ${permissionState(this)}; ${phoneState(this)})", e)
            PhoneDistance.serviceFailed(e.javaClass.simpleName)
            stopSelf()
            return START_NOT_STICKY
        }
        if (manager == null) {
            AppLog.log(LogSource.Workouts, "Phone distance: the GPS service runs in the foreground, type location, its notification on its own channel " +
                "(${permissionState(this)}; ${phoneState(this)})")
            if (gpsLimitedWithScreenOff(this)) AppLog.log(LogSource.Workouts, "Phone distance: power saving limits the GPS while the screen is off: positions may stop then")
            holdWakeLock()
            requestUpdates()
            handler.postDelayed(ticker, TICK_MS)
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun requestUpdates() {
        val m = getSystemService(LocationManager::class.java) ?: return
        manager = m
        reading = true
        runCatching { m.requestLocationUpdates(LocationManager.GPS_PROVIDER, PhoneDistanceFilter.MIN_TIME_MS, PhoneDistanceFilter.STEP_M, listener, Looper.getMainLooper()) }
            .onFailure { PhoneDistance.serviceFailed(it.javaClass.simpleName); stopSelf() }
    }

    @SuppressLint("WakelockTimeout")
    private fun holdWakeLock() {
        if (wakeLock != null) return
        wakeLock = runCatching {
            getSystemService(android.os.PowerManager::class.java)?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "pulsesquared:phone-gps")
                ?.apply { setReferenceCounted(false); acquire(PhoneDistance.MAX_SESSION_MS + 60_000) }
        }.onFailure { AppLog.failure(LogSource.Workouts, "Phone distance: no wake lock for the GPS", it) }.getOrNull()
    }

    private fun onLocation(loc: Location) {
        val ageMs = (SystemClock.elapsedRealtimeNanos() - loc.elapsedRealtimeNanos) / 1_000_000
        io.github.excusemi.pulsesquared.services.PhonePosition.seen(this, io.github.excusemi.pulsesquared.services.PhoneFix(loc.latitude, loc.longitude, null, System.currentTimeMillis() - ageMs))
        PhoneDistance.onFix(Fix(System.currentTimeMillis() - ageMs, loc.latitude, loc.longitude, if (loc.hasAccuracy()) loc.accuracy else null, ageMs,
            if (loc.hasSpeed()) loc.speed else null))
    }

    private var shownText: String? = null
    private var shownAtMs = 0L

    /** The time and distance on the notification, at most every [NOTIFICATION_EVERY_MS] and only when they changed. */
    private fun refreshNotification() {
        val now = SystemClock.elapsedRealtime()
        if (now - shownAtMs < NOTIFICATION_EVERY_MS) return
        shownAtMs = now
        val text = figures()
        if (text == shownText) return
        runCatching { getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification()) }
    }

    /** "2.15 km · 12:34", "Paused · 2.15 km" or "Waiting for GPS"; null before the session is there. */
    private fun figures(): String? {
        val s = LiveWorkout.state.value ?: return null
        val t = io.github.excusemi.pulsesquared.ui.activities.ActiveWorkoutText.of(s, LiveWorkout.clock(), io.github.excusemi.pulsesquared.utils.AppUnits.miles.value)
        val distance = "${t.distance} ${t.distanceUnit}"
        return when (s.status) {
            LiveWorkout.Status.WAITING -> getString(R.string.activities_live_waiting)
            LiveWorkout.Status.PAUSED -> "${getString(R.string.activities_live_paused)} · $distance"
            LiveWorkout.Status.RUNNING -> "$distance · ${t.time}"
        }
    }

    /**
     * Always shown while the GPS runs: its own channel at default importance (no sound),
     * ongoing, shown at once; not tied to the connection notification's setting. A tap opens the live workout page.
     */
    private fun notification(): android.app.Notification {
        val text = figures()
        shownText = text
        val saving = if (gpsLimitedWithScreenOff(this)) getString(R.string.phone_distance_power_saving) else null
        val body = listOfNotNull(text, saving).joinToString("\n").ifEmpty { null }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_watch_later_black_24dp)
            .setContentTitle(getString(R.string.phone_distance_notification))
            .setContentText(text ?: saving)
            .apply { if (saving != null && body != null) setStyle(NotificationCompat.BigTextStyle().bigText(body)) }
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(PendingIntent.getActivity(this, 0x5D_02, LiveWorkoutOpen.intent(this),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .build()
    }

    override fun onDestroy() {
        reading = false
        handler.removeCallbacks(ticker)
        RouteRecorder.flush()
        runCatching { manager?.removeUpdates(listener) }
        manager = null
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        /** Default importance without sound: shown in full in the shade, not minimised. */
        private const val CHANNEL_ID = "phone_distance_on"
        private const val NOTIFICATION_EVERY_MS = 5_000L

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            runCatching {
                nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, context.getString(R.string.phone_distance_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                })
            }
        }
        /** A workout reads the phone's GPS now: Android gives positions in the background too. */
        @Volatile var reading = false
            private set
        private const val NOTIFICATION_ID = 0x5D_01
        private const val TICK_MS = 1_000L
        private val setupScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

        /** Fine and background location, and whether the notification shows. */
        fun permissionState(context: Context): String {
            fun has(p: String) = androidx.core.content.ContextCompat.checkSelfPermission(context, p) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val background = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || has(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            val shown = runCatching { androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(false)
            return "fine location ${yes(has(android.Manifest.permission.ACCESS_FINE_LOCATION))}, all the time ${yes(background)}, notification ${if (shown) "shown" else "hidden"}"
        }

        /** The screen, the app in front or not, power saving and battery optimisation: what can stop the positions. */
        fun phoneState(context: Context): String = runCatching {
            val pm = context.getSystemService(android.os.PowerManager::class.java)
            val info = android.app.ActivityManager.RunningAppProcessInfo().also { android.app.ActivityManager.getMyMemoryState(it) }
            val app = when {
                info.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "app in front"
                info.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "app in the background with a foreground service"
                else -> "app in the background (importance ${info.importance})"
            }
            val saving = when {
                pm?.isPowerSaveMode != true -> "power saving off"
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> "power saving on (location: ${locationModeName(pm.locationPowerSaveMode)})"
                else -> "power saving on"
            }
            listOf(if (pm?.isInteractive == true) "screen on" else "screen off", app, saving,
                if (pm?.isDeviceIdleMode == true) "idle (Doze)" else null,
                "battery optimisation ${if (pm?.isIgnoringBatteryOptimizations(context.packageName) == true) "off" else "on"}",
            ).filterNotNull().joinToString(", ")
        }.getOrDefault("phone state unknown")

        /** Power saving is on with a location mode that stops or thins the GPS while the screen is off. */
        fun gpsLimitedWithScreenOff(context: Context): Boolean = runCatching {
            val pm = context.getSystemService(android.os.PowerManager::class.java) ?: return false
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && pm.isPowerSaveMode && pm.locationPowerSaveMode in setOf(android.os.PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF,
                android.os.PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF, android.os.PowerManager.LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF)
        }.getOrDefault(false)

        private fun locationModeName(mode: Int): String = when (mode) {
            android.os.PowerManager.LOCATION_MODE_NO_CHANGE -> "no change"
            android.os.PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF -> "GPS off with the screen off"
            android.os.PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF -> "all off with the screen off"
            android.os.PowerManager.LOCATION_MODE_FOREGROUND_ONLY -> "apps in front only"
            android.os.PowerManager.LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF -> "thinned with the screen off"
            else -> "mode $mode"
        }

        private fun yes(b: Boolean) = if (b) "yes" else "no"

        /** True when the service was asked to start (it may still be refused: [PhoneDistance.serviceFailed]). */
        fun start(context: Context): Boolean =
            runCatching { context.startForegroundService(Intent(context, PhoneDistanceService::class.java)) }
                .onFailure { AppLog.failure(LogSource.Workouts, "Phone distance: the phone's GPS service could not start", it) }
                .isSuccess

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, PhoneDistanceService::class.java)) }
        }

        /** Positions older than this that no stored workout covers are dropped. */
        private const val LOOSE_ROUTE_MS = 30L * 24 * 60 * 60_000

        /** The history of the watch with link key [key] (its id: where its workouts are, [RouteHistory]). */
        private fun historyOf(app: Context, key: String) = io.github.excusemi.pulsesquared.history.HistoryDb.forWatch(app,
            io.github.excusemi.pulsesquared.history.RouteHistory.keyOf(key) { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) })

        /** The route's positions go to the watch's own history ([RouteRecorder]); written in order, one at a time. */
        private fun installRoute(app: Context) {
            val writes = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1)
            RouteRecorder.sink = { key, rows ->
                setupScope.launch(writes) {
                    runCatching { historyOf(app, key).dao().putRoutePoints(rows) }
                        .onSuccess { AppLog.log(LogSource.Workouts, "Phone distance: ${rows.size} route positions saved") }
                        .onFailure { AppLog.failure(LogSource.Workouts, "Phone distance: saving ${rows.size} route positions failed", it) }
                }
            }
            RouteRecorder.onSessionEnd = { key ->
                setupScope.launch(writes) {
                    runCatching { historyOf(app, key).dao().pruneLooseRoutePoints(System.currentTimeMillis() - LOOSE_ROUTE_MS) }
                        .onSuccess { n -> if (n > 0) AppLog.log(LogSource.Workouts, "Phone distance: $n old route positions without a workout deleted") }
                }
            }
        }

        /** Wires the watch's 0x48 to [PhoneDistance] with the phone's own parts; called once when the app starts. */
        fun install(context: Context) {
            val app = context.applicationContext
            PhoneDistanceAsk.load(app)
            PhoneDistance.ports = PhoneDistance.Ports(
                permitted = { PhoneDistanceAsk.permitted(app) },
                gpsOn = { PhoneDistanceAsk.gpsOn(app) },
                startUpdates = { start(app) },
                stopUpdates = { stop(app) },
                permissionMissing = { PhoneDistanceAsk.missing(app); GpsPower.locationMissing(app) },
                log = { AppLog.log(LogSource.Workouts, "Phone distance: $it") },
                setupDone = { key -> io.github.excusemi.pulsesquared.data.repository.Watches.of(key)?.setupDone ?: true },
                afterSetup = { key, run ->
                    setupScope.launch {
                        runCatching { io.github.excusemi.pulsesquared.data.repository.Watches.of(key)?.awaitSetup() }
                        run()
                    }
                },
                route = { key, fix, newStretch ->
                    RouteRecorder.onPosition(key, fix, newStretch); LiveWorkout.onPosition(fix, newStretch)
                    LiveWorkoutEvents.current?.onPosition(key, fix)
                },
                pausedFix = { key, fix -> LiveWorkoutEvents.current?.onPausedFix(key, fix) },
                routeDone = { ended -> if (ended) RouteRecorder.end() else RouteRecorder.flush() },
                phoneState = { phoneState(app) },
            )
            installRoute(app)
            LiveWorkout.install()
            GpsPower.install(app)
            org.avmedia.gshockapi.io.RunLocationFrames.listener = { watch, command, reply -> PhoneDistance.onCommand(watch, command, reply) }
            WatchWorkout.install()
        }
    }
}
