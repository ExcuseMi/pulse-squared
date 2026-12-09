package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent

/**
 * The live workout events for JS plugins: `WORKOUT_STARTED`, `WORKOUT_POSITION` and `WORKOUT_STOPPED`. Each is an event
 * kind of `permissions.events`, so it reaches a plugin only after the person approved it on the plugin's page. Since 0.4.26.
 */
object JsWorkout {
    const val STARTED = "WORKOUT_STARTED"
    const val POSITION = "WORKOUT_POSITION"
    const val STOPPED = "WORKOUT_STOPPED"
    val KINDS = setOf(STARTED, POSITION, STOPPED)
    private val gson = Gson()

    /** [e] as a JS event (its kind and JSON), or null for any other event. */
    fun event(e: WatchEvent, seq: Long): Pair<String, String>? {
        val (kind, time, fields) = when (e) {
            is WatchEvent.WorkoutStarted -> Triple(STARTED, e.at.toEpochMilli(), emptyMap<String, Any?>())
            is WatchEvent.WorkoutStopped -> Triple(STOPPED, e.at.toEpochMilli(), emptyMap())
            is WatchEvent.WorkoutPosition -> Triple(POSITION, e.time.toEpochMilli(),
                mapOf("latitude" to e.latitude, "longitude" to e.longitude, "accuracy" to e.accuracyM, "paused" to e.paused))
            else -> return null
        }
        val json = gson.toJson(mapOf(
            "id" to "$kind-$time-$seq", "kind" to kind, "family" to "APP",
            "actor" to mapOf("type" to "APP", "id" to "app", "name" to "App"),
            "fields" to fields.filterValues { it != null }, "time" to time, "watch" to e.watch?.key,
        ))
        return kind to json
    }
}
