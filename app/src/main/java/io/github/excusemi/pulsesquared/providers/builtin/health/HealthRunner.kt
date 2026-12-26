package io.github.excusemi.pulsesquared.providers.builtin.health

import android.content.Context
import android.content.res.Resources
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.LiveConditions
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.plugins.PluginEventFeed
import io.github.excusemi.pulsesquared.providers.core.FactUse
import io.github.excusemi.pulsesquared.providers.core.Provider
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.ProviderSupplier
import io.github.excusemi.pulsesquared.providers.core.Role
import io.github.excusemi.pulsesquared.providers.core.SourceKeys
import io.github.excusemi.pulsesquared.providers.core.TriggerSpec
import io.github.excusemi.pulsesquared.providers.core.LiveTriggers
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import io.github.excusemi.pulsesquared.routines.WhileRunner
import io.github.excusemi.pulsesquared.watch.AppStores
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch

/** Health signals as a provider (app:health): four triggers for routines; nothing is sent without one. */
class HealthSupplier(private val res: () -> Resources?) : ProviderSupplier {
    override fun providers(): List<Provider> = listOf(provider(res()))

    companion object {
        val ID = ProviderId("app:health")
        const val LOG_LABEL = "Health signals"

        fun key(kind: HealthSignalKind) = SourceKeys.of(ID, kind.id)

        private fun s(res: Resources?, id: Int, en: String) = res?.getString(id) ?: en

        fun triggers(res: Resources?): List<TriggerSpec> = listOf(
            TriggerSpec(HealthSignalKind.RHR_HIGH.id, s(res, R.string.healthsrc_rhr, "Resting heart rate higher than usual"), s(res, R.string.healthsrc_rhr_sub, "Once a day at most, not again within 3 days"),
                listOf(HealthTriggers.BPM, HealthTriggers.USUAL)),
            TriggerSpec(HealthSignalKind.STILL.id, s(res, R.string.healthsrc_still, "No movement for 2 hours"), s(res, R.string.healthsrc_still_sub, "Hardly a step for 2 hours during the day, while worn and awake"),
                listOf(HealthTriggers.FROM, HealthTriggers.TO, HealthTriggers.STEPS)),
            TriggerSpec(HealthSignalKind.STEP_GOAL.id, s(res, R.string.healthsrc_goal, "Step goal reached"), s(res, R.string.healthsrc_goal_sub, "Once a day, at the goal set on the watch"),
                listOf(HealthTriggers.STEPS, HealthTriggers.GOAL)),
            TriggerSpec(HealthSignalKind.BATTERY_LOW.id, s(res, R.string.healthsrc_battery, "Watch battery low"), s(res, R.string.healthsrc_battery_sub, "At the red line of the watch, once per discharge"),
                listOf(HealthTriggers.PERCENT)),
        )

        fun provider(res: Resources?) = Provider(ID, s(res, R.string.healthsrc_group, "Health signals"), setOf(Role.TRIGGER), logLabel = LOG_LABEL, triggers = triggers(res))
    }
}

/**
 * The app's side of the health signals: the engine ([HealthProvider]) runs after each LifeLog read and each battery
 * reading of a watch, with asleep from the app's "When" facts, and its signals fire the provider's triggers. Only while
 * something uses them ([wanted]): each check reads the whole history.
 */
