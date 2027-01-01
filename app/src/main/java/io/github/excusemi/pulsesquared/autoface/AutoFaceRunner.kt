package io.github.excusemi.pulsesquared.autoface

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.autolight.AutoLightRunner
import io.github.excusemi.pulsesquared.autolight.Place
import io.github.excusemi.pulsesquared.tide.TideMode
import io.github.excusemi.pulsesquared.tide.TidePorts
import io.github.excusemi.pulsesquared.routine.live.RoutineWork
import io.github.excusemi.pulsesquared.services.PhonePosition
import io.github.excusemi.pulsesquared.watchvalues.PhoneLocation
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.ActorType
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.phoneevents.PhoneStatus
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.SettingOwner
import io.github.excusemi.pulsesquared.providers.builtin.content.BuiltinContent
import io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent
import io.github.excusemi.pulsesquared.providers.core.ContentRequest
import io.github.excusemi.pulsesquared.providers.core.ContentResult
import io.github.excusemi.pulsesquared.providers.core.ContentSlot
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import io.github.excusemi.pulsesquared.ui.today.MeasurementHintSource
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watchface.FacePin
import io.github.excusemi.pulsesquared.watchvalues.HealthVariables
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.ValueRulesEval
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * The Android side of [AutoFacePlan]: the phone events, the health reads and the clock go in, the face goes to the
 * watch through the catalog (Recent names the reason). Nothing is written while the face is pinned ([FacePin]); a face
 * meant while the watch was away is written when it is back.
 */
object AutoFaceRunner {
    /** Its name on its events of before (Activity files them under Changing by itself). */
    const val ACTOR_NAME = "Automatic watch face"

    /** The actor of the writes, as Activity shows it: the routine that sets the face, by its name. */
    private fun actor(context: Context): Actor = Actor.routine(runCatching { routine(context)?.name }.getOrNull() ?: ACTOR_NAME)
    private val KEYS = FacePin.KEYS + "hr_measurement"
    private const val TICK_MS = 60_000L

