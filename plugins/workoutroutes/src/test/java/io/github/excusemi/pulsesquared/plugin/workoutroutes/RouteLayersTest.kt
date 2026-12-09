package io.github.excusemi.pulsesquared.plugin.workoutroutes

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** What a route map draws (marks, their order, gaps, chevrons) and the legend under it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RouteLayersTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** [n] points going north, [stepM] metres apart, from [lat]. */
    private fun north(n: Int, stepM: Double, lat: Double = 51.0) = List(n) { RoutePoint(lat + it * stepM / 111_320.0, -30.0) }

    @Test fun startAndEndOnTopOfLinesAndJoinsUnder() {
        val a = north(5, 50.0); val b = north(5, 50.0, lat = 51.01)
        val layers = routeLayers(WorkoutRoute(listOf(a, b)))
        assertEquals(RouteLayer.Start(a.first()), layers[layers.size - 2])
        assertEquals(RouteLayer.End(b.last()), layers.last())
        val firstLine = layers.indexOfFirst { it is RouteLayer.Line }
        val lastLine = layers.indexOfLast { it is RouteLayer.Line }
        assertTrue(layers.withIndex().filter { it.value is RouteLayer.Join }.all { it.index < firstLine })
        assertTrue(layers.withIndex().filter { it.value is RouteLayer.Chevron || it.value is RouteLayer.Start || it.value is RouteLayer.End }.all { it.index > lastLine })
        assertEquals(2, layers.count { it is RouteLayer.Line })
    }

    @Test fun eachGapBetweenStretchesGetsADashedJoin() {
        val a = north(3, 50.0); val b = north(3, 50.0, lat = 51.01); val c = north(3, 50.0, lat = 51.02)
        val joins = routeLayers(WorkoutRoute(listOf(a, b, c))).filterIsInstance<RouteLayer.Join>()
        assertEquals(listOf(RouteLayer.Join(a.last(), b.first()), RouteLayer.Join(b.last(), c.first())), joins)
        assertTrue(routeLayers(WorkoutRoute(listOf(a))).none { it is RouteLayer.Join })
    }

    private fun chevrons(r: WorkoutRoute) = routeLayers(r).filterIsInstance<RouteLayer.Chevron>()

    @Test fun fewChevronsOneOnAShortRouteNoneUnder150m() {
        assertEquals(0, chevrons(WorkoutRoute(listOf(north(14, 10.0)))).size) // 130 m
        assertEquals(1, chevrons(WorkoutRoute(listOf(north(21, 10.0)))).size) // 200 m
        assertEquals(2, chevrons(WorkoutRoute(listOf(north(101, 10.0)))).size) // 1 km
        assertEquals(MAX_CHEVRONS, chevrons(WorkoutRoute(listOf(north(1001, 10.0)))).size) // 10 km
        // The live map has none, and its end is the dot where the phone is.
        val live = routeLayers(WorkoutRoute(listOf(north(101, 10.0))), arrows = false, live = true)
        assertTrue(live.none { it is RouteLayer.Chevron })
        assertEquals(RouteLayer.End(north(101, 10.0).last(), live = true), live.last())
    }

    @Test fun chevronsSpreadEvenlyClearOfStartAndEndPointingAlongThePath() {
        val pts = north(1001, 10.0)
        val c = chevrons(WorkoutRoute(listOf(pts)))
        c.forEach {
            assertTrue(it.to.lat > it.from.lat)
            assertTrue(metres(it.at, pts.first()) >= CHEVRON_CLEAR_M && metres(it.at, pts.last()) >= CHEVRON_CLEAR_M)
            assertEquals(2 * CHEVRON_SPAN_M, metres(it.from, it.to), 1.0)
        }
        // Evenly: 10 km / 5.
        c.zipWithNext().forEach { (a, b) -> assertEquals(2000.0, metres(a.at, b.at), 20.0) }
    }

    @Test fun chevronsAveragedOverJitterAndKeptOffCorners() {
        // 400 m north with a 1.5 m zigzag (GPS jitter): the chevron still points north.
        val jitter = List(81) { RoutePoint(51.0 + it * 5.0 / 111_320.0, -30.0 + (if (it % 2 == 0) 1.5 else -1.5) / (111_320.0 * 0.629)) }
        val c = chevrons(WorkoutRoute(listOf(jitter))).single()
        val east = (c.to.lon - c.from.lon) * 111_320.0 * 0.629; val north = (c.to.lat - c.from.lat) * 111_320.0
        assertTrue(kotlin.math.abs(east) < 0.1 * north)
        // An L of 100 m + 100 m: the corner in the middle is not straight, and the straight parts are too near the ends.
        val l = north(11, 10.0) + List(10) { RoutePoint(51.0 + 100 / 111_320.0, -30.0 + (it + 1) * 10.0 / (111_320.0 * 0.629)) }
        assertTrue(chevrons(WorkoutRoute(listOf(l))).none { metres(it.at, l[10]) < 25.0 })
    }

    @Test fun aLoopGetsOneMarkForStartAndEnd() {
        val loop = List(100) { i -> val a = i / 100.0 * 2 * Math.PI; RoutePoint(51.0 + 0.003 * kotlin.math.sin(a), -30.0 + 0.005 * kotlin.math.cos(a)) }
        val r = WorkoutRoute(listOf(loop))
        assertTrue(r.isLoop())
        val layers = routeLayers(r)
        assertEquals(RouteLayer.StartEnd(loop.first()), layers.last())
        assertTrue(layers.none { it is RouteLayer.Start || it is RouteLayer.End })
        // Live: the start and the phone stay apart.
        assertTrue(routeLayers(r, arrows = false, live = true).takeLast(2).let { it[0] is RouteLayer.Start && it[1] is RouteLayer.End })
        assertFalse(WorkoutRoute(listOf(north(101, 10.0))).isLoop())
    }

    @Test fun legendShowsNoGpsOnlyWithGaps() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        var route by androidx.compose.runtime.mutableStateOf(WorkoutRoute(listOf(north(5, 50.0))))
        rule.setContent { androidx.compose.material3.MaterialTheme { RouteLegend(route) } }
        rule.onNodeWithText(ctx.getString(R.string.wr_route_start)).assertExists()
        rule.onNodeWithText(ctx.getString(R.string.wr_route_end)).assertExists()
        rule.onNodeWithText(ctx.getString(R.string.wr_route_no_gps)).assertDoesNotExist()
        route = WorkoutRoute(listOf(north(5, 50.0), north(5, 50.0, lat = 51.01)))
        rule.waitForIdle()
        rule.onNodeWithText(ctx.getString(R.string.wr_route_no_gps)).assertExists()
        rule.onNodeWithTag(ROUTE_LEGEND_TAG).assertExists()
        // A loop: one item for both.
        route = WorkoutRoute(listOf(List(100) { i -> val a = i / 100.0 * 2 * Math.PI; RoutePoint(51.0 + 0.003 * kotlin.math.sin(a), -30.0 + 0.005 * kotlin.math.cos(a)) }))
        rule.waitForIdle()
        rule.onNodeWithText(ctx.getString(R.string.wr_route_start_end)).assertExists()
        rule.onNodeWithText(ctx.getString(R.string.wr_route_start)).assertDoesNotExist()
        rule.onNodeWithText(ctx.getString(R.string.wr_route_end)).assertDoesNotExist()
    }

    @Test fun cardNoLongerNamesOpenStreetMapOutsideTheMap() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        rule.setContent {
            androidx.compose.material3.MaterialTheme {
                androidx.compose.runtime.CompositionLocalProvider(LocalRouteMap provides { r, m -> RouteSketch(r, m) }) {
                    RouteCardContent(WorkoutRoute(listOf(north(5, 50.0))))
                }
            }
        }
        // Only the attribution on the map mentions OpenStreetMap.
        assertEquals(1, rule.onAllNodes(androidx.compose.ui.test.hasText("OpenStreetMap", substring = true)).fetchSemanticsNodes().size)
        rule.onNodeWithText(ctx.getString(R.string.wr_attribution)).assertExists()
    }

    @Test fun twoStretchesMeetingOnTheSpotGetNoDashedLineNorNoGps() {
        // Out to a shop and back: a new stretch starts where the first one ended (a link back while inside).
        val out = north(10, 40.0)
        val back = out.reversed().map { it.copy(lon = it.lon + 3 / 70_000.0) }
        val r = WorkoutRoute(listOf(out, back))
        assertFalse(r.hasGaps())
        assertTrue(routeLayers(r).none { it is RouteLayer.Join })
        // Out and back is one mark for start and end; nothing at the turn.
        assertTrue(r.isLoop())
        val marks = routeLayers(r).filter { it is RouteLayer.Start || it is RouteLayer.End || it is RouteLayer.StartEnd }
        assertEquals(listOf(RouteLayer.StartEnd(out.first())), marks)
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        rule.setContent { androidx.compose.material3.MaterialTheme { RouteLegend(r) } }
        rule.onNodeWithText(ctx.getString(R.string.wr_route_no_gps)).assertDoesNotExist()
        rule.onNodeWithText(ctx.getString(R.string.wr_route_start_end)).assertExists()
    }

    @Test fun aStayGetsItsOwnMarkUnderStartAndEndAndAStopInTheLegend() {
        // Out to a shop, a stay inside (the turn), and back: the stay is not the end.
        val out = north(10, 40.0)
        val shop = out.last().copy(timeMs = 1_000_000L, untilMs = 1_540_000L)
        val back = out.reversed().drop(1).map { it.copy(lon = it.lon + 3 / 70_000.0) }
        val r = WorkoutRoute(listOf(out.dropLast(1) + shop, listOf(shop) + back))
        val layers = routeLayers(r)
        assertEquals(listOf(RouteLayer.Stay(shop)), layers.filterIsInstance<RouteLayer.Stay>())
        assertTrue(layers.indexOfFirst { it is RouteLayer.Stay } < layers.indexOfFirst { it is RouteLayer.StartEnd })
        assertTrue(routeLayers(r, arrows = false, live = true).none { it is RouteLayer.Stay })
        // A stay at the start or end is that mark only.
        assertTrue(WorkoutRoute(listOf(listOf(shop) + back)).stays().isEmpty())
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        var shown by androidx.compose.runtime.mutableStateOf(r)
        rule.setContent { androidx.compose.material3.MaterialTheme { RouteLegend(shown) } }
        rule.onNodeWithText(ctx.getString(R.string.wr_route_stop)).assertExists()
        shown = WorkoutRoute(listOf(out))
        rule.onNodeWithText(ctx.getString(R.string.wr_route_stop)).assertDoesNotExist()
    }

    @Test fun aTapPicksTheNearestTimedPositionAndShowsItsTime() {
        val pts = List(5) { RoutePoint(51.0 + it * 50 / 111_320.0, -30.0, 1_000_000L + it * 60_000L) }
        val r = WorkoutRoute(listOf(pts))
        val at = { p: RoutePoint -> android.graphics.PointF(0f, ((p.lat - 51.0) * 111_320.0).toFloat()) }
        assertEquals(pts[2], nearestTimed(r, 5f, 104f, 32f, at))
        assertEquals(null, nearestTimed(r, 100f, 104f, 32f, at))
        val utc = java.time.ZoneOffset.UTC
        assertEquals("00:16", routeTime(RoutePoint(0.0, 0.0, 1_000_000L), utc, java.util.Locale.UK, true, "%1\$s to %2\$s"))
        assertEquals("00:16 to 00:25", routeTime(RoutePoint(0.0, 0.0, 1_000_000L, 1_540_000L), utc, java.util.Locale.UK, true, "%1\$s to %2\$s"))
    }

    /** The full screen map's tap follows the route of now, not the one it was made with. */
    @Test fun theTapFollowsTheCurrentRoute() {
        val first = WorkoutRoute(listOf(List(5) { RoutePoint(51.0 + it * 50 / 111_320.0, -30.0, 1_000_000L + it * 60_000L) }))
        val later = WorkoutRoute(listOf(List(9) { RoutePoint(51.0 + it * 50 / 111_320.0, -30.0, 2_000_000L + it * 60_000L) }))
        var shown = first
        val tap = TapOverlay({ shown }) {}
        val at = { p: RoutePoint -> android.graphics.PointF(0f, ((p.lat - 51.0) * 111_320.0).toFloat()) }
        assertEquals(null, tap.nearest(0f, 400f, 32f, at))
        shown = later
        assertEquals(later.points[8], tap.nearest(0f, 400f, 32f, at))
        assertEquals(2_000_000L, tap.nearest(0f, 0f, 32f, at)?.timeMs)
    }

    @Test fun tilesAreEnlargedByAWholeNumberAtMostTwo() {
        assertEquals(2f, tileScale(2.625f))
        assertEquals(2f, tileScale(3.5f))
        assertEquals(1f, tileScale(1.5f))
        assertEquals(1f, tileScale(0.75f))
    }

    @Test fun theCardMapOpensFullScreenWithTheSameLegendAndBack() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val r = WorkoutRoute(listOf(north(10, 40.0)))
        var opened by androidx.compose.runtime.mutableStateOf(false)
        rule.setContent {
            androidx.compose.material3.MaterialTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalRouteMap provides { rt, m -> RouteSketch(rt, m) },
                    LocalFullRouteMap provides { rt, p, _, m -> RouteSketch(rt, m, picked = p) },
                ) {
                    if (opened) RouteFullContent(r, java.time.ZoneOffset.UTC, hour24 = true) else RouteCardContent(r, onOpen = { opened = true })
                }
            }
        }
        rule.onNodeWithTag(ROUTE_MAP_OPEN_TAG).performClick()
        rule.onNodeWithTag(ROUTE_FULL_PAGE_TAG).assertExists()
        rule.onNodeWithText(ctx.getString(R.string.wr_route_start)).assertExists()
        rule.onNodeWithText(ctx.getString(R.string.wr_attribution)).assertExists()
        rule.onNodeWithTag(ROUTE_FULL_PAGE_TAG).assertExists()
    }
}
