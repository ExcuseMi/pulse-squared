package io.github.excusemi.pulsesquared.plugin.tasker

import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.ValueInfo
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchValues

/** Tasker states: whether a state configuration holds now, from the app's state. */
object States {
    /** The answer to a state query: null = unknown (no watch, no value yet); [variables] as for the event, without the watch's id. */
    data class Answer(val holds: Boolean?, val variables: Map<String, String>)

    /** [config] against the app's state as the context holds it ([catalog] types its list values). */
    fun query(config: EventConfig, state: EventContext, catalog: List<ValueInfo>): Answer =
        query(config, state.pairedWatches()) { state.values(it, catalog) }

    fun query(config: EventConfig, watches: List<PairedWatch>, values: (WatchId) -> WatchValues): Answer {
        val target = when (val w = config.watch) {
            WatchChoice.Connected -> watches.firstOrNull { it.connected }
            is WatchChoice.Specific -> watches.firstOrNull { it.id == w.id }
        }
        if (target == null) return Answer(if (config.kind == EventKind.CONNECTED) false else null, emptyMap())
        val v = values(target.id)
        val steps = whole(v[ValueKeys.STEPS])
        val goal = whole(v[ValueKeys.STEP_GOAL])
        val hr = whole(v[ValueKeys.HR])
        val battery = whole(v[ValueKeys.BATTERY])
        val vars = buildMap {
            // Not the watch's id: any app can ask, and the id holds the Bluetooth address.
            put(Vars.WATCH, target.name)
            steps?.let { put(Vars.STEPS, it.toString()) }
            goal?.let { put(Vars.STEP_GOAL, it.toString()) }
            hr?.let { put(Vars.HR, it.toString()) }
            battery?.let { put(Vars.BATTERY, it.toString()) }
        }
        val t = config.threshold
        val holds: Boolean? = when (config.kind) {
            EventKind.CONNECTED -> target.connected
            EventKind.STEP_GOAL -> if (steps == null || goal == null || goal <= 0) null else steps >= goal
            EventKind.HR_ABOVE -> if (hr == null || t == null) null else hr > t
            EventKind.HR_BELOW -> if (hr == null || t == null) null else hr < t
            EventKind.BATTERY_BELOW -> if (battery == null || t == null) null else battery < t
            else -> null
        }
        return Answer(holds, vars)
    }
}
