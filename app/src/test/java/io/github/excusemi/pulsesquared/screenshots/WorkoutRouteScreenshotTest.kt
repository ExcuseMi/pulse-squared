package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.history.RoutePointRow
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.plugin.api.WorkoutView
import io.github.excusemi.pulsesquared.plugin.workoutroutes.ROUTE_MAP_TAG
import io.github.excusemi.pulsesquared.plugin.workoutroutes.RoutePick
import io.github.excusemi.pulsesquared.plugin.workoutroutes.WorkoutRoute
import io.github.excusemi.pulsesquared.plugin.workoutroutes.routeTime
import io.github.excusemi.pulsesquared.testutil.WithWorkoutRoutes
import io.github.excusemi.pulsesquared.ui.activities.ActivitiesContent
import io.github.excusemi.pulsesquared.ui.activities.WORKOUT_SPORT_ICON_TAG
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutDetail
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutRoutes
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import java.time.ZoneOffset
import org.junit.Test

/**
 * A workout's page with the Workout routes plugin's card (a run with the phone's GPS and a pause), without positions
 * (no card), and with the plugin off (the distance and one line to turn it on). The map view cannot run here: the card
 * shows the route's sketch in its place.
 */
class WorkoutRouteScreenshotTest : ScreenshotTest() {
    private val start = WorkoutTestData.START
    private val run = WorkoutRow(start, 1, "Running", endMs = start + 1_500_000, totalSec = 1500, distance = 4.1, avgPace = 366, kcal = 330, hrAvg = 146, hrMax = 168)

    private fun view(w: WorkoutRow, rows: List<RoutePointRow>): WorkoutView = WorkoutRoutes.view("w1", w, rows, emptyList())!!

    /** A loop through a park, paused halfway (two stretches). */
    private val route = view(run, List(240) { i ->
        val a = i / 240.0 * 2 * Math.PI
        val stretch = if (i < 110) start else start + 126 * 3_000L
        RoutePointRow(start + i * 3_000L, stretch, 47.05 + 0.006 * kotlin.math.sin(a) + 0.001 * kotlin.math.sin(5 * a), -30.02 + 0.011 * kotlin.math.cos(a), 5f)
    }.filterIndexed { i, _ -> i !in 110..125 })

    /** A walk from one place to another along a winding road, no pause (one stretch, not a loop). */
    private val walk = view(run, List(200) { i ->
        val t = i / 199.0
        RoutePointRow(start + i * 3_000L, start, 47.05 + 0.008 * t + 0.0015 * kotlin.math.sin(3 * Math.PI * t), -30.02 + 0.014 * t, 5f)
    })

    private val walkRow = WorkoutRow(start, 5, "Walking", endMs = start + 1_290_000, totalSec = 684, distance = 0.81, avgPace = 844, kcal = 75, hrAvg = 104)

    /**
     * Out to a shop and back (made-up spot): 5.5 minutes out, 8.5 minutes inside with GPS drift, a new stretch starting
     * there (a link back), 5 minutes back on the other pavement.
     */
    private val shopTrip = view(walkRow, run {
        val rnd = java.util.Random(7)
        val shop = Pair(52.3757, 4.8961)
        fun along(f: Double, side: Double) = Pair(52.3731 + (shop.first - 52.3731) * f + side, 4.8926 + (shop.second - 4.8926) * f)
        val out = List(110) { i -> along(i / 109.0, 0.0).let { RoutePointRow(start + i * 3_000L, start, it.first, it.second, 5f) } }
        val inside = List(170) { i -> RoutePointRow(start + 330_000L + i * 3_000L, start, shop.first + (rnd.nextDouble() - 0.5) * 0.00022, shop.second + (rnd.nextDouble() - 0.5) * 0.00035, 20f) }
        val back = List(100) { i -> along(1 - i / 99.0, 0.00003).let { RoutePointRow(start + 840_000L + i * 3_000L, start + 840_000L, it.first, it.second, 5f) } }
        out + inside + back
    })

