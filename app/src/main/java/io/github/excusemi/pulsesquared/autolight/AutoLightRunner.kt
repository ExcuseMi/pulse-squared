package io.github.excusemi.pulsesquared.autolight

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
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
        val granted = listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
            .any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        if (!granted) return Place.NoPermission
        val st = store(context)
        val now = runCatching { PhoneLocation.coarse(context) }.getOrNull()?.let { (lat, lon) -> Place.At(lat, lon) }
        if (now != null && now != st.place()) st.savePlace(now)
        return now ?: st.place() ?: Place.Unknown
    }

    /** Sleep under Phone events is on. */
    fun sleepOn(context: Context): Boolean = runCatching { PhoneEventsRuntime.settings(context).state(PhoneSource.SLEEP).on }.getOrDefault(false)

    /** The app's sleep state: asleep only with Sleep on under Phone events; kept across a restart ([io.github.excusemi.pulsesquared.phoneevents.SleepKeep]). */
    fun asleep(context: Context): Boolean = sleepOn(context) && io.github.excusemi.pulsesquared.phoneevents.SleepKeep.asleepNow() == true

    /** The trusted heart rate values and the hours' steps of yesterday and today; null for a watch without them. Off the main thread. */
    private fun history(context: Context, capabilities: Set<String>): Pair<List<Pair<Long, Int>>, List<Pair<Long, Int>>>? {
        if (Capabilities.CODED_SETTINGS !in capabilities) return null
        return runCatching {
            val zone = ZoneId.systemDefault()
            val dao = HistoryDb.get(context).dao()
            val today = LocalDate.now(zone)
            val days = listOf(today.minusDays(1), today)
            val hr = days.flatMap { d -> dao.hrSlotsOf(d.toString()).filter { io.github.excusemi.pulsesquared.history.HrTrust.trusted(it.reliability) }.map { d.atStartOfDay(zone).plusMinutes(it.minute.toLong()).toInstant().toEpochMilli() to it.bpm } }
            val steps = days.flatMap { d -> dao.hoursOf(d.toString()).map { d.atStartOfDay(zone).plusHours(it.hour.toLong()).toInstant().toEpochMilli() to (it.steps ?: 0) } }
            hr to steps
        }.getOrNull()
    }

    /** Worn now, from the history ([AutoLightPlan.worn]); null without it. */
    fun worn(context: Context, capabilities: Set<String>, now: Long = System.currentTimeMillis()): Boolean? =
        history(context, capabilities)?.let { (hr, steps) -> AutoLightPlan.worn(now, hr, steps) }

    /** Taken off now, from the history ([AutoLightPlan.offWrist]); null without it. */
    fun offWrist(context: Context, capabilities: Set<String>, now: Long = System.currentTimeMillis()): Boolean? =
        history(context, capabilities)?.let { (hr, steps) -> AutoLightPlan.offWrist(now, hr, steps) }
}
