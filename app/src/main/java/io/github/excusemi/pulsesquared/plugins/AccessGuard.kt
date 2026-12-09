package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.log.Words
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.Control
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.DayRecord
import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.HourRecord
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.WatchCommand
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchValues

/** The kind of data of a value key, as the host's registry states it; null: not served to any plugin. */
typealias ValueUses = (key: String) -> DataUse?

/**
 * The host keeps each plugin to its [PluginAccess]: what it did not declare it does not get or do. A value key whose
 * kind the registry does not state is never served (fail closed). Android-free.
 */
object AccessGuard {
    fun mayRead(access: PluginAccess, uses: ValueUses, key: String): Boolean = uses(key)?.let { it in access.reads } == true

    /** [values] with only the declared kinds. */
    fun values(access: PluginAccess, uses: ValueUses, values: WatchValues): WatchValues = WatchValues(
        values.watch,
        values.values.filterKeys { mayRead(access, uses, it) },
        values.readAtMillis.filterKeys { mayRead(access, uses, it) },
    )

    fun mayRead(access: PluginAccess, kind: DataKind<*>): Boolean = DataUse.of(kind) in access.reads

    /** The kinds of data that are health data: [io.github.excusemi.pulsesquared.plugin.api.PluginNeeds.healthReads] needs one. */
    val HEALTH: Set<DataUse> = setOf(DataUse.STEPS, DataUse.HEART_RATE, DataUse.SLEEP, DataUse.BLOOD_OXYGEN, DataUse.WORKOUTS)

    fun readsHealth(access: PluginAccess): Boolean = access.reads.any { it in HEALTH }

    /** A record with the fields of undeclared kinds left out (a day also holds heart rate and blood oxygen). */
    @Suppress("UNCHECKED_CAST")
    fun <T : HistoryRecord> record(access: PluginAccess, r: T): T {
        val hr = DataUse.HEART_RATE in access.reads
        val o2 = DataUse.BLOOD_OXYGEN in access.reads
        return when (r) {
            is DayRecord -> r.copy(
                eatenKcal = r.eatenKcal.takeIf { DataUse.FOOD in access.reads },
                hrRest = r.hrRest.takeIf { hr }, hrMin = r.hrMin.takeIf { hr }, hrMax = r.hrMax.takeIf { hr }, spo2 = r.spo2.takeIf { o2 },
            ) as T
            is HourRecord -> r.copy(heartRate = r.heartRate.takeIf { hr }) as T
            else -> r
        }
    }

    /** The controls [command] needs (a key the registry does not know needs nothing here: it is refused as unknown). */
    fun controlsOf(command: WatchCommand): Set<Control> = when (command) {
        WatchCommand.RefreshValues -> emptySet()
        is WatchCommand.ChangeSettings -> command.values.keys.filter { WatchSettingRegistry.find(it) != null }.map(WatchSettingRegistry::controlOf).toSet()
    }

    fun mayRun(access: PluginAccess, command: WatchCommand): Boolean = access.controls.containsAll(controlsOf(command))

    /**
     * [event] as this plugin may see it, or null when it may not see it at all. Exhaustive: a new event type needs its
     * rule here before it compiles.
     */
    fun event(access: PluginAccess, uses: ValueUses, event: WatchEvent): WatchEvent? = when (event) {
        is WatchEvent.ValuesUpdated -> {
            val v = values(access, uses, event.values)
            val now = event.readNow.filter { mayRead(access, uses, it) }.toSet()
            if (v.values.isEmpty() && now.isEmpty()) null else event.copy(values = v, readNow = now)
        }
        is WatchEvent.HealthRead -> event.kinds.filter { mayRead(access, it) }.toSet().takeIf { it.isNotEmpty() }?.let { event.copy(kinds = it) }
        is WatchEvent.WorkoutStored -> event.takeIf { DataUse.WORKOUTS in access.reads }
        // Where the person is during a workout: only to a plugin that names it.
        is WatchEvent.WorkoutStarted, is WatchEvent.WorkoutPosition, is WatchEvent.WorkoutStopped -> event.takeIf { DataUse.WORKOUT_LOCATION in access.reads }
        is WatchEvent.ButtonPressed -> event.takeIf { Control.BUTTON_PRESS in access.controls }
        is WatchEvent.SettingChanged -> event.takeIf { uses(io.github.excusemi.pulsesquared.watchvalues.WatchSettingVariables.valueKey(event.key))?.let { u -> u in access.reads } == true }
        is WatchEvent.Connected, is WatchEvent.Disconnected, is WatchEvent.WatchRemoved, is WatchEvent.WatchRePaired -> event
        // Its own data of a watch whose data the person deleted: every plugin cleans up.
        is WatchEvent.WatchForgotten -> event
        // The model is what PairedWatch carries anyway.
        is WatchEvent.ModelChanged -> event
        WatchEvent.BackgroundStarted, WatchEvent.BackgroundStopped, WatchEvent.EventsLost, WatchEvent.Wake, is WatchEvent.PermissionsChanged -> event
        // The locale is not personal: every plugin gets it.
        is WatchEvent.LocaleChanged, is WatchEvent.UnitsChanged, is WatchEvent.TimeZoneChanged -> event
        // Checked per reader before it is queued ([PluginActivityLog.visible]).
        is WatchEvent.Logged, is WatchEvent.ContextSnapshot -> event
    }

