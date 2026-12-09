package io.github.excusemi.pulsesquared.plugins

/**
 * Plugins that are part of the app: always on, without a switch, and not listed among the plugins (Workout routes,
 * the maps of routes, places and waypoints). They stay plugin modules inside. Android-free.
 */
object CorePlugins {
    const val WORKOUT_ROUTES = "workout_routes"

    val IDS: Set<String> = setOf(WORKOUT_ROUTES)

    fun isCore(id: String): Boolean = id in IDS
}
