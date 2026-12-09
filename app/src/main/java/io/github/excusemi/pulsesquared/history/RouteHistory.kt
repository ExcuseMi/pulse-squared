package io.github.excusemi.pulsesquared.history

/**
 * Which history the phone's route positions go to. The workout's watch link names its watch by address ("AA:BB:..");
 * the workouts are kept under the watch's id ([io.github.excusemi.pulsesquared.watch.WatchIds]), so the route goes
 * there too, else a workout never finds its route.
 */
object RouteHistory {
    private val ADDRESS = Regex("[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}")

    /** The history key of the watch whose link key is [linkKey]: an address goes through [idOf], an id stays. */
    fun keyOf(linkKey: String, idOf: (String) -> String): String =
        if (ADDRESS.matches(linkKey)) idOf(linkKey).ifBlank { linkKey } else linkKey
}
