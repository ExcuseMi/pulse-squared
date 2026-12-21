package io.github.excusemi.pulsesquared.zones

import android.content.Context
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import io.github.excusemi.pulsesquared.wakeup.WatchWakeUpBuzz
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.ZoneId
import org.avmedia.gshockapi.ble.StandardHeartRate
import org.avmedia.gshockapi.driver.Drivers
import org.avmedia.gshockapi.driver.Keys
import org.avmedia.gshockapi.driver.WatchEvent
import org.avmedia.gshockapi.io.WatchDataTap
import timber.log.Timber
import org.avmedia.gshockapi.model.HeartRateSlot

/** A workout followed live: what it is, its zones and target, the last beat and the time in each zone so far. */
data class LiveZoneState(
    val activity: Int,
    val startedAt: Long,
    val zones: Zones,
    val target: Int?,
    val bpm: Int? = null,
    val zone: Int? = null,
    val time: ZoneTime = ZoneTime.EMPTY,
    val lastAlert: ZoneAlert? = null,
)

/**
 * A workout started from the app (the watch does not say live that one runs): the watch's live heart rate is streamed
 * only from [start] to [stop], the time in each zone counted, and with a target zone the watch buzzes when the heart
 * rate has been out of it for more than 20 s, at most once a minute: two buzzes too high, one too low. It ends by
 * itself when the watch hands over a workout that started after it, or after [MAX_MS]. The stream and the alerts need a
 * watch with a live heart rate ([ZoneStore.liveHeartRate]); without one the history is read every minute
 * ([WorkoutReads]) and its slots count the time in zone.
 */
object LiveZones {
    const val MAX_MS = 6 * 3_600_000L
    /** A workout from the watch that started up to this long before the app's start ends it (started on the watch first). */
    const val EARLIER_MS = 15 * 60_000L
    const val HIGH_BUZZES = 2
    const val LOW_BUZZES = 1
    /** The length of one slot of the watch's heart rate history. */
    const val SLOT_MS = 2 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow<LiveZoneState?>(null)
    val state: StateFlow<LiveZoneState?> = _state

    private var clock: ZoneClock? = null
    private var alerts: ZoneAlerts? = null
    private var timeout: Job? = null
    private val lock = Any()

    /** Set once at app start: remembers whether the connected watch has a live heart rate. */
    fun install(context: Context) {
        val app = context.applicationContext
        StandardHeartRate.onPresence = { present -> ZoneStore(app).liveHeartRate = present }
        io.github.excusemi.pulsesquared.history.RestHrSources.install(app)
        // Every read of the watch's profile (0x4F's highest heart rate, the birth date) is kept, whichever screen asked.
        scope.launch {
            runCatching {
                // Every watch's driver events, each from the moment its link opens.
                io.github.excusemi.pulsesquared.data.repository.Watches.events().collect { (w, e) ->
                    // Whether that watch's profile resting heart rate is set by hand: its day values follow it ([io.github.excusemi.pulsesquared.history.RestHr]).
                    restProfileOf(w.key, e)?.let { (watch, byHand, rest) -> io.github.excusemi.pulsesquared.history.RestHrSources.profileRead(app, watch, byHand, rest) }
                    val p = profileOf(e) ?: return@collect
                    ZoneStore(app).mergeProfile(p.first, p.second, p.third)
                }
            }.onFailure { Timber.w(it, "Zones: profile reads not followed") }
        }
    }

    /**
     * The watch id ([io.github.excusemi.pulsesquared.watch.WatchIds], from the read's own address, else its link [link]),
     * the "set by the user" flag and the number of the resting heart rate a 0x4F setting read event carries; null for any
     * other event.
     */
    fun restProfileOf(link: String, e: WatchEvent): Triple<String, Boolean, Int>? {
        val read = (e as? WatchEvent.Data)?.takeIf { it.kind == Keys.WATCH_DATA }?.value as? WatchDataTap.Read ?: return null
        if (read.kind != "setting") return null
        val (byHand, rest) = io.github.excusemi.pulsesquared.history.RestHr.profileOf(read.raw) ?: return null
        val watch = io.github.excusemi.pulsesquared.watch.WatchIds.of(read.watch.ifBlank { link }).ifBlank { return null }
        return Triple(watch, byHand, rest)
    }

    /** The profile values a setting read event carries ([ZoneStore.profileOf]); null for any other event. Pure. */
    fun profileOf(e: WatchEvent): Triple<java.time.LocalDate?, Int?, Int?>? {
        val read = (e as? WatchEvent.Data)?.takeIf { it.kind == Keys.WATCH_DATA }?.value as? WatchDataTap.Read ?: return null
        return if (read.kind == "setting") ZoneStore.profileOf(read.raw) else null
    }