    private val lock = Mutex()
    /** The last skip reason logged (in memory: after a restart it is said once more). */
    @Volatile private var lastSkip: String? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + io.github.excusemi.pulsesquared.log.WorkTime("watch face"))

    /** The store of the watch with key [watch]: by default the one the running code works for, else the screens' watch. */
    fun store(context: Context, watch: String = io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(context)) =
        AutoFaceStore(io.github.excusemi.pulsesquared.watch.PerWatch.featureStore(context, AppStores.LocalKeyValueStore(context.applicationContext), watch))

    /**
     * On: the routine that sets the face ("Watch face", [io.github.excusemi.pulsesquared.routines.FaceRoutine]) is on for
     * the watch with key [watch]; false when it cannot be read.
     */
    fun isOn(context: Context, watch: String = io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(context)): Boolean =
        runCatching { routine(context, watch)?.on == true }.getOrDefault(false)

    /** The routine that sets the face on the watch with key [watch], on or not; null when there is none. */
    fun routine(context: Context, watch: String = io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(context)) =
        io.github.excusemi.pulsesquared.routines.FaceRoutine.owner(io.github.excusemi.pulsesquared.routines.WhileRunner.store(context).all(watch))

    /** At the app's start: the job when on, the events, the health reads, the clock and the warning on a JS plugin's page that sets the face too. */
    fun install(context: Context) {
        val app = context.applicationContext
        AutoFaceWorker.schedule(app, anyOn(app))
        JsRuntimePlugin.addSettingOwner(SettingOwner { keys ->
            if (keys.any { it in FacePin.KEYS } && isOn(app)) app.getString(R.string.autoface_conflict) else null
        })
        scope.launch { Events.live.collect { e -> runCatching { seen(app, e) }.onFailure { Timber.w(it, "Automatic watch face: an event was not followed") } } }
        scope.launch {
            H5600Session.storedCount.drop(1).collect {
                runCatching { healthRead(app) }.onFailure { AppLog.log(LogSource.App, "Automatic watch face: a health read was not followed (${it.javaClass.simpleName}: ${it.message})") }
            }
        }
        scope.launch {
            // At the start: the state as kept, then what the phone says now (an event lost over the restart).
            runCatching {
                if (isOn(app)) {
                    logState(app, "at the app's start")
                    reconcile(app, System.currentTimeMillis())
                }
            }.onFailure { Timber.w(it, "Automatic watch face: the start was not followed") }
            follow(app)
        }
    }

    /** Whether the face's routine is on for any watch. */
    private fun anyOn(app: Context): Boolean = isOn(app) || io.github.excusemi.pulsesquared.routines.WhileRunner.watches(app).any { isOn(app, it) }

    private var loop: Job? = null

    /** The minute clock and the pin, while the face's routine is on for a watch. A check that runs when the last goes off is finished. */
    @Synchronized
    private fun follow(app: Context) {
        if (!anyOn(app)) { loop?.cancel(); loop = null; return }
        if (loop?.isActive == true) return
        loop = RoutineWork.track("face clock", scope.launch {
            launch {
                // The pin taken off by hand: the face for the moment at once (a pin that runs out is seen by the clock).
                FacePin.until.drop(1).collect {
                    withContext(NonCancellable) { runCatching { pinEnded(app) }.onFailure { Timber.w(it, "Automatic watch face: the end of the pin was not followed") } }
                }
            }
            while (isActive) {
                delay(TICK_MS)
                withContext(NonCancellable) { clock(app) }
            }
        })
    }

    /** As [io.github.excusemi.pulsesquared.routines.WhileRunner.watchKnown], for the face's routine. */
    fun watchKnown(context: Context) {
        val app = context.applicationContext
        val on = anyOn(app)
        if (on == (loop?.isActive == true)) return
        AutoFaceWorker.schedule(app, on)
        follow(app)
    }

    /** Tests: nothing runs any more. */
    internal fun resetForTest() { scope.coroutineContext.cancelChildren(); kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(5_000) { scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.join() } } }; loop = null; notTaken.clear(); elapsed = android.os.SystemClock::elapsedRealtime }

    /** The state in one App log line: at the app's start and once a day. */
    private fun logState(context: Context, why: String) {
        val st = store(context)
        val now = System.currentTimeMillis()
        val pin = FacePin.until.value.takeIf { FacePin.holds(it, now) }?.let { if (it == FacePin.FOREVER) "pinned" else "pinned for ${(it - now) / 60_000} min" } ?: "not pinned"
        AppLog.log(LogSource.App, "Automatic watch face state ($why): " + FaceFacts.describe(st.state, st.watch, st.pending, now) + ", $pin")
        st.stateLoggedDay = java.time.LocalDate.now().toString()
    }

    /** What the phone says now against the kept state: a lost "woke up", "stopped driving" or "left the area" is made up for, and logged. */
    private suspend fun reconcile(context: Context, now: Long) {
        val st = store(context)
        val phone = PhoneStatus.of(Events.events.value, Events.context.value)
        // Places are read by the rules themselves (the phone's areas): only asleep and driving are kept here.
        val drivingAt = Events.events.value.firstOrNull { it.actor.type == ActorType.PHONE && (it.kind == EventKind.DRIVING_STARTED || it.kind == EventKind.DRIVING_STOPPED) }?.createdAt ?: 0L
        val inputs = AutoFacePlan.reconcile(st.load().copy(tideArea = ""), st.state, PhoneNow(phone.driving, phone.asleep, phone.areas, drivingAt), now)
        for (input in inputs) {
            AppLog.log(LogSource.App, "Automatic watch face: the phone says otherwise than the kept state, followed: " + when (input) {
                is AutoFaceInput.Driving -> if (input.driving) "driving" else "not driving"
                is AutoFaceInput.Sleep -> if (input.asleep) "asleep" else "awake"
                is AutoFaceInput.Area -> if (input.inside) "in the tide area" else "not in the tide area"
                else -> input.javaClass.simpleName
            })
            step(context, input)
        }
    }

    /** A face was held back by the pin and the pin is over: the face for this moment. */
    private suspend fun pinEnded(context: Context) {
        if (!isOn(context)) return
        val st = store(context)
        if (!st.heldByPin || FacePin.holds(FacePin.until.value, System.currentTimeMillis())) return
        st.heldByPin = false
        AppLog.log(LogSource.App, "Automatic watch face: the pin ended, the face for this moment again")
        step(context, AutoFaceInput.Refresh(System.currentTimeMillis()))
    }

    /**
     * A face [face] (or its item) the watch did not take: the link ([io.github.excusemi.pulsesquared.watch.PerWatch.link])
     * its write went out on, the tries on that link so far, and when the next one is due ([elapsed]; [NEVER]: not on
     * this link by itself).
     */
    private data class NotTaken(val face: Face, val link: Int, val tries: Int, val dueAt: Long)

    /**
     * The last failed write of each watch: the pending face goes again after [AGAIN_MS] on the same link (it can stay
     * up for hours), then once each time the watch is free again ([freed]) or on another link. In memory: a new process
     * has a new link.
     */
    private val notTaken = java.util.concurrent.ConcurrentHashMap<String, NotTaken>()
    internal val AGAIN_MS = listOf(60_000L, 5 * 60_000L, 15 * 60_000L)
    private const val NEVER = Long.MAX_VALUE

    /** Milliseconds since boot, deep sleep counted. */
    @Volatile internal var elapsed: () -> Long = android.os.SystemClock::elapsedRealtime

    private fun linkNow(watchKey: String): Int =
        io.github.excusemi.pulsesquared.watch.PerWatch.link(io.github.excusemi.pulsesquared.watch.PerWatch.acting() ?: watchKey)

    /** The live watch did not take the pending face on this link, and its next try is not due yet. */
    private fun waitsForNextTry(): Boolean =
        SmartAlarmRunner.live.orEmpty().let { w -> notTaken[w]?.let { it.link == linkNow(w) && elapsed() < it.dueAt } == true }

    /** Why a pending face goes now: again on the link that did not take it, or the watch is back. Asked before its write. */
    private fun pendingReason(): Int = SmartAlarmRunner.live.orEmpty().let { w ->
        if (notTaken[w]?.link == linkNow(w)) R.string.autoface_reason_again else R.string.autoface_reason_back
    }

    /** Keeps that [face] was not taken on [link]: [before] is the failure before it, whose tries go on for the same face and link. */
    private fun failed(watch: String, face: Face, link: Int, before: NotTaken?) {
        val tries = if (before != null && before.face == face && before.link == link) before.tries + 1 else 1
        notTaken[watch] = NotTaken(face, link, tries, AGAIN_MS.getOrNull(tries - 1)?.let { elapsed() + it } ?: NEVER)
    }

    /** When the pending face of [watch] goes again, in the App log's words. */
    private fun nextTry(watch: String): String {
        val f = notTaken[watch]?.takeIf { it.link == linkNow(watch) }
        val left = f?.let { if (it.dueAt == NEVER) null else (it.dueAt - elapsed()).coerceAtLeast(0L) }
        return when {
            watch.isBlank() -> "it waits for the watch"
            f == null -> "tried again at the next check"
            left == null -> "tried again when the watch is free again or connects again"
            else -> "tried again in ${(left + 59_999) / 60_000} min, or when the watch is free again or connects again"
        }
    }

    /** The watch no longer asks not to be changed (its busy hold ended): a face it did not take goes now, once. As that watch's work. */
    suspend fun freed(context: Context) {
        if (!isOn(context)) return
        val watch = SmartAlarmRunner.live.orEmpty()
        lock.withLock { notTaken.computeIfPresent(watch) { _, f -> f.copy(dueAt = 0L) } } ?: return
        retryPending(context)
    }

    /** A face that waits (the watch was away, or its write failed) is written once the watch is there and its next try is due. */
    private suspend fun retryPending(context: Context) {
        if (SmartAlarmRunner.live.isNullOrBlank()) return
        lock.withLock {
            val st = store(context)
            val f = st.pending ?: return@withLock
            if (FacePin.holds(FacePin.until.value, System.currentTimeMillis())) return@withLock
            if (waitsForNextTry()) return@withLock
            st.pending = null
            val reason = pendingReason()
            write(context, f) { it.getString(reason) }
        }
    }

    /** The clock (the minute tick and the 15-minute job); with the tide moment by port on, the phone's position too. */
    suspend fun clock(context: Context) = io.github.excusemi.pulsesquared.watch.PerWatch.eachLive { clockOne(context) }

    private suspend fun clockOne(context: Context) {
        if (!isOn(context)) return
        val now = System.currentTimeMillis()
        if (store(context).stateLoggedDay != java.time.LocalDate.now().toString()) logState(context, "daily")
        reconcile(context, now)
        pinEnded(context)
        retryPending(context)
        step(context, tidePosition(context, now) ?: AutoFaceInput.Tick(now))
    }

    /** The position and the watch's ports, only while the tide moment is on and follows the ports; else null. */
    private fun tidePosition(context: Context, now: Long): AutoFaceInput.Position? = runCatching {
        if (!isOn(context) || rules(context).rules.none { r -> r.rule.all.any { it is io.github.excusemi.pulsesquared.conditions.Condition.NearTidePort } }) return@runCatching null
        if (Capabilities.TIDE_FACE !in watchCapabilities(context.appEntry().features())) return@runCatching null
        AutoFaceInput.Position(now, place(context), watchPorts(context))
    }.onFailure { Timber.w(it, "Automatic watch face: the tide position was not read") }.getOrNull()

    /** Where the phone is: no permission, the place now, else the last one it gave, else unknown. */
    fun place(context: Context): Place {
        if (!PhonePosition.granted(context)) return Place.NoPermission
        val st = store(context)
        val now = runCatching { PhoneLocation.coarse(context) }.getOrNull()?.let { (lat, lon) -> Place.At(lat, lon) }
        if (now != null && now != st.place) st.place = now
        return now ?: st.place ?: Place.Unknown
    }

    /** The tide ports the watch has: the fixed ports, else the port last sent (the station list of the Tide page). Reads the station asset: not on the main thread. */
    fun watchPorts(context: Context): List<PortSpot> {
        val entry = context.appEntry()
        val port = entry.tidePort()
        val fixed = entry.fixedPorts()
        val stations = port.stations()
        return TidePortRule.watchPorts(fixed.mode(), fixed.picks(stations), fixed.written().values, port.sent()?.name, stations)
    }

    /** The tide moment started: in automatic tide mode the nearest station goes to the watch when it is due (as the Tide page does). */
    private suspend fun sendNearestPort(context: Context) {
        runCatching {
            if (SmartAlarmRunner.live.isNullOrBlank()) return
            val entry = context.appEntry()
            if (entry.fixedPorts().mode() != TideMode.AUTOMATIC) return
            val here = place(context) as? Place.At ?: return
            val port = entry.tidePort()
            val near = TidePorts.nearest(here.lat, here.lon, port.stations())
            port.autoSendIfDue(port.readSetting(), near)?.let { AppLog.log(LogSource.App, "Automatic watch face: tide port sent ($it)") }
        }.onFailure { Timber.w(it, "Automatic watch face: the tide port was not sent") }
    }

    /**
     * The routine that sets the face changed on [watch] (its page, a template): the job set or
     * cancelled; turned on, the state starts from what is known now; on, the face for this moment checked at once.
     */
    fun routineChanged(context: Context, watch: String) {
        val app = context.applicationContext
        val st = store(app, watch)
        val on = isOn(app, watch)
        val was = st.routineOn
        AutoFaceWorker.schedule(app, anyOn(app))
        follow(app)
        if (on != was) {
            st.routineOn = on
            AppLog.log(LogSource.App, "Automatic watch face: " + if (on) "on, by the rules: " + ValueRulesEval.describe(rules(app, watch), ::faceName) else "off")
        }
        if (on) scope.launch {
            if (!was) start(app)
            clock(app)
        }
    }

    /** The face rules of the watch with key [watch]: the cases of the routine that sets the face; none without one. */
    fun rules(context: Context, watch: String = io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(context)): ValueRules<Face> =
        routine(context, watch)?.let(io.github.excusemi.pulsesquared.routines.FaceRoutine::rules) ?: ValueRules(emptyList(), FaceRules.KEEP)

    /** The conditions of [watch] as the face's rules read them now (the phone's, with the face's own facts). */
    fun snapshot(context: Context, watch: String): io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot {
        val now = System.currentTimeMillis()
        return FaceFacts.snapshot(io.github.excusemi.pulsesquared.conditions.LiveConditions(context, watch).snapshot(), store(context, watch).state, now, ZoneId.systemDefault())
    }

    /** A face in the App log: "custom heart_rate", "keep". */
    fun faceName(f: Face): String = (f.face + " " + f.item.orEmpty()).trim()

    /** The watch connected (or is back): what it shows read, a face meant while it was away written, then the clock. */
    suspend fun connected(context: Context) {
        if (!isOn(context)) return
        readWatch(context)
        lock.withLock {
            val st = store(context)
            val f = st.pending ?: return@withLock
            // Run again on the same link (the watch was measuring): it waits for its next try.
            if (waitsForNextTry()) return@withLock
            st.pending = null
            val reason = pendingReason()
            write(context, f) { it.getString(reason) }
        }
        clock(context)
    }

    /** Turned on: asleep, driving and the tide area from the latest phone events, worn from the history, the watch's face. */
    private suspend fun start(context: Context) {
        val phone = PhoneStatus.of(Events.events.value, Events.context.value)
        val now = System.currentTimeMillis()
        val caps = runCatching { watchCapabilities(context.appEntry().features()) }.getOrDefault(emptySet())
        // Worn as the shared judgement keeps it; the history only before any read was kept.
        val kept = if (Capabilities.CODED_SETTINGS in caps) AutoLightRunner.wornMarks(context) else null
        val worn = kept == null && AutoLightRunner.worn(context, caps, now) == true
        lock.withLock {
            val st = store(context)
            val old = st.state
            st.state = old.copy(
                tick = 0, asleep = phone.asleep == true, driving = phone.driving == true,
                wornAt = kept?.wornAt ?: if (worn) now else old.wornAt, offAt = kept?.offAt ?: old.offAt, winner = null,
            )
            st.pending = null
        }
        readWatch(context)
    }

    /** What the watch shows and its heart rate measurement: read from the watch, else as last kept. */
    private suspend fun readWatch(context: Context) {
        val entry = context.appEntry()
        val ids = KEYS.mapNotNull(SettingsCatalog::find)
        val read = if (SmartAlarmRunner.live.isNullOrBlank()) emptyMap()
        else runCatching { entry.catalog().read(ids) }.getOrDefault(emptyMap())
        val kept = runCatching { MeasurementHintSource.settingsOfCurrentWatch(entry.pluginHub()) }.getOrDefault(emptyMap())
        fun value(k: String) = (read[k] ?: kept[k]) as? String
        lock.withLock {
            val st = store(context)
            val w = st.watch
            st.watch = WatchFace(value("watch_face") ?: w.face, value("custom_slot") ?: w.item)
            value("hr_measurement")?.let { st.state = st.state.copy(hrMode = it) }
        }
    }

    /**
     * Another face (or item) was picked on the watch itself while one it did not take waits for its next try: the pick
     * stays, the next change of the rules sets a face again. A face meant while the watch was away still goes. Under [lock].
     */
    private fun pickedByHand(context: Context, e: Event) {
        if (e.fields[io.github.excusemi.pulsesquared.log.EventText.CHANGE]?.value != io.github.excusemi.pulsesquared.log.EventText.Change.WATCH.name) return
        val watch = e.watch ?: return
        val st = store(context, watch)
        val f = st.pending ?: return
        if (notTaken[watch]?.face != f) return
        fun other(key: String, wanted: String?) = wanted != null && e.fields[key]?.value.let { it != null && it != wanted }
        if (!other("watch_face", f.face) && !other("custom_slot", f.item)) return
        st.pending = null
        notTaken.remove(watch)
        AppLog.log(LogSource.App, "Automatic watch face: ${faceName(f)} not tried again, another one was picked on the watch")
    }

    /** The phone events and the watch's setting changes. */
    internal suspend fun seen(context: Context, e: Event) {
        if (e.kind == EventKind.WATCH_SETTING_CHANGED) {
            if (KEYS.none { it in e.fields }) return
            lock.withLock {
                val st = store(context)
                val w = st.watch
                st.watch = WatchFace(e.fields["watch_face"]?.value as? String ?: w.face, e.fields["custom_slot"]?.value as? String ?: w.item)
                pickedByHand(context, e)
            }
            val mode = e.fields["hr_measurement"]?.value as? String ?: return
            if (isOn(context)) step(context, AutoFaceInput.HrMode(e.createdAt, mode))
            else lock.withLock { store(context).let { it.state = it.state.copy(hrMode = mode) } }
            return
        }
        if (e.actor.type != ActorType.PHONE) return
        val sleepHrAt = if (e.kind != EventKind.SLEEP_STARTED && e.kind != EventKind.SLEEP_STOPPED) 0L
        else runCatching { AutoLightRunner.lastHeartRate(context, watchCapabilities(context.appEntry().features()), e.createdAt) }.getOrDefault(0L)
        // The shared worn judgement takes the heart rate too, with the face off as well.
        runCatching { AutoLightRunner.wornHeartRate(context, sleepHrAt, e.createdAt) }
        if (!isOn(context)) return
        val input = when (e.kind) {
            // A recent heart rate of the watch with it: asleep wearing the watch is worn.
            EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED -> AutoFaceInput.Sleep(e.createdAt, e.kind == EventKind.SLEEP_STARTED, sleepHrAt)
            EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED -> AutoFaceInput.Driving(e.createdAt, e.kind == EventKind.DRIVING_STARTED)
            EventKind.AREA_ENTERED, EventKind.AREA_LEFT -> (e.fields[PhoneEventKinds.AREA]?.value as? String)?.let {
                AutoFaceInput.Area(e.createdAt, it, e.kind == EventKind.AREA_ENTERED)
            }
            EventKind.HOME_ENTERED, EventKind.HOME_LEFT -> AutoFaceInput.Area(e.createdAt, io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.HOME_ID, e.kind == EventKind.HOME_ENTERED)
            else -> null
        } ?: return
        // Leaving a place in a vehicle starts the drive again in the phone's own state (DrivingDetector): its event follows.
        step(context, input)
    }

    /** A health read was stored: today's values to the plan. */
    private suspend fun healthRead(context: Context) {
        val data = H5600Session.data ?: return
        // One moment for the day check and the steps' stamp: the history's wait below can pass midnight.
        val readAt = System.currentTimeMillis()
        val v = HealthVariables.values(data, java.time.Instant.ofEpochMilli(readAt).atZone(ZoneId.systemDefault()).toLocalDate())
        fun n(k: String) = (v[k] as? Number)?.toLong()
        // Worn and taken off are read from the history: this read's heart rate and steps first, not the read's before.
        io.github.excusemi.pulsesquared.history.HistoryStore.settled()
        val now = System.currentTimeMillis()
        val caps = runCatching { watchCapabilities(context.appEntry().features()) }.getOrDefault(emptySet())
        // The shared worn judgement, kept with the face off too (the light and sound routines read it).
        val worn = AutoLightRunner.wornRead(context, caps, now, n("health.steps_today"), n("health.hr_recent_avg"))
        if (!isOn(context)) return
        step(context, AutoFaceInput.Values(
            now, n("health.steps_today"), n("health.hr_recent_avg"), n("health.step_goal"),
            v["health.sleep_date"] as? String, n("health.sleep_score"), n("health.sleep_total_min"),
            offWrist = AutoLightRunner.offWrist(context, caps, now) == true,
            hrAt = AutoLightRunner.lastHeartRate(context, caps, now),
            worn = worn,
            stepsAt = readAt,
            sleepRated = data.h5600?.sleep?.night?.let(FaceFacts::rated),
        ))
    }

    /** One step of the plan, kept, and its face written. Safe to call often. */
    suspend fun step(context: Context, input: AutoFaceInput): Unit = io.github.excusemi.pulsesquared.watch.PerWatch.eachLive { stepOne(context, input) }

    /** [step] for one watch (several watches: each connected always-connected watch, with its own settings and state). */
    private suspend fun stepOne(context: Context, input: AutoFaceInput): Unit = lock.withLock {
        runCatching {
            val st = store(context)
            if (!isOn(context)) return@runCatching
            val caps = watchCapabilities(context.appEntry().features())
            val before = st.state
            val shown = st.watch
            val rules = rules(context)
            val zone = ZoneId.systemDefault()
            val base = runCatching { io.github.excusemi.pulsesquared.conditions.LiveConditions(context, SmartAlarmRunner.live.orEmpty()).snapshot() }
                .getOrElse { io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot(java.time.LocalDateTime.now()) }
            val skip = routine(context)?.waiting.orEmpty()
            // A sleep of this night known to the phone (ThisNight, as the routines' "after waking up" reads it: segments
            // too, the night window first, no nap by day), or the wake-up alarm stopped since 05:00. Awake all night: none.
            val slept = Events.events.value.let { ev ->
                io.github.excusemi.pulsesquared.conditions.ThisNight.slept(io.github.excusemi.pulsesquared.conditions.ThisNight.phoneSleep(ev),
                    io.github.excusemi.pulsesquared.conditions.ThisNight.alarmProofs(ev),
                    runCatching { io.github.excusemi.pulsesquared.utils.NightGuard.current() }.getOrNull(), input.at, zone)
            }
            val plan = FaceRulesPlan.step(rules, before, input, zone, base, Capabilities.TIDE_FACE in caps, skip = skip, slept = slept)
            // A health read that moves the steps or brings a night: what the rules saw and what they did, so a missed switch shows in the log.
            if (input is AutoFaceInput.Values && (input.steps != before.steps || (input.sleepDate != null && input.sleepDate != before.sleepDate))) {
                AppLog.log(LogSource.App, "Automatic watch face: steps ${before.steps}->${input.steps}, night ${FaceFacts.nightWords(input.sleepDate ?: before.sleepDate, before.sleepBefore)}, this night ${io.github.excusemi.pulsesquared.conditions.ThisNight.evening(input.at, zone)} (slept $slept), " +
                    "woke ${plan.state.wokeUpAt != 0L}, worn ${FaceFacts.worn(plan.state, input.at)}, watch ${shown.face}/${shown.item}: " +
                    (plan.show?.let { "${it.face} ${it.item.orEmpty()} (${caseWhy(context, plan, rules, before.winnerRule)})" } ?: noChange(context)))
            } else if (plan.show != null) {
                AppLog.log(LogSource.App, "Automatic watch face: ${plan.show.face} ${plan.show.item.orEmpty()} (${caseWhy(context, plan, rules, before.winnerRule)})")
            }
            // Which case holds, each time that changes, with why the cases above it did not (numbered as the routine's page).
            plan.pick?.takeIf { it.index != before.winnerRule || plan.adopted || plan.show != null }?.let { p ->
                AppLog.log(LogSource.App, "Automatic watch face: " + ValueRulesEval.logText(p, ::faceName, rules).replace("rule ", "case ") +
                    if (plan.adopted) ", the face shown stays until the rules change" else "")
            }
            FaceFacts.changes(before, plan.state).takeIf { it.isNotEmpty() }?.let {
                AppLog.log(LogSource.App, "Automatic watch face: $it (${input.javaClass.simpleName.lowercase()})")
            }
            // A moment that changed nothing: said once, not at every read or tick that skips for the same reason.
            if (plan.skipped != lastSkip) {
                lastSkip = plan.skipped
                plan.skipped?.let { AppLog.log(LogSource.App, "Automatic watch face: $it") }
            }
            if (FaceFacts.toKeep(st.state, plan.state)) st.state = plan.state
            // After this step's write (it holds the lock): the nearest port, so the watch shows the one it is near.
            if (plan.reason == Reason.TIDE_IN) scope.launch { lock.withLock { sendNearestPort(context) } }
            val f = plan.show ?: return@runCatching
            if (Capabilities.CODED_SETTINGS !in caps) return@runCatching
            // The choice and its reason, for the Watch tab's Automatic row (written, pinned or waiting alike).
            val bpm = if (plan.reason == Reason.HR_HIGH || plan.reason == Reason.HR_BACK) plan.state.hr else null
            st.last = AutoFaceChoice(f, plan.reason, bpm, plan.pick?.index, plan.pick?.held?.let { io.github.excusemi.pulsesquared.conditions.RuleCodec.encode(io.github.excusemi.pulsesquared.conditions.Rule(it)) })
            if (FacePin.holds(FacePin.until.value, System.currentTimeMillis())) {
                AppLog.log(LogSource.App, "Automatic watch face: the face is pinned, ${f.face} ${f.item.orEmpty()} not written; the face for the moment comes when the pin ends")
                st.heldByPin = true
                return@runCatching
            }
            val area = areaName(context, plan, rules, before.winnerRule)
            val areaLog = areaName(context, plan, rules, before.winnerRule, forLog = true)
            write(context, f, { reasonText(it, plan.reason, bpm, areaLog) }) { reasonText(it, plan.reason, bpm, area) }
        }.onFailure { Timber.w(it, "Automatic watch face: a step failed") }
    }

    /**
     * Writes [f] where the watch shows something else; kept for later while the watch is away. Under [lock]. [why]: the
     * reason in a context's language, shown in the app's and logged in English; [logWhy] the logged one where it differs
     * (an area by its id, never the place's name).
     */
    private suspend fun write(context: Context, f: Face, logWhy: ((Context) -> String)? = null, why: (Context) -> String) {
        val reason = why(context)
        val log = english(context, logWhy ?: why) ?: (logWhy?.invoke(context) ?: reason)
        val st = store(context)
        if (SmartAlarmRunner.live.isNullOrBlank()) { st.pending = f; AppLog.log(LogSource.App, "Automatic watch face: ${f.face} ${f.item.orEmpty()} waits for the watch"); return }
        // At night too: the face (0x51) and its item are outside the sleep-hours packet, their write is allowed (logged
        // "night write allowed" by the night guard).
        // Checked before anything is sent (the face and its item alike): while pinned, nothing goes out to be refused.
        if (FacePin.holds(FacePin.until.value, System.currentTimeMillis())) {
            AppLog.log(LogSource.App, "Automatic watch face: the face is pinned, ${f.face} ${f.item.orEmpty()} not written; the face for the moment comes when the pin ends")
            st.heldByPin = true
            return
        }
        st.pending = null
        val watchKey = SmartAlarmRunner.live.orEmpty()
        // The face for the moment, also when the watch shows it already: the one of before a reset is not put back over it.
        io.github.excusemi.pulsesquared.watchreset.WatchResets.own(io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(context), listOfNotNull("watch_face", f.item?.let { "custom_slot" }))
        // The link the writes go out on: one that fails as it ends is tried on the next, even when that is up by then.
        val link = linkNow(watchKey)
        val before = notTaken.remove(watchKey)
        val catalog = context.appEntry().catalog()
        val w = st.watch
        var face = w.face
        var item = w.item
        // Through the watch content writer (provider app:autoface): only while it fills the slot (Watch tab > On the watch).
        if (face != f.face) {
            val r = content(watchKey, ContentSlot.FACE, f.face, reason, log) { SettingsCatalog.find("watch_face")?.let { catalog.writeForApp(it, f.face, actor(context), reason) } }
            if (r is ContentResult.Skipped) { AppLog.log(LogSource.App, "Automatic watch face: ${f.face} not written, ${r.detail}"); return }
            if (!r.done) {
                st.pending = f
                failed(watchKey, f, link, before)
                AppLog.log(LogSource.App, "Automatic watch face: ${f.face} not written, ${nextTry(watchKey)}")
                return
            }
            face = f.face
            if (r is ContentResult.Waiting) AppLog.log(LogSource.App, FaceFacts.waitsLine(f.face, null, r.detail) + " ($log)")
            else AppLog.log(LogSource.App, "Automatic watch face set watch_face to ${f.face} ($log)")
        }
        if (f.item != null && item != f.item) {
            // The item's slot filled by another (On the watch): said and not sent, as the face's own refusal.
            itemRefusal(watchKey)?.let { why ->
                AppLog.log(LogSource.App, "Automatic watch face: item ${f.item} not written, $why")
                st.watch = WatchFace(face, item)
                return
            }
            val r = content(watchKey, ContentSlot.CUSTOM_ITEM, f.item, reason, log) { SettingsCatalog.find("custom_slot")?.let { catalog.writeForApp(it, f.item, actor(context), reason) } }
            if (r is ContentResult.Waiting) { item = f.item; AppLog.log(LogSource.App, FaceFacts.waitsLine(f.face, "item ${f.item}", r.detail) + " ($log)") }
            else if (r.done) { item = f.item; AppLog.log(LogSource.App, "Automatic watch face set custom_slot to ${f.item} ($log)") }
            else if (r is ContentResult.Skipped) AppLog.log(LogSource.App, "Automatic watch face: item ${f.item} not written, ${r.detail}")
            else {
                // Pending as the face is; [WatchFace] below keeps the face written and the item still shown, so only the item goes again.
                st.pending = f
                failed(watchKey, f, link, before)
                AppLog.log(LogSource.App, "Automatic watch face: item ${f.item} not written, ${nextTry(watchKey)}")
            }
        }
        st.watch = WatchFace(face, item)
    }

    /** Why the Custom face's item is not ours to write on [watch] now (its slot filled by another); null: it is. */
    private fun itemRefusal(watch: String): String? =
        runCatching { LiveContent.writer.directRefusal(BuiltinContent.AUTOFACE, watch, ContentSlot.CUSTOM_ITEM) }.getOrNull()

    /** [FaceFacts.noChange] for the live watch: its face and item changes that still wait, here for a try or in the queue. */
    private fun noChange(context: Context): String = runCatching {
        val key = SmartAlarmRunner.live.orEmpty()
        store(context).pending?.let { return@runCatching FaceFacts.notTaken(faceName(it), nextTry(key)) }
        val waiting = if (key.isBlank()) emptyMap() else context.appEntry().catalog().queue.of(key)
        FaceFacts.noChange(waiting["watch_face"]?.value, waiting["custom_slot"]?.value,
            key.isNotBlank() && io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.holds(key))
    }.getOrDefault("no change")

    /** One slot's write through [LiveContent.writer] as provider app:autoface; [write] null (no such setting) fails. */
    private suspend fun content(watch: String, slot: ContentSlot, value: String, reason: String, log: String, write: suspend () -> WriteOutcome?): ContentResult =
        LiveContent.write(ContentRequest(watch, slot, BuiltinContent.AUTOFACE, NAME, value, reason, log)) { write() ?: WriteOutcome.Failed(io.github.excusemi.pulsesquared.log.StepReasons.NO_SUCH_SETTING) }

    /** The provider's name in the App log. */
    private const val NAME = "Automatic watch face"

    /** "case 2, in Zwembad": the case (as numbered on the routine's page, "otherwise" for none) and why, for the log (English). */
    private fun caseWhy(context: Context, plan: FaceDecision, rules: io.github.excusemi.pulsesquared.conditions.ValueRules<Face>, before: Int): String {
        val area = areaName(context, plan, rules, before, forLog = true)
        val bpm = plan.state.hr.takeIf { plan.reason == Reason.HR_HIGH || plan.reason == Reason.HR_BACK }
        val time = plan.pick?.value?.let { FaceRules.timeWhy(it, plan.state) }
        return listOfNotNull(caseWhyText(context, plan.pick, plan.reason, bpm, area), time).joinToString("; ")
    }

    /** [caseWhy] from its parts: the reason always in English, whatever the app's language. */
    fun caseWhyText(context: Context, pick: io.github.excusemi.pulsesquared.conditions.Pick<Face>?, reason: Reason?, bpm: Long?, area: String?): String {
        val case = pick?.let { if (it.otherwise) "otherwise" else "case ${it.index + 1}" } ?: "case ?"
        return "$case, " + (english(context) { reasonText(it, reason, bpm, area) } ?: reasonText(context, reason, bpm, area))
    }

    /** [text] made in English (the App log's language); null when the English context cannot be made. */
    private fun english(context: Context, text: (Context) -> String): String? =
        runCatching { text(io.github.excusemi.pulsesquared.i18n.AppLanguage.english(context)) }.getOrNull()

    /**
     * The place of an area reason: the one the holding case is in, or the one the case before was in; null for none. Its
     * name, or for the App log ([forLog]) its short id, never the place's name.
     */
    private fun areaName(context: Context, plan: FaceDecision, rules: io.github.excusemi.pulsesquared.conditions.ValueRules<Face>, before: Int, forLog: Boolean = false): String? {
        val conds = when (plan.reason) {
            Reason.AREA_IN -> plan.pick?.held.orEmpty()
            Reason.AREA_OUT -> rules.rules.getOrNull(before)?.rule?.all.orEmpty()
            else -> return null
        }
        val id = conds.filterIsInstance<io.github.excusemi.pulsesquared.conditions.Condition.InArea>().firstOrNull()?.id ?: return null
        if (forLog) return areaLogWord(id)
        return areaWord(context, id, runCatching { io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.of(context).all() }.getOrDefault(emptyList()))
    }

    /** A place in the App log: Home as [HOME_WORD], an area as "area <short id>" (the uploaded log carries no place's name). */
    fun areaLogWord(id: String): String =
        if (id == io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.HOME_ID) HOME_WORD else "area " + id.removePrefix("area:").take(8)

    /** A place's name for a reason; Home as [HOME_WORD]. */
    fun areaWord(context: Context, id: String, places: List<io.github.excusemi.pulsesquared.phoneevents.Place>): String? =
        if (id == io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.HOME_ID) HOME_WORD else places.firstOrNull { it.id == id }?.name

    /** Stands for Home in [reasonText]'s area: "at home" and "left home" have words of their own. */
    const val HOME_WORD = "\u0000home"

    /** The Recent reason of a change; [area]: the place of an area reason ([areaWord]). */
    fun reasonText(context: Context, r: Reason?, bpm: Long?, area: String? = null): String = context.getString(when (r) {
        Reason.AREA_IN -> return when (area) {
            null -> context.getString(R.string.autoface_reason_area_in_any)
            HOME_WORD -> context.getString(R.string.autoface_reason_home_in)
            else -> context.getString(R.string.autoface_reason_area_in, area)
        }
        Reason.AREA_OUT -> return when (area) {
            null -> context.getString(R.string.autoface_reason_area_out_any)
            HOME_WORD -> context.getString(R.string.autoface_reason_home_out)
            else -> context.getString(R.string.autoface_reason_area_out, area)
        }
        Reason.NIGHT -> R.string.autoface_reason_night
        Reason.ASLEEP -> R.string.autoface_reason_asleep
        Reason.AWAKE -> R.string.autoface_reason_awake
        Reason.LAST_NIGHT -> R.string.autoface_reason_last_night
        Reason.MORNING_OVER -> R.string.autoface_reason_morning_over
        Reason.NO_STEPS -> {
            val h24 = io.github.excusemi.pulsesquared.utils.AppClock.hour24(io.github.excusemi.pulsesquared.utils.AppClock.choice.value) { io.github.excusemi.pulsesquared.utils.AppClock.phone24(context) }
            return context.getString(R.string.autoface_reason_no_steps, io.github.excusemi.pulsesquared.i18n.ClockText.time(FaceRules.LATE_MIN / 60, FaceRules.LATE_MIN % 60, h24))
        }
        Reason.EVENING -> R.string.autoface_reason_evening
        Reason.HR_HIGH -> return context.getString(R.string.autoface_reason_hr_high, bpm ?: 0L)
        Reason.HR_BACK -> return context.getString(R.string.autoface_reason_hr_back, bpm ?: 0L)
        Reason.HR_OLD -> R.string.autoface_reason_hr_old
        Reason.HR_NOT_MEASURED -> R.string.autoface_reason_hr_not_measured
        Reason.HR_MEASURED -> R.string.autoface_reason_hr_measured
        Reason.STEP_GOAL -> R.string.autoface_reason_step_goal
        Reason.DRIVING -> R.string.autoface_reason_driving
        Reason.DRIVE_OVER -> R.string.autoface_reason_drive_over
        Reason.TIDE_IN -> R.string.autoface_reason_tide_in
        Reason.TIDE_OUT -> R.string.autoface_reason_tide_out
        Reason.PIN_ENDED -> R.string.autoface_reason_pin_ended
        Reason.TIME_OVER -> R.string.autoface_reason_time_over
        null -> R.string.autoface_title
    })

    /** The JS plugins that are on and change the face too. */
    fun conflicts(): List<String> = runCatching { JsRuntimePlugin.settingWriters(FacePin.KEYS) }.getOrDefault(emptyList())

    /** A phone event source is on (Driving, Sleep, At home and areas). */
    fun sourceOn(context: Context, s: PhoneSource): Boolean = runCatching { PhoneEventsRuntime.settings(context).state(s).on }.getOrDefault(false)

    /** The person's area names under Phone events. */
    fun areas(context: Context): List<String> = runCatching { PhonePlaces.of(context).areas().map { it.name } }.getOrDefault(emptyList())
}

/** A tick every 15 minutes (Android's shortest), only while the feature is on: the clock's moments in Doze too. */
class AutoFaceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        AutoFaceRunner.clock(applicationContext)
        return Result.success()
    }

    companion object {
        private const val NAME = "auto-watch-face"

        fun schedule(context: Context, on: Boolean) {
            runCatching {
                val wm = WorkManager.getInstance(context)
                if (!on) { wm.cancelUniqueWork(NAME); return }
                val request = PeriodicWorkRequestBuilder<AutoFaceWorker>(15, TimeUnit.MINUTES).build()
                wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
            }.onFailure { Timber.w(it, "Automatic watch face job could not be set") }
        }
    }
}
