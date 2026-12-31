package io.github.excusemi.pulsesquared.battery

import android.content.Context
import io.github.excusemi.pulsesquared.events.ContextState
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.StateNames
import io.github.excusemi.pulsesquared.history.HistoryDao
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.notifications.AlertWay
import io.github.excusemi.pulsesquared.plugin.api.ContextNames
import io.github.excusemi.pulsesquared.plugin.api.ContextScope
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchvalues.ModelCaps
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * What each day asked of a watch ([DayUseRecorder]), for its Battery page: from the app's own sends and links and the
 * settings it holds ([Events.context]). No watch read, no wake-up and no timer of its own.
 */
object WatchUse {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var listener: Job? = null
    @Volatile private var store: WatchStore? = null
    @Volatile private var recorder: DayUseRecorder? = null

    internal fun of(context: Context): DayUseRecorder = recorder ?: synchronized(this) {
        recorder ?: AppStores.watchStore(context.applicationContext).let { s -> store = s; DayUseRecorder(DayUseStore(s)).also { recorder = it } }
    }

    /** At the app's start. One listener, as [WatchBattery.install]. */
    fun install(context: Context) {
        val app = context.applicationContext
        listener?.cancel()
        recorder = null
        of(app)
        listener = scope.launch {
            Events.live.collect { e -> runCatching { onEvent(app, e) }.onFailure { Timber.w(it, "Battery use: an event was not followed") } }
        }
    }

    internal fun onEvent(context: Context, e: Event) {
        val watch = e.watch ?: return
        when (e.kind) {
            EventKind.WATCH_CONNECTION_CHANGED -> of(context).link(watch, e.fields[EventText.CONNECTED]?.value == true, e.createdAt)
            EventKind.WATCH_SETTING_CHANGED -> if (e.fields.keys.any { it in KEYS })
                // As they were at this event: a later change can be in the context already when the listener gets here.
                of(context).settings(watch, settings(Events.contextAt(e.contextVersion) ?: Events.context.value, watch), e.createdAt, wrote = e.fields[EventText.CHANGE]?.value == EventText.Change.WRITE.name)
            else -> Unit
        }
    }

    private val KEYS = setOf(HrSensor.KEY, AUTO_LIGHT, LIGHT_DURATION)
    private const val AUTO_LIGHT = "auto_light"
    private const val LIGHT_DURATION = "light_duration"

    /** The settings of [watch] as [state] keeps them (what was read or written last). */
    internal fun settings(state: ContextState, watch: String): UseSettings {
        fun value(id: String): String? = state.entries[StateNames.key(ContextScope.WATCH, watch, ContextNames.setting(id))]?.field?.value?.toString()?.lowercase()
        return UseSettings(value(HrSensor.KEY)?.let { it == HrSensor.ALWAYS }, value(AUTO_LIGHT)?.let { it == "true" || it == "on" }, value(LIGHT_DURATION)?.let { it == "long" })
    }

    /** The data of the removed watch [watch] is deleted: its counts in memory go too, or they come back when it is paired again. */
    fun forget(watch: String) { recorder?.forget(watch) }

    /**
     * A text with an alert reached the watch at [address]: one buzz. A silent one (the list sent again on a new link) is
     * none, and neither is one on a watch without vibration: it beeps ([AlertWay]).
     */
    fun buzzed(address: String?) {
        val watch = address?.takeIf { it.isNotBlank() }?.let { runCatching { WatchIds.of(it) }.getOrNull() } ?: return
        if (store?.let { AlertWay.of(ModelCaps.of(it, watch)) } == AlertWay.BEEP) return
        recorder?.buzz(watch, System.currentTimeMillis())
    }

    /** A battery reading of [watch] was kept at [atMs]: the watch is there, so its settings are as the app holds them. */
    fun onBattery(context: Context, watch: String, atMs: Long) {
        runCatching { of(context).run { settings(watch, settings(Events.context.value, watch), atMs); save(watch, atMs) } }
            .onFailure { Timber.w(it, "Battery use: not kept") }
    }

    /** The days of [watch]; those from before the recording worked out from its history once a day. Off the main thread. */
    fun days(context: Context, watch: String, battery: List<BatteryDay>, nowMs: Long = System.currentTimeMillis()): DayUse {
        if (watch.isBlank()) return DayUse()
        return runCatching {
            val r = of(context)
            r.estimate(watch, battery.map { LocalDate.parse(it.date) }, nowMs) { always(HistoryDb.forWatch(context, watch).dao(), it, ZoneId.systemDefault()) }
            r.days(watch, nowMs)
        }.onFailure { Timber.w(it, "Battery use: not read") }.getOrDefault(DayUse())
    }

    /** The workouts of [watch] by day. Off the main thread. */
    fun workouts(context: Context, watch: String, fromMs: Long, zone: ZoneId = ZoneId.systemDefault()): Map<LocalDate, WorkoutUse> =
        if (watch.isBlank()) emptyMap() else runCatching { WorkoutUse.byDay(HistoryDb.forWatch(context, watch).dao().workoutsFrom(fromMs), zone) }.getOrDefault(emptyMap())

    /** [HrDayEstimate] of [dates] (sorted) from the stored history; a day that says nothing is left out. */
    internal fun always(dao: HistoryDao, dates: List<LocalDate>, zone: ZoneId): Map<LocalDate, Boolean> {
        val from = dates.first()
        val to = dates.last()
        val slots = dao.hrSlotsPerHour(from.toString(), to.toString()).groupBy { it.date }
        val steps = dao.hoursBetween(from.toString(), to.toString()).groupBy { it.date }
        fun local(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime()
        val busy = dao.nightsFrom(from.minusDays(1).toString()).mapNotNull { n ->
            runCatching { BusySpan(LocalDateTime.parse(n.fellAsleep), LocalDateTime.parse(n.wokeUp)) }.getOrNull()
        } + dao.workoutsFrom(from.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()).map { w ->
            BusySpan(local(w.startMs), local(w.endMs ?: (w.startMs + (w.totalSec ?: 0) * 1000L)))
        }
        return dates.mapNotNull { d ->
            val key = d.toString()
            HrDayEstimate.of(slots[key].orEmpty().associate { it.hour to it.slots }, steps[key].orEmpty().associate { it.hour to (it.steps ?: 0) },
                busy.flatMapTo(HashSet()) { it.hoursOn(d) })?.let { d to it }
        }.toMap()
    }
}