    /** The first interface version that has [event]: a plugin built against an older one never gets it. */
    fun since(event: WatchEvent): String = when (event) {
        is WatchEvent.Connected, is WatchEvent.Disconnected, is WatchEvent.ValuesUpdated, is WatchEvent.HealthRead,
        is WatchEvent.WorkoutStored, is WatchEvent.ButtonPressed, is WatchEvent.SettingChanged, is WatchEvent.WatchRemoved,
        is WatchEvent.WatchRePaired, WatchEvent.BackgroundStarted, WatchEvent.BackgroundStopped, WatchEvent.EventsLost,
        WatchEvent.Wake, is WatchEvent.PermissionsChanged -> "0.1.0"
        is WatchEvent.Logged -> "0.2.3"
        is WatchEvent.ContextSnapshot -> "0.3.3"
        is WatchEvent.LocaleChanged, is WatchEvent.UnitsChanged, is WatchEvent.TimeZoneChanged -> "0.2.5"
        is WatchEvent.ModelChanged -> "0.3.2"
        is WatchEvent.WatchForgotten -> "0.4.25"
        is WatchEvent.WorkoutStarted, is WatchEvent.WorkoutPosition, is WatchEvent.WorkoutStopped -> "0.4.26"
    }

    /** How the app names a kind of data (UI text: the host's, not the interface's); English for the plugins' errors. */
    fun words(use: DataUse, w: Words = Words.English): String = when (use) {
        DataUse.STEPS -> w.t("detail_use_steps", "steps, distance and energy")
        DataUse.HEART_RATE -> w.t("detail_use_heart_rate", "heart rate")
        DataUse.SLEEP -> w.t("detail_use_sleep", "sleep")
        DataUse.BLOOD_OXYGEN -> w.t("detail_use_blood_oxygen", "blood oxygen")
        DataUse.WORKOUTS -> w.t("detail_use_workouts", "workouts")
        DataUse.BATTERY_AND_TEMPERATURE -> w.t("detail_use_battery", "watch battery and temperature")
        DataUse.WATCH_SETTINGS -> w.t("detail_use_watch_settings", "watch settings, alarms and cities")
        DataUse.BODY_PROFILE -> w.t("detail_use_body_profile", "body profile (height, weight, heart rate limits)")
        DataUse.WATCH_INFO -> w.t("detail_use_watch_info", "watch name, model and firmware")
        DataUse.PHONE -> w.t("detail_use_phone", "phone time zone and app state")
        DataUse.PHONE_BATTERY -> w.t("detail_use_phone_battery", "phone battery")
        DataUse.PHONE_LOCATION -> w.t("detail_use_phone_location", "phone location (coarse)")
        DataUse.PHONE_STATE -> w.t("detail_use_phone_state", "driving, activity and Do Not Disturb")
        DataUse.ACTIVITY_LOG -> w.t("detail_use_activity_log", "Activity, also what other plugins did")
        DataUse.CALENDAR -> w.t("detail_use_calendar", "your calendars that you shared with plugins")
        DataUse.ROUTES -> w.t("detail_use_routes", "workout routes (where you went)")
        DataUse.WORKOUT_LOCATION -> w.t("detail_use_workout_location", "location during workouts")
        DataUse.FOOD -> w.t("detail_use_food", "what you ate (food entries of plugins)")
    }

    fun words(control: Control, w: Words = Words.English): String = when (control) {
        Control.NOTIFICATIONS -> w.t("detail_control_notifications", "show notifications on the watch")
        Control.WATCH_SETTINGS -> w.t("detail_control_watch_settings", "change watch settings")
        Control.WATCH_FACE -> w.t("detail_control_watch_face", "change the watch face")
        Control.BUTTON_PRESS -> w.t("detail_control_button", "run on a press of the watch button")
        Control.USER_PLUGINS -> w.t("detail_control_user_plugins", "run your own scripts and write for them")
        Control.FOOD -> w.t("detail_control_food", "write what you ate")
    }

    /** "GBX-H5600 (all features)", "OCW-S7000 (without health log, steps)", "X (not supported: needs health log)". */
    fun worksWith(watches: List<Pair<String, WatchSupport>>): List<String> = watches.map { (name, s) ->
        fun words(c: Set<Capability>) = c.sortedBy { it.ordinal }.joinToString { it.name.lowercase().replace('_', ' ') }
        when (s) {
            WatchSupport.Full -> "$name (all features)"
            is WatchSupport.Partial -> "$name (without ${words(s.missing)})"
            is WatchSupport.NotSupported -> "$name (not supported: needs ${words(s.missing)})"
        }
    }
}
