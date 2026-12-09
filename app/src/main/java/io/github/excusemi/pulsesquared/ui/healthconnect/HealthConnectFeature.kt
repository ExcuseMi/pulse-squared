package io.github.excusemi.pulsesquared.ui.healthconnect

import android.content.Context
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.plugin.healthconnect.HealthConnectPlugin
import io.github.excusemi.pulsesquared.plugin.healthconnect.HealthConnectSink
import io.github.excusemi.pulsesquared.plugin.healthconnect.HealthWriter
import io.github.excusemi.pulsesquared.plugin.healthconnect.RecordPlanner
import io.github.excusemi.pulsesquared.plugin.healthconnect.RecordType
import io.github.excusemi.pulsesquared.plugin.healthconnect.SinkStatus
import io.github.excusemi.pulsesquared.plugin.healthconnect.WriteLedger
import io.github.excusemi.pulsesquared.plugins.HistoryRecords
import io.github.excusemi.pulsesquared.plugins.NamespacedStorage
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.plugins.PluginNamespaces
import io.github.excusemi.pulsesquared.plugins.PluginState
import java.time.LocalDate
import java.time.LocalDateTime
import io.github.excusemi.pulsesquared.i18n.DateText
import java.util.Locale

/**
 * Health Connect as a feature of the app (Settings, the first run, Sleep and Workouts). Its code stays the bundled
 * plugin's (plugins/healthconnect): this only reads the plugin's switch, permissions, store and write ledger.
 */
object HealthConnectFeature {
    const val ID = HealthConnectPlugin.ID

    /** What the status line names, in this order; several record types are one kind ("heart rate": also resting). */
    enum class Kind { STEPS, SLEEP, HEART_RATE, BLOOD_OXYGEN, WORKOUTS, FOOD }

    sealed interface State {
        data object Off : State
        /** On: the [kinds] sent so far and the last write ([lastWrite] null: nothing sent yet). */
        data class On(val kinds: List<Kind>, val lastWrite: LocalDateTime?) : State
        /**
         * On without the write permissions; [removed]: it wrote before, so they were taken back. [stillNeeded] > 0: only
         * that many are missing (the others are given and it writes with them, such as without the route permission).
         */
        data class NoPermission(val removed: Boolean, val stillNeeded: Int = 0) : State
        /** Health Connect is not on the phone, or [update]: it needs a newer version. */
        data class Unavailable(val update: Boolean) : State
    }

    /** The state of the feature. Pure. [lastWrite]: the plugin's ISO local time, or null. */
    fun state(sink: SinkStatus, on: Boolean, missing: Boolean, counts: Map<RecordType, Long>, lastWrite: String?, missingCount: Int = 0): State {
        val at = lastWrite?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
        val some = missingCount in 1 until HealthConnectPlugin.ACCESS.androidPermissions.size
        return when {
            sink != SinkStatus.AVAILABLE -> State.Unavailable(update = sink == SinkStatus.UPDATE_REQUIRED)
            !on -> State.Off
            missing -> State.NoPermission(removed = at != null, stillNeeded = if (some) missingCount else 0)
            else -> State.On(kinds(counts.filterValues { it > 0 }.keys), at)
        }
    }

    fun kinds(types: Set<RecordType>): List<Kind> = types.map {
        when (it) {
            RecordType.STEPS -> Kind.STEPS
            RecordType.SLEEP, RecordType.RESPIRATORY_RATE -> Kind.SLEEP
            RecordType.HEART_RATE, RecordType.RESTING_HEART_RATE -> Kind.HEART_RATE
            RecordType.OXYGEN_SATURATION -> Kind.BLOOD_OXYGEN
            RecordType.EXERCISE, RecordType.TOTAL_CALORIES, RecordType.DISTANCE -> Kind.WORKOUTS
            RecordType.NUTRITION -> Kind.FOOD
        }
    }.distinct().sorted()

    /** "14:20" today, else "28 Nov 14:20". Pure. */
    fun sentAt(at: LocalDateTime, today: LocalDate, hour24: Boolean, locale: Locale = Locale.getDefault()): String {
        val time = ClockText.time(at.hour, at.minute, hour24, locale)
        return if (at.toLocalDate() == today) time else at.format(DateText.pattern(locale, DateText.DAY_MONTH)) + " " + time
    }

    /** The ledger key of the night of [date] ("2026-11-28"); null for a date that is none. */
    fun nightKey(date: String): String? = runCatching { RecordPlanner.nightKey(LocalDate.parse(date)) }.getOrNull()

    /** The ledger key of a stored workout: the id the plugin got for it ([HistoryRecords.workout]). */
    fun workoutKey(row: WorkoutRow): String = RecordPlanner.workoutKey(HistoryRecords.workout(row).id)

    /** True when the plugin is [on] and some watch's ledger ([WriteLedger]) has [ledgerKey], from the app store's [storeKeys]. Pure. */
    fun sent(on: Boolean, storeKeys: Set<String>, ledgerKey: String?): Boolean {
        if (!on || ledgerKey == null) return false
        val key = PluginNamespaces.perWatchPrefixOf(ID) + WriteLedger.storageKey(ledgerKey) + "@"
        return storeKeys.any { it.startsWith(key) }
    }

    // --- The app's side (Android) ---

    /** Whether Health Connect can be used on this phone now. */
    fun sinkStatus(context: Context): SinkStatus = runCatching { HealthConnectSink(context).status() }.getOrDefault(SinkStatus.NOT_INSTALLED)

    /** Health Connect's state for a permission request ("available", "not_installed", "update_required"); only available can ask. */
    fun askStatus(context: Context): io.github.excusemi.pulsesquared.plugins.AskStatus {
        val st = sinkStatus(context)
        return io.github.excusemi.pulsesquared.plugins.AskStatus(st.name.lowercase(), st == SinkStatus.AVAILABLE)
    }

    /** Health Connect's screens where the person allows this app by hand, best first ([HealthConnectSink.manageIntents]). */
    fun manageIntents(context: Context): List<Pair<String, android.content.Intent>> = HealthConnectSink.manageIntents(context)

    /** Switched on: running, or paused until Health Connect is back. */
    fun isOn(states: Map<String, PluginState>, paused: Set<String>): Boolean = states[ID] == PluginState.Active || ID in paused

    fun isOn(hub: PluginHub): Boolean = isOn(hub.runtime.states.value, hub.paused.value)

    /** The state now; may block (the store, the package manager): call it off the main thread. */
    fun read(hub: PluginHub): State {
        val store = NamespacedStorage(hub.kv, PluginNamespaces.prefixOf(ID))
        val missing = hub.missingPermissions(ID)
        return state(sinkStatus(hub.context), isOn(hub), missing.isNotEmpty(), HealthWriter.counts(store), store.get(HealthWriter.LAST_WRITE), missing.size)
    }

    /** True when [ledgerKey] was written to Health Connect and the plugin is on; may block. */
    fun sent(hub: PluginHub, ledgerKey: String?): Boolean =
        runCatching { sent(isOn(hub), hub.kv.keys(), ledgerKey) }.getOrDefault(false)
}
