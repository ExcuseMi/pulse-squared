package io.github.excusemi.pulsesquared.providers.builtin.health

import android.content.Context
import android.content.res.Resources
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.LiveConditions
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.providers.builtin.BuiltinMessage
import io.github.excusemi.pulsesquared.providers.builtin.BuiltinSources
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.providers.core.Provider
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.ProviderSupplier
import io.github.excusemi.pulsesquared.providers.core.Role
import io.github.excusemi.pulsesquared.providers.core.SourceKeys
import io.github.excusemi.pulsesquared.providers.core.SourceSpec
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.watch.AppStores
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** Health signals as a provider (app:health): four sources; the resting heart rate one starts off. */
class HealthSupplier(private val res: () -> Resources?) : ProviderSupplier {
    override fun providers(): List<Provider> = listOf(provider(res()))

    companion object {
        val ID = ProviderId("app:health")
        const val LOG_LABEL = "Health signals"

        fun key(kind: HealthSignalKind) = SourceKeys.of(ID, kind.id)

        private fun s(res: Resources?, id: Int, en: String) = res?.getString(id) ?: en

        fun specs(res: Resources?): List<SourceSpec> = listOf(
            SourceSpec(HealthSignalKind.RHR_HIGH.id, s(res, R.string.healthsrc_rhr, "Resting heart rate"), s(res, R.string.healthsrc_rhr_sub, "Higher than usual for you"), defaultOn = false, logName = "Resting heart rate"),
            SourceSpec(HealthSignalKind.STILL.id, s(res, R.string.healthsrc_still, "No movement"), s(res, R.string.healthsrc_still_sub, "Hardly a step for 2 hours during the day, while worn"), defaultOn = false, logName = "No movement"),
            SourceSpec(HealthSignalKind.STEP_GOAL.id, s(res, R.string.healthsrc_goal, "Step goal reached"), s(res, R.string.healthsrc_goal_sub, "Once a day, at the goal set on the watch"), defaultOn = false, logName = "Step goal reached"),
            SourceSpec(HealthSignalKind.BATTERY_LOW.id, s(res, R.string.healthsrc_battery, "Watch battery low"), s(res, R.string.healthsrc_battery_sub, "At the red line; replaces the battery notification"), defaultOn = false, logName = "Watch battery low"),
        )

        fun provider(res: Resources?) = Provider(ID, s(res, R.string.healthsrc_group, "Health signals"), setOf(Role.SOURCE), specs(res), logLabel = LOG_LABEL)
    }
}

/**
 * The app's side of the health signals: the engine ([HealthProvider]) runs after each LifeLog read and each battery
 * reading of a watch, with asleep from the app's "When" facts, and its signals go through [BuiltinSources.submit].
 */
object HealthRunner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var engine: HealthProvider? = null
    @Volatile private var supplier: HealthSupplier? = null

    /** Tests replace it. */
    @Volatile var submit: suspend (Context, String, BuiltinMessage) -> Unit = { c, key, m -> BuiltinSources.submit(c, key, m) }

    fun install(context: Context) {
        val c = context.applicationContext
        ProviderRegistry.app.register(supplier ?: HealthSupplier { io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c) }.also { supplier = it })
    }

    private fun engine(c: Context): HealthProvider = engine ?: synchronized(this) {
        engine ?: HealthProvider(
            RoomHealthDataSource(c, asleep = { w -> LiveConditions(c, w).snapshot().asleep }),
            AppStores.LocalKeyValueStore(c), ResHealthWords(c.resources), { AppLog.log(LogSource.App, it) },
            watchName = { w -> runCatching { c.appEntry().pluginHub().watchName(io.github.excusemi.pulsesquared.plugin.api.WatchId(w)) }.getOrNull()?.takeIf { it.isNotBlank() } ?: w },
        ) { key, m -> runBlocking { runCatching { submit(c, key, m) } } }.also { engine = it }
    }

    /** Runs the engine for [watch] ([why]: the read that gave new data), off the main thread. */
    fun check(context: Context, watch: String?, why: String) {
        val w = watch?.takeIf { it.isNotBlank() } ?: return
        val c = context.applicationContext
        scope.launch { runCatching { engine(c).check(w) }.onFailure { AppLog.log(LogSource.App, "Health signals (watch $w): not checked after $why (${it.javaClass.simpleName})") } }
    }

    /**
     * Whether the "Watch battery low" source is on for [watch]: then the battery's own low notification steps aside
     * (the source tells it, so not twice). [on] the source's setup on that watch.
     */
    fun batterySourceOn(context: Context, watch: String): Boolean = runCatching {
        val c = context.applicationContext
        // A watch the hub does not name (not connected): its notifications are not known, so a source never set up is off.
        val name = runCatching { c.appEntry().pluginHub().watchName(io.github.excusemi.pulsesquared.plugin.api.WatchId(watch)) }.getOrNull()
        val shows = !name.isNullOrBlank() && io.github.excusemi.pulsesquared.TabCaps.of(name).notifications
        batterySourceOn(SourceStore(AppStores.watchStore(c)), watch, shows)
    }.getOrDefault(false)

    /** The same, pure: [shows] whether the watch shows notifications (a source never set up is on only then). */
    fun batterySourceOn(store: SourceStore, watch: String, shows: Boolean): Boolean {
        val spec = HealthSupplier.specs(null).first { it.id == HealthSignalKind.BATTERY_LOW.id }
        return store.setup(HealthSupplier.key(HealthSignalKind.BATTERY_LOW), watch, spec, shows).on
    }
}
