package io.github.excusemi.pulsesquared.autolight

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime
import io.github.excusemi.pulsesquared.phoneevents.PhoneFacts
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.SettingOwner
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities
import io.github.excusemi.pulsesquared.ui.common.IWatchFeatureManager
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watchvalues.PhoneLocation
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * What auto light after dark worked out, kept for the While routines ([io.github.excusemi.pulsesquared.routines.WhileRunner])
 * and the conditions: its store per watch (the settings and rules of before, read once to make the routine "Watch
 * light"), where the phone is, the sleep state and whether the watch is worn. Its own checks are the routine's now.
 */
object AutoLightRunner {
    /** The store of the watch with key [watch]: by default the one the running code works for, else the screens' watch. */
    fun store(context: Context, watch: String = io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(context)) =
        AutoLightStore(io.github.excusemi.pulsesquared.watch.PerWatch.featureStore(context, AppStores.LocalKeyValueStore(context.applicationContext), watch))

    fun features(context: Context): IWatchFeatureManager = context.appEntry().features()

    /** Where the phone is: no permission, the place now, else the last one it gave, else unknown. */
    fun place(context: Context): Place {
        if (!io.github.excusemi.pulsesquared.services.PhonePosition.granted(context)) return Place.NoPermission
        val st = store(context)
        val now = runCatching { PhoneLocation.coarse(context) }.getOrNull()?.let { (lat, lon) -> Place.At(lat, lon) }
        if (now != null && now != st.place()) st.savePlace(now)
        return now ?: st.place() ?: Place.Unknown
    }

    /** Sleep under Phone events is on. */
    fun sleepOn(context: Context): Boolean = runCatching { PhoneEventsRuntime.settings(context).state(PhoneSource.SLEEP).on }.getOrDefault(false)

    /** The app's sleep state: asleep only with Sleep on under Phone events; kept across a restart ([io.github.excusemi.pulsesquared.phoneevents.SleepKeep]). */
    fun asleep(context: Context): Boolean = sleepOn(context) && io.github.excusemi.pulsesquared.phoneevents.SleepKeep.asleepNow() == true

    /**
     * The trusted heart rate values, the hours' steps and the times of every heart rate sample (low reliability too) of
     * yesterday and today; null for a watch without them. Off the main thread.
     */
    private fun history(context: Context, capabilities: Set<String>): Triple<List<Pair<Long, Int>>, List<Pair<Long, Int>>, List<Long>>? {
        if (Capabilities.CODED_SETTINGS !in capabilities) return null
        return runCatching {
            val zone = ZoneId.systemDefault()
            val dao = HistoryDb.get(context).dao()
            val today = LocalDate.now(zone)
            val days = listOf(today.minusDays(1), today)
            val slots = days.flatMap { d -> dao.hrSlotsOf(d.toString()).filter { it.bpm > 0 }.map { Triple(d.atStartOfDay(zone).plusMinutes(it.minute.toLong()).toInstant().toEpochMilli(), it.bpm, it.reliability) } }
            val hr = slots.filter { io.github.excusemi.pulsesquared.history.HrTrust.trusted(it.third) }.map { it.first to it.second }
            val steps = days.flatMap { d -> dao.hoursOf(d.toString()).map { d.atStartOfDay(zone).plusHours(it.hour.toLong()).toInstant().toEpochMilli() to (it.steps ?: 0) } }
            Triple(hr, steps, slots.map { it.first })
        }.getOrNull()
    }

    /** When the watch is set to measure the heart rate, from its kept settings. */
    private fun measuring(context: Context) =
        HrMeasuring.of(io.github.excusemi.pulsesquared.events.Events.context.value, io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(context))

    /**
     * Worn now: the shared judgement ([Worn]) kept from the health reads, as the face reads it. Before the first read
     * kept, the face's kept times, else the history ([AutoLightPlan.worn]). Null for a watch without the history.
     */
    fun worn(context: Context, capabilities: Set<String>, now: Long = System.currentTimeMillis()): Boolean? {
        if (Capabilities.CODED_SETTINGS !in capabilities) return null
        wornMarks(context)?.let { return Worn.worn(it, now) }
        return history(context, capabilities)?.let { (hr, steps, anyHr) -> AutoLightPlan.worn(now, hr, steps, anyHr, measuring(context)) }
    }

    private const val WORN_KEY = "worn.marks"
    private val gson = com.google.gson.Gson()
    private val wornLock = Any()

    /** The kept worn marks: from the health reads, else seeded from the face's kept times; null when neither has any. */
    fun wornMarks(context: Context): WornMarks? {
        val kv = AppStores.LocalKeyValueStore(context.applicationContext)
        kv.get(WORN_KEY)?.let { j -> runCatching { gson.fromJson(j, WornMarks::class.java) }.getOrNull()?.let { return it } }
        val face = runCatching { io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.store(context).state }.getOrNull() ?: return null
        if (face.wornAt == 0L && face.offAt == 0L) return null
        return WornMarks(face.wornAt, face.offAt, face.steps, face.hr, "kept by the face")
    }

    /**
     * A health read at [now] with [steps] and [hr]: the shared worn marks after it, kept. A change of worn is logged
     * once, with its reason.
     */
    fun wornRead(context: Context, capabilities: Set<String>, now: Long, steps: Long?, hr: Long?): WornMarks? {
        if (Capabilities.CODED_SETTINGS !in capabilities) return null
        val (rates, hours, anyHr) = history(context, capabilities) ?: return keepWorn(context, now) { Worn.read(it, now, steps, hr, false, 0L) }
        val measuring = measuring(context)
        val off = AutoLightPlan.offWrist(now, rates, hours, anyHr, measuring)
        val hrAt = AutoLightPlan.lastHeartRate(now, rates, hours, anyHr, measuring) ?: 0L
        return keepWorn(context, now) { Worn.read(it, now, steps, hr, off, hrAt, AutoLightPlan.stopTells(now, rates, measuring, it.offAt)) }
    }

    /** A trusted heart rate at [hrAt] seen outside a health read (asleep or awake): worn then. */
    fun wornHeartRate(context: Context, hrAt: Long, now: Long = System.currentTimeMillis()) {
        if (hrAt > 0) keepWorn(context, now) { Worn.heartRate(it, hrAt) }
    }

    private fun keepWorn(context: Context, now: Long, change: (WornMarks) -> WornMarks): WornMarks = synchronized(wornLock) {
        val before = wornMarks(context) ?: WornMarks()
        val after = change(before)
        if (after != before) AppStores.LocalKeyValueStore(context.applicationContext).put(WORN_KEY, gson.toJson(after))
        val was = Worn.worn(before, now)
        val isWorn = Worn.worn(after, now)
        if (was != isWorn) AppLog.log(LogSource.App, "Worn: $was to $isWorn (${Worn.describe(after, now)})")
        after
    }

    /** The newest trusted heart rate of the last 2 hours, from the history ([AutoLightPlan.lastHeartRate]); 0 without one. */
    fun lastHeartRate(context: Context, capabilities: Set<String>, now: Long = System.currentTimeMillis()): Long =
        history(context, capabilities)?.let { (hr, steps, anyHr) -> AutoLightPlan.lastHeartRate(now, hr, steps, anyHr, measuring(context)) } ?: 0L

    /** Taken off now, from the history ([AutoLightPlan.offWrist]); null without it. */
    fun offWrist(context: Context, capabilities: Set<String>, now: Long = System.currentTimeMillis()): Boolean? =
        history(context, capabilities)?.let { (hr, steps, anyHr) -> AutoLightPlan.offWrist(now, hr, steps, anyHr, measuring(context)) }
}