object HealthRunner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var engine: HealthProvider? = null
    @Volatile private var supplier: HealthSupplier? = null

    /** Tests replace it. */
    @Volatile var fire: (String, String, Map<String, String>) -> Unit = { id, watch, fields ->
        LiveTriggers.fire(SourceKeys.of(HealthSupplier.ID, id), watch, fields, io.github.excusemi.pulsesquared.events.Actor.app(HealthSupplier.LOG_LABEL), HealthSupplier.LOG_LABEL)
    }

    fun install(context: Context) {
        val c = context.applicationContext
        ProviderRegistry.app.register(supplier ?: HealthSupplier { io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c) }.also { supplier = it })
        FactUse.listen { scope.launch { runCatching { follow(it) } } }
        // What the plugins follow is known once they started.
        scope.launch { runCatching { c.appEntry().pluginHub().ready.await(); follow(c) } }
    }

    /** A routine that is on starts on a health signal, or a plugin follows the triggers (Home Assistant). */
    fun wanted(c: Context): Boolean =
        runCatching { RoutineStore.of(c).all.value.any { it.on && it.trigger.key.startsWith("${HealthSupplier.ID}/") } }.getOrDefault(false) ||
            PluginEventFeed.wanted(c, EventKind.TRIGGER_FIRED)

    /** Kept while the signals are followed; beside their states, so it stays on this phone as they do. */
    private const val FOLLOWED = HealthProvider.KEY + "followed"

    /**
     * Whether the signals are followed now. From the moment something uses them: first one silent look at every watch
     * (and [watch]), so that a goal reached hours ago is not announced; from then on each new one is.
     */
    @Synchronized
    private fun follow(c: Context, watch: String? = null): Boolean {
        val kv = AppStores.LocalKeyValueStore(c)
        val followed = kv.get(FOLLOWED) != null
        if (!wanted(c)) {
            // Before the plugins started, one may still ask for them.
            if (followed && runCatching { c.appEntry().pluginHub().ready.isCompleted }.getOrDefault(true)) kv.delete(FOLLOWED)
            return false
        }
        if (!followed) {
            (WhileRunner.watches(c) + listOfNotNull(watch)).distinct().forEach { engine(c).check(it, silent = true) }
            kv.put(FOLLOWED, "1")
            AppLog.log(LogSource.App, "Health signals: followed from now on; what was so before is not told")
        }
        return true
    }

    /** Tests: nothing runs any more; a new engine for the next app. */
    internal fun resetForTest() { scope.coroutineContext.cancelChildren(); engine = null }

    private fun engine(c: Context): HealthProvider = engine ?: synchronized(this) {
        engine ?: HealthProvider(
            RoomHealthDataSource(c, asleep = { w -> LiveConditions(c, w).snapshot().asleep }, upSince = { w -> upSince(c, w) }, nightHeld = { w -> nightHeld(c, w) }),
            AppStores.LocalKeyValueStore(c), RawHealthWords,
            { AppLog.log(LogSource.App, it) },
            watchName = { w -> runCatching { c.appEntry().pluginHub().watchName(io.github.excusemi.pulsesquared.plugin.api.WatchId(w)) }.getOrNull()?.takeIf { it.isNotBlank() } ?: w },
        ) { id, watch, fields -> runCatching { fire(id, watch, fields) } }.also { engine = it }
    }

    /**
     * When the person was last up: the latest of the watch's night read (its end), the wake-up's awake time and the
     * phone's last end of sleep (also after a nap); null when none is known.
     */
    private fun upSince(c: Context, watch: String): Long? = listOfNotNull(
        runCatching { io.github.excusemi.pulsesquared.hrsensor.HrSensor.nightReadAt(c, watch)?.ended?.atZone(java.time.ZoneId.systemDefault())?.toInstant()?.toEpochMilli() }.getOrNull(),
        runCatching { io.github.excusemi.pulsesquared.wakeup.WakeUpStore(c).history().mapNotNull { it.up?.toEpochMilli() }.maxOrNull() }.getOrNull(),
        runCatching { io.github.excusemi.pulsesquared.utils.QuietNight.wokeAt() }.getOrNull(),
        runCatching { io.github.excusemi.pulsesquared.phoneevents.SleepKeep.saved()?.takeIf { !it.asleep }?.at }.getOrNull(),
    ).maxOrNull()

    /** Why the night is not over yet: the quiet night is on, or the night is not read yet after waking; null: over. */
    private fun nightHeld(c: Context, watch: String): String? = when {
        runCatching { io.github.excusemi.pulsesquared.utils.NightGuard.holdsNow(watch) != null }.getOrDefault(false) -> "the quiet night"
        runCatching { io.github.excusemi.pulsesquared.hrsensor.HrSensor.nightReadNow(c) }.getOrNull() == false -> "the night not read yet"
        else -> null
    }

    /** Runs the engine for [watch] ([why]: the read that gave new data) while something uses it, off the main thread. */
    fun check(context: Context, watch: String?, why: String) {
        val w = watch?.takeIf { it.isNotBlank() } ?: return
        val c = context.applicationContext
        scope.launch { runCatching { if (follow(c, w)) engine(c).check(w) }.onFailure { AppLog.log(LogSource.App, "Health signals (watch $w): not checked after $why (${it.javaClass.simpleName})") } }
    }
}

/** The fields the health triggers carry. */
object HealthTriggers {
    const val BPM = "bpm"
    const val USUAL = "usual"
    const val FROM = "from"
    const val TO = "to"
    const val STEPS = "steps"
    const val GOAL = "goal"
    const val PERCENT = "percent"
}
