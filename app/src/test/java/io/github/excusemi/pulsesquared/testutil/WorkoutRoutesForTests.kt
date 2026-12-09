package io.github.excusemi.pulsesquared.testutil

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import io.github.excusemi.pulsesquared.plugin.workoutroutes.LiveRoute
import io.github.excusemi.pulsesquared.plugin.workoutroutes.LocalFullRouteMap
import io.github.excusemi.pulsesquared.plugin.workoutroutes.LocalInitialRoutePick
import io.github.excusemi.pulsesquared.plugin.workoutroutes.LocalLiveRouteMap
import io.github.excusemi.pulsesquared.plugin.workoutroutes.LocalRouteMap
import io.github.excusemi.pulsesquared.plugin.workoutroutes.RoutePick
import io.github.excusemi.pulsesquared.plugin.workoutroutes.RouteSketch
import io.github.excusemi.pulsesquared.plugin.workoutroutes.WorkoutRoutesPlugin
import io.github.excusemi.pulsesquared.ui.activities.LocalWorkoutSlots
import io.github.excusemi.pulsesquared.ui.activities.WorkoutSlot
import io.github.excusemi.pulsesquared.ui.activities.WorkoutSlots

/** The sketch for the live map (no map view runs in a test). */
val liveSketch: @Composable (LiveRoute, Boolean, () -> Unit, Modifier) -> Unit = { r, _, _, m -> r.drawn()?.let { RouteSketch(it, m, live = true) } }

/**
 * The workout page as with the Workout routes plugin on ([on]) or off, its maps drawn as sketches; [live] another live
 * map, [pick] a time picked on the full screen map, [openPlugin] the hint's "Turn on".
 */
@Composable
fun WithWorkoutRoutes(
    on: Boolean = true,
    live: @Composable (LiveRoute, Boolean, () -> Unit, Modifier) -> Unit = liveSketch,
    pick: RoutePick? = null,
    openPlugin: ((String) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val plugin = androidx.compose.runtime.remember { WorkoutRoutesPlugin() }
    CompositionLocalProvider(
        LocalWorkoutSlots provides WorkoutSlots(if (on) listOf(WorkoutSlot(WorkoutRoutesPlugin.ID, plugin.ui)) else emptyList(), openPlugin),
        LocalRouteMap provides { rt, m -> RouteSketch(rt, m) },
        LocalFullRouteMap provides { rt, p, _, m -> RouteSketch(rt, m, picked = p) },
        LocalLiveRouteMap provides live,
        LocalInitialRoutePick provides pick,
        content = content,
    )
}