    /** The demo person's Sunday run (DemoMonth) with the phone's positions along it. */
    private val demo = DemoMonth.workouts.first { it.workout.sport == 1 }
    private val demoRoute = view(demo.workout, DemoMonth.route(demo))
    private val demoPage = @androidx.compose.runtime.Composable {
        WithWorkoutRoutes(on = true, openPlugin = {}) {
            ActivitiesContent(ui(WorkoutDetail(demo.workout, demo.laps, demo.samples, demoRoute)), WorkoutEvents())
        }
    }

    private fun ui(d: WorkoutDetail) = WorkoutsUi(workouts = listOf(d.workout), selected = d, zone = ZoneOffset.UTC)

    private fun page(withRoute: Boolean, r: WorkoutView = route, on: Boolean = true) = @androidx.compose.runtime.Composable {
        WithWorkoutRoutes(on = on, openPlugin = {}) {
            ActivitiesContent(ui(WorkoutDetail(run, emptyList(), emptyList(), if (withRoute) r else null)), WorkoutEvents())
        }
    }

    @Test fun withRouteLight() = snap("workout_route", false, before = { composeRule.onNodeWithTag(ROUTE_MAP_TAG).performScrollTo().assertIsDisplayed() }, content = demoPage)
    @Test fun withRouteDark() = snap("workout_route", true, before = { composeRule.onNodeWithTag(ROUTE_MAP_TAG).performScrollTo() }, content = demoPage)

    @Test fun walkLight() = snap("workout_route_walk", false, before = { composeRule.onNodeWithTag(ROUTE_MAP_TAG).performScrollTo() }, content = page(true, walk))
    @Test fun walkDark() = snap("workout_route_walk", true, before = { composeRule.onNodeWithTag(ROUTE_MAP_TAG).performScrollTo() }, content = page(true, walk))

    private fun shopPage(full: Boolean) = @androidx.compose.runtime.Composable {
        val shop = WorkoutRoute.of(shopTrip)!!.points.first { it.untilMs != null }
        val stay = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
            .getString(io.github.excusemi.pulsesquared.plugin.workoutroutes.R.string.wr_route_stay)
        WithWorkoutRoutes(pick = RoutePick(shop, routeTime(shop, ZoneOffset.UTC, java.util.Locale.UK, true, stay))) {
            ActivitiesContent(ui(WorkoutDetail(walkRow, emptyList(), emptyList(), shopTrip)), WorkoutEvents(), openMap = full)
        }
    }

    @Test fun outAndBackLight() = snap("workout_route_shop", false, before = {
        composeRule.onNodeWithTag(ROUTE_MAP_TAG).performScrollTo()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.plugin.workoutroutes.R.string.wr_route_no_gps)).assertDoesNotExist()
    }, content = shopPage(false))
    @Test fun outAndBackDark() = snap("workout_route_shop", true, before = { composeRule.onNodeWithTag(ROUTE_MAP_TAG).performScrollTo() }, content = shopPage(false))
    @Test fun fullScreenLight() = snap("workout_route_full", false, content = shopPage(true))
    @Test fun fullScreenDark() = snap("workout_route_full", true, content = shopPage(true))

    @Test fun withoutRouteNoMapCard() = snap("workout_no_route", false, before = {
        composeRule.onNodeWithTag(ROUTE_MAP_TAG).assertDoesNotExist()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.plugin.workoutroutes.R.string.wr_attribution)).assertDoesNotExist()
        composeRule.onNodeWithTag(WORKOUT_SPORT_ICON_TAG).assertIsDisplayed()
        // The distance up top beside the time.
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.activities.WORKOUT_DISTANCE_TAG).assertIsDisplayed()
        composeRule.onNodeWithText(String.format(java.util.Locale.getDefault(), "%.2f", 4.1)).assertIsDisplayed()
    }, content = page(false))
}
