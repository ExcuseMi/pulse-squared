package io.github.excusemi.pulsesquared.phoneevents

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.car.app.connection.CarConnection
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watch.AppStores
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDateTime

/**
 * Runs the phone sources that are on: Do Not Disturb and the battery by broadcasts while the app runs, driving by
 * Android Auto and activity transitions, sleep by the Sleep API, home and areas by watching the places (the build's
 * [PhoneSensing]; all reach [PhoneEventsReceiver] even when the app was stopped). A source the build cannot run
 * ([SensingSupport]) stays off. Nothing leaves the phone; events carry no coordinates.
 */
object PhoneEventsRuntime {
    private const val ACTION_TRANSITION = "io.github.excusemi.pulsesquared.PHONE_ACTIVITY_TRANSITION"
    private const val ACTION_GEOFENCE = "io.github.excusemi.pulsesquared.PHONE_GEOFENCE"
    internal const val ACTION_SLEEP = "io.github.excusemi.pulsesquared.PHONE_SLEEP"
    private const val ACTION_DRIVE_STOP = "io.github.excusemi.pulsesquared.PHONE_DRIVE_STOP"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + io.github.excusemi.pulsesquared.log.WorkTime("phone events"))
    /** The app, once [apply] ran: the places the driving detector's hold looks up. */
    @Volatile private var app: Context? = null
    val driving = DrivingDetector(
        scope,
        log = { AppLog.log(LogSource.App, it) },
        placeId = { name -> app?.let { PhonePlaces.of(it).areas().firstOrNull { p -> p.name == name }?.id } },
        placeKept = { id -> app?.let { settings(it).state(PhoneSource.HOME).on && PhonePlaces.of(it).all().any { p -> p.id == id } } ?: true },
        wake = ::driveStopAlarm,
        homeOn = { app?.let { settings(it).state(PhoneSource.HOME).on } ?: true },
        insideAreas = { app?.let { PhonePlaces.of(it).areas().filter { p -> PhoneFacts.inside(home = false, area = p.name) == true }.map { p -> p.id } }.orEmpty() },
    ).also { d ->
        PhoneFacts.onPlace = { p, h, i -> d.onPlace(p, h, i) }
    }
    val sleep: SleepDetector = SleepDetector(
        log = { AppLog.log(LogSource.App, it) },
        lastActiveMs = { awake.lastActiveMs },
        inUseNow = AwakeWatch::inUseNow,
        bedtime = { io.github.excusemi.pulsesquared.utils.NightGuard.current() },
        // While the wake-up alarm runs its proof says awake, not a reading ([io.github.excusemi.pulsesquared.wakeup.WakeSleep]).
        wakeUpHold = { app?.let { io.github.excusemi.pulsesquared.wakeup.WakeSleep.holds(io.github.excusemi.pulsesquared.wakeup.WakeUpStore(it).wake().state) } },
        wakeUpGoesOn = { app?.let { io.github.excusemi.pulsesquared.wakeup.WakeSleep.goesOn(io.github.excusemi.pulsesquared.wakeup.WakeUpStore(it).wake().state) } },
        skippedAhead = { ms -> app?.let { io.github.excusemi.pulsesquared.wakeup.AlarmSkip.ahead(io.github.excusemi.pulsesquared.wakeup.WakeUpStore(it).skips(), java.time.Instant.ofEpochMilli(ms)) } ?: false },
        lastRead = { awake.lastRead?.let { r -> WatchRead(r.atMs, r.steps, heartRateAt(r.atMs)) } },
    )
    /** The watch's heart rate in the minutes before [ms]; null without the app or slots. */
    private fun heartRateAt(ms: Long): HeartRateNow? = app?.let { heartRateNow(it, io.github.excusemi.pulsesquared.utils.NightGuard.local(ms)) }
    /** What the person does ends asleep ([AwakeSigns]), whatever said asleep. */
    val awake: AwakeSigns = AwakeSigns(log = { AppLog.log(LogSource.App, it) }, onActive = { sleep.onActive() }, outsideBedtime = { ms ->
        val t = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
        !SleepDetector.bedtimeHours(runCatching { io.github.excusemi.pulsesquared.utils.NightGuard.current() }.getOrDefault(listOf(io.github.excusemi.pulsesquared.utils.NightGuard.DEFAULT)), t.hour * 60 + t.minute)
    }, heartAt = ::heartRateAt, lastAsleepReadingMs = { sleep.lastAsleepMs })

    private var dndReceiver: BroadcastReceiver? = null
    private var batteryReceiver: BroadcastReceiver? = null
    private var car: CarConnection? = null
    private val carObserver = Observer<Int> { driving.onCar(it == CarConnection.CONNECTION_TYPE_PROJECTION || it == CarConnection.CONNECTION_TYPE_NATIVE) }

    /**
     * The phone alarm at the drive's stop window end ([DrivingDetector.checkStop]); null cancels it. Exact and allowed
     * while idle: the in-app timer stands still while the phone sleeps. Without the exact alarm permission an inexact one.
     */
    private fun driveStopAlarm(atMs: Long?) {
        val c = app ?: return
        val manager = c.getSystemService(AlarmManager::class.java) ?: return
        val p = PendingIntent.getBroadcast(c, ACTION_DRIVE_STOP.hashCode(), Intent(c, PhoneEventsReceiver::class.java).setAction(ACTION_DRIVE_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (atMs == null) return manager.cancel(p)
        runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, p)
            else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, p)
        }.onFailure { AppLog.log(LogSource.App, "Phone events: the drive stop alarm could not be set: ${it.message}") }
    }

    /** This build's sensing ([io.github.excusemi.pulsesquared.flavor.Flavor.sensing]); a test sets its own ([sensingForTest]). */
    private val sensing: PhoneSensing get() = sensingForTest ?: io.github.excusemi.pulsesquared.flavor.Flavor.sensing

    @Volatile internal var sensingForTest: PhoneSensing? = null

    fun settings(context: Context) = PhoneSourceSettings(AppStores.LocalKeyValueStore(context.applicationContext), SensingSupport.caps)

    fun granted(context: Context): (String) -> Boolean = { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    /** At start, when the app comes back and after each change: turns off what lost a permission, runs what is on. */
    @Synchronized
    fun apply(context: Context) {
        val app = context.applicationContext
        this.app = app
        val on = runCatching { settings(app).check(Build.VERSION.SDK_INT, granted(app)) { AppLog.log(LogSource.App, it) } }.getOrElse { emptySet() }
        for (s in PhoneSource.entries) runCatching { if (s in on) start(app, s) else stop(app, s) }
            .onFailure { AppLog.log(LogSource.App, "Phone events: ${s.title} could not start: ${it.message}") }
    }

    private fun start(app: Context, s: PhoneSource) = when (s) {
        PhoneSource.DND -> if (dndReceiver == null) {
            dndReceiver = register(app, IntentFilter(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)) { postDnd(app) }
            postDnd(app)
        } else Unit
        PhoneSource.CHARGING -> if (batteryReceiver == null) {
            batteryReceiver = register(app, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) { onBattery(it) }
        } else Unit
        PhoneSource.DRIVING -> startDriving(app)
        PhoneSource.SLEEP -> startSleep(app)
        PhoneSource.HOME -> startGeofences(app)
    }

    private fun stop(app: Context, s: PhoneSource) {
        when (s) {
            PhoneSource.DND -> dndReceiver?.let { runCatching { app.unregisterReceiver(it) } }.also { dndReceiver = null }
            PhoneSource.CHARGING -> batteryReceiver?.let { runCatching { app.unregisterReceiver(it) } }.also { batteryReceiver = null }
            PhoneSource.DRIVING -> {
                car?.let { c -> Handler(Looper.getMainLooper()).post { c.type.removeObserver(carObserver) } }
                car = null
                if (Sensing.ACTIVITY in sensing.supported && has(app, "android.permission.ACTIVITY_RECOGNITION")) {
                    sensing.stopActivity(app, pending(app, ACTION_TRANSITION))
                }
                driving.onCar(false); driving.onVehicle(false)
            }
            PhoneSource.SLEEP -> if (Sensing.SLEEP in sensing.supported && has(app, "android.permission.ACTIVITY_RECOGNITION")) {
                sensing.stopSleep(app, pending(app, ACTION_SLEEP))
            }
            PhoneSource.HOME -> {
                fenced = null
                locationReceiver?.let { runCatching { app.unregisterReceiver(it) } }.also { locationReceiver = null }
                if (Sensing.PLACES in sensing.supported) sensing.stopPlaces(app) { placePending(app, it) }
            }
        }
    }

    private fun register(app: Context, filter: IntentFilter, on: (Intent) -> Unit): BroadcastReceiver {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { runCatching { on(i) } }
        }
        ContextCompat.registerReceiver(app, r, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        return r
    }

    private fun postDnd(app: Context) {
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        PhoneSignals.dnd(nm.currentInterruptionFilter)?.let { PhoneFacts.post(EventKind.DND_CHANGED, it) }
    }

    private fun onBattery(i: Intent) {
        PhoneFacts.post(EventKind.CHARGING_CHANGED, PhoneSignals.charging(i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)))
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).takeIf { it > 0 } ?: return
        if (level < 0) return
        val last = (PhoneFacts.latest(EventKind.PHONE_BATTERY_CHANGED)?.fields?.get(PhoneEventKinds.LEVEL)?.value as? Number)?.toInt()
        PhoneSignals.batteryStep(level * 100 / scale, last)?.let { PhoneFacts.post(EventKind.PHONE_BATTERY_CHANGED, mapOf(PhoneEventKinds.LEVEL to EventField(it.toLong(), unit = "%"))) }
    }

    @SuppressLint("MissingPermission")
    private fun startDriving(app: Context) {
        if (car == null) {
            val c = CarConnection(app)
            car = c
            Handler(Looper.getMainLooper()).post { c.type.observeForever(carObserver) }
        }
        // Without activity recognition driving is Android Auto alone.
        if (Sensing.ACTIVITY !in sensing.supported) return
        sensing.startActivity(app, pending(app, ACTION_TRANSITION)) { AppLog.log(LogSource.App, "Phone events: activity recognition refused: $it") }
    }

    @SuppressLint("MissingPermission")
    private fun startSleep(app: Context) {
        if (Sensing.SLEEP !in sensing.supported) return
        sensing.startSleep(app, pending(app, ACTION_SLEEP)) { AppLog.log(LogSource.App, "Phone events: sleep detection refused: $it") }
    }

    /** The sleep detection's readings and segments of [i] to [sleep], with the watch's recent heart rate. Off the main thread. */
    private fun onSleep(app: Context, i: Intent) {
        val sensed = sensing.read(Sensing.SLEEP, i)
        val readings = sensed.filterIsInstance<Sensed.SleepReadings>().flatMap { it.readings }
        if (readings.isNotEmpty()) {
            val hr = heartRateNow(app)
            readings.sortedBy { it.atMs }.forEach { sleep.onReading(it, hr) }
            // The state now, kept with this time: a restart within the next hours starts from it.
            SleepKeep.touch()
        }
        sensed.filterIsInstance<Sensed.SleepNight>().map { it.segment }.sortedBy { it.endMs }.forEach { sleep.onSegment(it, System.currentTimeMillis()) }
    }

    /**
     * The current watch's heart rate slots of the last minutes (today and yesterday, for just after midnight), its
     * resting rate and the median heart rate of its night records of the last [NIGHTS] days.
     */
    private fun heartRateNow(app: Context, now: LocalDateTime = LocalDateTime.now()): HeartRateNow? = runCatching {
        val dao = HistoryDb.get(app).dao()
        val days = listOf(now.toLocalDate().minusDays(1), now.toLocalDate())
        val slots = days.flatMap { d -> dao.hrSlotsOf(d.toString()).filter { io.github.excusemi.pulsesquared.history.HrTrust.trusted(it.reliability) }.map { d.atStartOfDay().plusMinutes(it.minute.toLong()) to it.bpm } }
        val span = SleepDetector.inSpan(slots, now)
        SleepDetector.median(span)?.let { bpm ->
            val nights = (0L until NIGHTS).mapNotNull { dao.night(now.toLocalDate().minusDays(it).toString())?.hr }
            val rest = io.github.excusemi.pulsesquared.history.RestHr.valid(dao.allDays())
            HeartRateNow(bpm, days.reversed().firstNotNullOfOrNull { rest[it.toString()] }, SleepDetector.median(nights), span.size, span.minOrNull(), span.maxOrNull())
        }
    }.getOrNull()

    /** The watch's heart rate now ([heartRateNow]); null without slots of the last minutes. For the early night's proof. */
    fun heartNow(context: Context): HeartRateNow? = heartRateNow(context.applicationContext)

    /** The nights whose usual heart rate counts. */
    private const val NIGHTS = 7L

    /** The places watched in this process; null: none yet (a new process asks for them again). */
    private var fenced: List<Place>? = null

    /**
     * Watches the places when they changed (or in a new process), then checks the position once: a place added while
     * standing in it is entered now, not at the next crossing of its edge.
     */
    @Synchronized
    private fun startGeofences(app: Context) {
        if (Sensing.PLACES !in sensing.supported) return
        if (locationReceiver == null) runCatching {
            // Location turned back on: places Android dropped while it was off are watched again.
            locationReceiver = register(app, IntentFilter(android.location.LocationManager.PROVIDERS_CHANGED_ACTION)) { onLocationChanged(app) }
        }
        val places = PhonePlaces.of(app).all()
        if (places == fenced) return
        fenced = places
        sensing.watchPlaces(app, places, { placePending(app, it) },
            onRefused = { synchronized(this) { fenced = null }; AppLog.log(LogSource.App, "Phone events: geofences refused: $it") },
            done = { if (places.isNotEmpty()) checkPosition(app, places) })
    }

    /** Listens for location turned on again while Home and areas are on ([startGeofences]). */
    private var locationReceiver: BroadcastReceiver? = null

    @Synchronized
    private fun onLocationChanged(app: Context) {
        if (fenced != null || !settings(app).state(PhoneSource.HOME).on) return
        val on = runCatching { app.getSystemService(android.location.LocationManager::class.java)?.isLocationEnabled }.getOrNull()
        if (on == false) return
        AppLog.log(LogSource.App, "Phone events: location is on again, Home and areas watched again")
        startGeofences(app)
    }

    /**
     * Android dropped the watched places ([why]: location turned off, Play services restarted): they are asked for again
     * now, and when that is refused (location still off) once location is back or at the next [apply].
     */
    @Synchronized
    private fun lostGeofences(app: Context, why: String) {
        fenced = null
        AppLog.log(LogSource.App, "Phone events: geofence error $why: Home and areas watched again")
        runCatching { startGeofences(app) }.onFailure { AppLog.log(LogSource.App, "Phone events: Home and areas could not be watched again: ${it.message}") }
    }

    /** One current position against [places]: entered where it is inside, left where it is clearly outside one it was in. */
    private fun checkPosition(app: Context, places: List<Place>) {
        scope.launch {
            val l = runCatching { io.github.excusemi.pulsesquared.services.PhonePosition.fresh(app, io.github.excusemi.pulsesquared.services.PositionNeed.ROUGH, POSITION_TIMEOUT_MS) }
                .onFailure { AppLog.log(LogSource.App, "Phone events: the position check failed: ${it.message}") }.getOrNull()
                ?: return@launch AppLog.log(LogSource.App, "Phone events: no position to check the places")
            val changes = PlaceCheck.changes(places, l.lat, l.lon, l.accuracyM?.toDouble() ?: UNSURE_M, ::insideNow)
            AppLog.log(LogSource.App, "Phone events: position checked (${l.accuracyM?.toInt() ?: "?"} m): " +
                PlaceCheck.inside(places, l.lat, l.lon).joinToString { it.name }.ifEmpty { "in no place" })
            changes.forEach { (p, entered) ->
                AppLog.log(LogSource.App, "Phone events: position check: ${p.id} ${if (entered) "entered" else "left (known inside, outside by more than the accuracy)"}")
                PhoneSignals.place(p, entered).let { (k, f) -> PhoneFacts.post(k, f) }
            }
        }
    }

    private const val POSITION_TIMEOUT_MS = 15_000L

    /** A position that does not say how sure it is: never a reason to call a place left. */
    private const val UNSURE_M = 5_000.0

    private fun insideNow(p: Place): Boolean? = PhoneFacts.inside(p.id == PhonePlaces.HOME_ID, p.name)

    private fun has(app: Context, p: String) = granted(app)(p)

    private fun pending(app: Context, action: String, place: String? = null): PendingIntent {
        val i = Intent(app, PhoneEventsReceiver::class.java).setAction(action)
        if (place != null) i.data = android.net.Uri.fromParts(PLACE_SCHEME, place, null)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        return PendingIntent.getBroadcast(app, (action + place.orEmpty()).hashCode(), i, flags)
    }

    /** The places' callback: one for all ([place] null) or one per place (its id in the intent's data). */
    private fun placePending(app: Context, place: String?) = pending(app, ACTION_GEOFENCE, place)

    /** The scheme of a place callback's data: its id is the rest ([placeOf]). */
    const val PLACE_SCHEME = "pulsesquared-place"

    /** The place id a per-place callback carries; null for one for all. */
    fun placeOf(i: Intent): String? = i.data?.takeIf { it.scheme == PLACE_SCHEME }?.schemeSpecificPart

    /** A sleep intent for [PhoneEventsReceiver]: read on a worker (the heart rate is in the database), [done] after. */
    internal fun onSleepIntent(app: Context, i: Intent, done: () -> Unit) {
        if (!settings(app).state(PhoneSource.SLEEP).on) return done()
        // The wake-up's state is read through it ([sleep]), also when the receiver started the process.
        if (this.app == null) this.app = app.applicationContext
        scope.launch(Dispatchers.IO) {
            try { onSleep(app, i) } catch (e: Exception) { AppLog.log(LogSource.App, "Phone events: sleep: ${e.message}") } finally { done() }
        }
    }

    /** What [PhoneEventsReceiver] got from the build's sensing. */
    internal fun onIntent(app: Context, i: Intent) {
        if (this.app == null) this.app = app
        val s = settings(app)
        when (i.action) {
            ACTION_DRIVE_STOP -> driving.checkStop()
            ACTION_TRANSITION -> if (s.state(PhoneSource.DRIVING).on) sensing.read(Sensing.ACTIVITY, i).forEach {
                when (it) {
                    is Sensed.Activity -> PhoneSignals.onTransition(it.activity, it.enter, driving, it.atMs)
                    is Sensed.Problem -> AppLog.log(LogSource.App, "Phone events: activity recognition: ${it.message}")
                    else -> Unit
                }
            }
            ACTION_GEOFENCE -> if (s.state(PhoneSource.HOME).on) {
                val places = PhonePlaces.of(app)
                sensing.read(Sensing.PLACES, i).forEach {
                    when (it) {
                        is Sensed.PlaceCrossed -> PhoneSignals.crossing(it.id, it.entered, places::name, PhoneFacts::inside) { line -> AppLog.log(LogSource.App, line) }
                            ?.let { (k, fields) -> PhoneFacts.post(k, fields) }
                        is Sensed.Problem -> lostGeofences(app, it.message)
                        else -> Unit
                    }
                }
            }
        }
    }
}

/** Activity transitions, sleep and place crossings from the build's sensing ([PhoneSensing]). */
class PhoneEventsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == PhoneEventsRuntime.ACTION_SLEEP) {
            val pending = goAsync()
            return PhoneEventsRuntime.onSleepIntent(context.applicationContext, intent) { pending.finish() }
        }
        runCatching { PhoneEventsRuntime.onIntent(context.applicationContext, intent) }
            .onFailure { AppLog.log(LogSource.App, "Phone events: ${it.message}") }
    }
}
