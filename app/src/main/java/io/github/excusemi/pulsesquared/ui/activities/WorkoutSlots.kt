package io.github.excusemi.pulsesquared.ui.activities

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.PluginUi
import io.github.excusemi.pulsesquared.plugin.api.WorkoutView
import io.github.excusemi.pulsesquared.plugins.PluginState
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwCard

/** A plugin with a card on the workout page ([PluginUi.workoutCard]): on, and declares [DataUse.ROUTES]. */
data class WorkoutSlot(val id: String, val ui: PluginUi)

/** The workout page's plugin cards, and [openPlugin] opening a plugin's page. */
class WorkoutSlots(val cards: List<WorkoutSlot> = emptyList(), val openPlugin: ((String) -> Unit)? = null)

/** Given by the Workouts tab and the live page ([rememberWorkoutSlots]); tests give their own. */
val LocalWorkoutSlots = compositionLocalOf { WorkoutSlots() }

/** The built-in plugin that draws the route map. */
const val WORKOUT_ROUTES_PLUGIN = "workout_routes"


fun workoutCardTag(id: String) = "workout-card-$id"

/** The plugins that run and may show a workout's route, read from the plugin hub (its states recompose this). */
@Composable
fun rememberWorkoutSlots(openPlugin: ((String) -> Unit)?): WorkoutSlots {
    val context = LocalContext.current
    val hub = remember { runCatching { context.appEntry().pluginHub() }.getOrNull() } ?: return WorkoutSlots(openPlugin = openPlugin)
    val states = hub.runtime.states.collectAsState().value
    return remember(states, openPlugin) {
        WorkoutSlots(hub.runtime.ids().filter { states[it] == PluginState.Active }.mapNotNull { id ->
            val p = hub.runtime.plugin(id) ?: return@mapNotNull null
            runCatching { if (mayShowWorkouts(p)) p.ui?.let { WorkoutSlot(id, it) } else null }.getOrNull()
        }, openPlugin)
    }
}

/** A plugin that may have a card on the workout page: it declares [DataUse.ROUTES] and has a UI (never the JS runtime). */
fun mayShowWorkouts(p: io.github.excusemi.pulsesquared.plugin.api.WatchPlugin): Boolean = !p.isRuntime && DataUse.ROUTES in p.access.reads && p.ui != null

/** The slots that have a card for [view], with its title. A plugin that throws here has none. */
fun WorkoutSlots.shown(view: WorkoutView): List<Pair<WorkoutSlot, String>> =
    cards.mapNotNull { s -> runCatching { s.ui.workoutCard(view) }.getOrNull()?.let { s to it } }

/**
 * The plugins' cards on a workout's page, each in the app's card under its title; [onOpenFull] opens one full screen.
 * The route map is part of the app (always on): without a card nothing shows here.
 */
@Composable
fun WorkoutPluginCards(view: WorkoutView?, onOpenFull: (String) -> Unit) {
    val slots = LocalWorkoutSlots.current
    if (view == null) return
    for ((slot, title) in slots.shown(view)) {
        SwCard(Modifier.testTag(workoutCardTag(slot.id))) {
            SectionLabel(title, dot = Sw.colors.steps)
            slot.ui.WorkoutCard(view, full = false, onOpenFull = { onOpenFull(slot.id) })
        }
    }
}
