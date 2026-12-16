package io.github.excusemi.pulsesquared.conditions

import android.content.Context
import io.github.excusemi.pulsesquared.autolight.AutoLightPlan
import io.github.excusemi.pulsesquared.autolight.AutoLightRunner
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap

/**
 * The live "When" snapshot of [watch] (its weekend window is its own): free days and holiday (FreeDays, holiday
 * mode), asleep, driving, the places and Do Not Disturb from the Phone events sources, dark and worn as auto light
 * works them out (worn only for the connected watch), and the providers' facts (FactStore; stale ones unknown). Reads stores and the history: not on the main thread.
 */
class LiveConditions(private val context: Context, private val watch: String) : ConditionsSource {
    override fun snapshot(): ConditionsSnapshot {
        val app = context.applicationContext
        val nowMs = System.currentTimeMillis()
        val now = LocalDateTime.now()
        val free = runCatching {
            FreeDays(AppStores.phoneNotifications(app).weekend(watch), AppStores.holiday(app).current(now.toLocalDate()))
        }.getOrNull()
        val sources = runCatching { PhoneEventsRuntime.settings(app) }.getOrNull()
        fun on(s: PhoneSource) = sources?.let { runCatching { it.state(s).on }.getOrDefault(false) } ?: false
        val on = SourcesOn(sleep = on(PhoneSource.SLEEP), driving = on(PhoneSource.DRIVING), places = on(PhoneSource.HOME), dnd = on(PhoneSource.DND))
        val places = runCatching { PhonePlaces.of(app).all() }.getOrDefault(emptyList())
        val dark = runCatching {
            (AutoLightRunner.place(app) as? io.github.excusemi.pulsesquared.autolight.Place.At)?.let { AutoLightPlan.dark(nowMs, it.lat, it.lon, 0) }
        }.getOrNull()
        val worn = if (watch.isNotBlank() && SmartAlarmRunner.live != null && CurrentWatch.key() == watch) {
            runCatching { AutoLightRunner.worn(app, watchCapabilities(app.appEntry().features()), nowMs) }.getOrNull()
        } else null
        val events = Events.events.value
        // Woke up: the morning's end of sleep after the night's sleep (Sleep under Places and phone), kept past midnight
        // until the next night, never while asleep ([Wake.of]); unknown with Sleep off.
        val wake = if (!on.sleep) null else Wake.of(events.filter {
            (it.kind == io.github.excusemi.pulsesquared.events.EventKind.SLEEP_STOPPED || it.kind == io.github.excusemi.pulsesquared.events.EventKind.SLEEP_STARTED) &&
                it.actor.type == io.github.excusemi.pulsesquared.events.ActorType.PHONE
        }.map { (it.kind == io.github.excusemi.pulsesquared.events.EventKind.SLEEP_STARTED) to it.createdAt },
            runCatching { io.github.excusemi.pulsesquared.phoneevents.SleepKeep.asleepNow() }.getOrNull(),
            runCatching { io.github.excusemi.pulsesquared.utils.NightGuard.current() }.getOrNull(), nowMs)
        val health = runCatching {
            io.github.excusemi.pulsesquared.ui.health.H5600Session.data?.let { io.github.excusemi.pulsesquared.watchvalues.HealthVariables.values(it) }
        }.getOrNull()
        val stepGoal = health?.let { v ->
            val steps = (v["health.steps_today"] as? Number)?.toLong()
            val goal = (v["health.step_goal"] as? Number)?.toLong()
            if (steps != null && goal != null && goal > 0) steps >= goal else null
        }
        return ConditionsFacts.snapshot(now, free, on, events, places, dark, worn, Events.context.value)
            .copy(
                facts = io.github.excusemi.pulsesquared.providers.core.FactStore.app.values(nowMs),
                nowMs = nowMs,
                nightSpans = runCatching { io.github.excusemi.pulsesquared.utils.NightGuard.current() }.getOrNull(),
                nightRead = io.github.excusemi.pulsesquared.hrsensor.HrSensor.nightReadNow(app),
                wake = wake,
                nightInMs = runCatching { io.github.excusemi.pulsesquared.hrsensor.HrSensor.nightReadAt(app, watch.takeIf { it.isNotBlank() })?.at
                    ?.atZone(java.time.ZoneId.systemDefault())?.toInstant()?.toEpochMilli() }.getOrNull(),
                stepGoal = stepGoal,
                sleepLeftMin = runCatching { io.github.excusemi.pulsesquared.sleepleft.SleepLeftLive.now(app)?.minutes }.getOrNull(),
            ).let { s -> if (on.sleep) s.copy(asleep = io.github.excusemi.pulsesquared.phoneevents.SleepKeep.asleepNow()) else s }
    }

    companion object {
        /** How long a snapshot serves a JS plugin's `context()`: it reads the history for worn. */
        const val PLUGIN_CACHE_MS = 30_000L
        private val cache = ConcurrentHashMap<String, Pair<Long, ConditionsSnapshot>>()

        /** The snapshot of the watch the app shows (the connected one, else the last one). */
        fun now(context: Context): ConditionsSnapshot = LiveConditions(context, CurrentWatch.keyOrLast(context)).snapshot()

        /** `context().phone`'s conditions for a JS plugin ([ConditionsFacts.forPlugins]); [location]: it may read the places. */
        fun forPlugins(context: Context, location: Boolean): Map<String, Any?> {
            val watch = CurrentWatch.keyOrLast(context)
            val nowMs = System.currentTimeMillis()
            val s = cache[watch]?.takeIf { nowMs - it.first in 0 until PLUGIN_CACHE_MS }?.second
                ?: LiveConditions(context, watch).snapshot().also { cache[watch] = nowMs to it }
            return ConditionsFacts.forPlugins(s, runCatching { PhonePlaces.of(context).all() }.getOrDefault(emptyList()), location)
        }
    }
}
