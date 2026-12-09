package io.github.excusemi.pulsesquared.plugin.workoutroutes

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Map
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginIcon
import io.github.excusemi.pulsesquared.plugin.api.PluginUi
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import io.github.excusemi.pulsesquared.plugin.api.WorkoutView

/**
 * Workout routes: the map of a workout's route on its page (the card, the map full screen with the time at a tap) and
 * of the workout that runs now (the live card and page). It draws what the app recorded and stored
 * ([WorkoutView]); it records and keeps nothing itself. Built in.
 */
class WorkoutRoutesPlugin : WatchPlugin {
    override val id = ID
    override val name = "Workout routes"
    override val summary = TEXTS_EN.getValue("plugin.summary")
    override val description = TEXTS_EN.getValue("plugin.description")
    override val infoUrl = "$REPO/blob/main/docs/workout-route-plugin.md"
    override val sourceUrl = "$REPO/tree/main/plugins/workoutroutes"
    override val issuesUrl = "$REPO/issues"
    override val author = "ExcuseMi"
    override val license = "Apache-2.0"
    override val apiVersion = PluginApi.VERSION
    override val version = VERSION
    override val access = ACCESS
    override val icon = PluginIcon.Vector(Icons.Filled.Map)
    override val strings = mapOf("en" to TEXTS_EN, "nl" to TEXTS_NL)

    @Volatile private var host: PluginHost? = null

    override suspend fun activate(host: PluginHost) { this.host = host }

    override suspend fun deactivate() { host = null }

    override suspend fun onEvent(event: WatchEvent) = Unit

    override val ui: PluginUi = object : PluginUi {
        @Composable override fun SettingsScreen(onBack: () -> Unit) {}

        /** A card for a workout with a line to draw, and for the live one once the phone has a position. */
        override fun workoutCard(view: WorkoutView): String? {
            val shown = if (view.live) view.current != null else WorkoutRoute.of(view) != null
            return if (shown) host?.t("card.title") ?: TEXTS_EN.getValue("card.title") else null
        }

        @Composable
        override fun WorkoutCard(view: WorkoutView, full: Boolean, onOpenFull: (() -> Unit)?) {
            if (view.live) {
                val live = LiveRoute.of(view)
                if (live.current == null) return
                val m = if (full) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(12.dp))
                LiveMapContent(live, m.testTag(LIVE_MAP_TAG))
                return
            }
            val route = remember(view) { WorkoutRoute.of(view) } ?: return
            if (full) RouteFullContent(route, view.zone, host?.locale()?.hour24) else RouteCardContent(route, onOpenFull)
        }
    }

    companion object {
        const val ID = "workout_routes"
        const val REPO = "https://github.com/ExcuseMi/pulse-squared"

        /** The plugin's version (workoutroutes/build.gradle, tag workoutroutes-v<version>). */
        const val VERSION = "0.1.0"

        val ACCESS = PluginAccess(
            reads = setOf(DataUse.ROUTES),
            sendsTo = listOf("OpenStreetMap (the map tiles around the route)"),
        )

        val TEXTS_EN = mapOf(
            "card.title" to "Route",
            "plugin.summary" to "Shows each workout's route on a map.",
            "plugin.description" to "Shows the route of a workout on its page: a map with the start, the end and the stays, full screen with the time at each place you tap. While a workout runs with the phone's GPS it shows the route so far. The routes stay in the app; only the map tiles come from OpenStreetMap.",
            "plugin.sends_to.0" to "OpenStreetMap (the map tiles around the route)",
        )

        val TEXTS_NL = mapOf(
            "plugin.name" to "Trainingsroutes",
            "card.title" to "Route",
            "plugin.summary" to "Toont de route van elke training op een kaart.",
            "plugin.description" to "Toont de route van een training op de pagina ervan: een kaart met de start, het einde en de stops, op volledig scherm met het tijdstip op elke plek waar je tikt. Tijdens een training met de gps van de telefoon toont hij de route tot nu. De routes blijven in de app; alleen de kaarttegels komen van OpenStreetMap.",
            "plugin.sends_to.0" to "OpenStreetMap (de kaarttegels rond de route)",
        )
    }
}
