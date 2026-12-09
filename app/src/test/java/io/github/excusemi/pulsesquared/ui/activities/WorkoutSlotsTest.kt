package io.github.excusemi.pulsesquared.ui.activities

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.history.RoutePointRow
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.workoutroutes.ROUTE_FULL_PAGE_TAG
import io.github.excusemi.pulsesquared.plugin.workoutroutes.ROUTE_MAP_OPEN_TAG
import io.github.excusemi.pulsesquared.plugin.workoutroutes.ROUTE_MAP_TAG
import io.github.excusemi.pulsesquared.plugin.workoutroutes.WorkoutRoutesPlugin
import io.github.excusemi.pulsesquared.plugins.FakePlugin
import io.github.excusemi.pulsesquared.plugins.FakePluginWith
import io.github.excusemi.pulsesquared.testutil.WithWorkoutRoutes
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutDetail
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutRoutes
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The workout page's plugin card slot: the Workout routes card when it is on, one line to turn it on when off. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class WorkoutSlotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val start = 1_764_000_000_000L
    private val run = WorkoutRow(start, 1, "Running", endMs = start + 600_000, totalSec = 600, distance = 1.2)
    private val view = WorkoutRoutes.view("w1", run, List(20) { RoutePointRow(start + it * 3_000L, start, 51.0 + it * 3e-4, -30.0, 5f) }, emptyList())

    private fun show(on: Boolean, opened: MutableList<String> = mutableListOf()) = rule.setContent {
        PulseSquaredTheme {
            WithWorkoutRoutes(on = on, openPlugin = { opened += it }) {
                ActivitiesContent(WorkoutsUi(workouts = listOf(run), selected = WorkoutDetail(run, emptyList(), emptyList(), view), zone = ZoneOffset.UTC), WorkoutEvents())
            }
        }
    }

    @Test fun onTheRouteCardShowsAndOpensFullScreen() {
        show(on = true)
        rule.onNodeWithTag(workoutCardTag(WorkoutRoutesPlugin.ID)).performScrollTo()
        rule.onNodeWithText("ROUTE").assertExists()
        rule.onNodeWithTag(ROUTE_MAP_TAG).assertExists()
        rule.onNodeWithTag(ROUTE_MAP_OPEN_TAG).performClick()
        rule.onNodeWithTag(ROUTE_FULL_PAGE_TAG).assertExists()
    }

    @Test fun withoutTheMapNoLineAsksToTurnItOn() {
        show(on = false)
        rule.onNodeWithTag(ROUTE_MAP_TAG).assertDoesNotExist()
        rule.onNodeWithTag(WORKOUT_DISTANCE_TAG).assertExists()
        rule.onNodeWithText("Turn on").assertDoesNotExist()
        rule.onNodeWithText("Turn on Workout routes to see the route on a map.").assertDoesNotExist()
    }

    @Test fun onlyAPluginThatReadsRoutesGetsTheSlot() {
        assertTrue(mayShowWorkouts(WorkoutRoutesPlugin()))
        assertFalse(mayShowWorkouts(FakePlugin()))
        assertFalse(mayShowWorkouts(FakePluginWith(PluginAccess(reads = setOf(DataUse.WORKOUTS)))))
        assertEquals(WORKOUT_ROUTES_PLUGIN, WorkoutRoutesPlugin.ID)
    }
}