    /** [watch]: the watch whose history and profile the zones are made from. */
    fun start(context: Context, activity: Int, watch: String) {
        val app = context.applicationContext
        if (_state.value != null) return
        scope.launch {
            val store = ZoneStore(app)
            val zones = store.zones(app, watch) ?: return@launch
            val target = store.settings.targets[activity]
            val now = System.currentTimeMillis()
            synchronized(lock) {
                if (_state.value != null) return@launch
                clock = ZoneClock(zones)
                alerts = target?.let { ZoneAlerts(zones, it) }
                _state.value = LiveZoneState(activity, now, zones, target)
            }
            StandardHeartRate.sink = { bpm, at -> onBeat(app, bpm, at) }
            val on = StandardHeartRate.stream(true)
            // No live heart rate: the history is read every minute instead and its slots count ([onHeartRateSlots]).
            val history = WorkoutReads.needed(store.liveHeartRate)
            AppLog.log(LogSource.Workouts, (if (history) "Zones: workout started, heart rate from the watch history" else "Zones: live heart rate on for a workout") +
                (target?.let { ", target zone $it" } ?: "") + if (on || history) "" else " (the watch is not connected now: on when it is)")
            if (history && _state.value != null) WorkoutReads.active = true
            timeout = scope.launch { delay(MAX_MS); stop("after ${MAX_MS / 3_600_000} hours") }
        }
    }

    fun stop(reason: String = "stopped in the app") {
        val was = synchronized(lock) {
            val s = _state.value ?: return
            _state.value = null
            clock = null
            alerts = null
            s
        }
        timeout?.cancel()
        WorkoutReads.active = false
        StandardHeartRate.sink = null
        scope.launch { StandardHeartRate.stream(false) }
        val t = was.time
        AppLog.log(LogSource.Workouts, "Zones: live heart rate off ($reason); in zone 1 to 5: " + (1..HeartZones.COUNT).joinToString(", ") { "${t.of(it) / 60} min" })
    }

    /** A workout from the watch was stored: one that started after (or shortly before) the app's start ends it. */
    fun onWorkoutStored(startMs: Long) {
        val s = _state.value ?: return
        if (startMs >= s.startedAt - EARLIER_MS) stop("the watch handed over the workout")
    }

    /**
     * New slots of the watch's heart rate history (each read brings the ones since the last): during a workout they
     * count in their zones from its start on and show as the latest heart rate. No target zone alert: a slot is up to a
     * few minutes old by the time it is read.
     */
    fun onHeartRateSlots(all: List<HeartRateSlot>, zone: ZoneId = ZoneId.systemDefault()) {
        // Only values the watch trusts count in a zone ([io.github.excusemi.pulsesquared.history.HrTrust]).
        val slots = all.filter { io.github.excusemi.pulsesquared.history.HrTrust.trusted(it.reliability) }
        if (slots.isEmpty()) return
        synchronized(lock) {
            val s = _state.value ?: return
            val c = clock ?: return
            var counted = false
            for (slot in slots.sortedBy { it.time }) {
                if (c.slot(slot.bpm, slot.time.atZone(zone).toInstant().toEpochMilli(), SLOT_MS, s.startedAt)) counted = true
            }
            if (!counted) return
            // The latest heart rate, the same value Today shows.
            val now = io.github.excusemi.pulsesquared.hrnow.HeartRateNow.latest(slots, null, zone) ?: return
            _state.value = s.copy(bpm = now.bpm, zone = s.zones.of(now.bpm), time = c.time())
        }
    }

    private fun onBeat(context: Context, bpm: Int, at: Long) {
        val alert = synchronized(lock) {
            val s = _state.value ?: return
            val c = clock ?: return
            c.beat(bpm, at)
            val a = alerts?.beat(bpm, at)
            _state.value = s.copy(bpm = bpm, zone = s.zones.of(bpm), time = c.time(), lastAlert = a ?: s.lastAlert)
            a
        } ?: return
        scope.launch { buzz(context, alert, bpm) }
    }

    private suspend fun buzz(context: Context, alert: ZoneAlert, bpm: Int) {
        val s = _state.value ?: return
        val hub = WakeUpRuntime.hub(context) ?: return
        val title = context.getString(R.string.zones_alert_title)
        val text = context.getString(
            if (alert == ZoneAlert.TOO_HIGH) R.string.zones_alert_high else R.string.zones_alert_low,
            bpm, s.zones.of(bpm), s.target ?: 0,
        )
        AppLog.log(LogSource.Workouts, alert.logLine(bpm, s.zones.of(bpm), s.target ?: 0))
        // Shown on the watch as a notification: held while notifications to the watch are paused.
        if (io.github.excusemi.pulsesquared.notifications.NotificationPause.held("zone alert")) return
        WatchWakeUpBuzz.using(hub, title, text, io.github.excusemi.pulsesquared.plugins.PluginHub.ZONE_ALERT_BUZZ).times(if (alert == ZoneAlert.TOO_HIGH) HIGH_BUZZES else LOW_BUZZES)
    }
}
