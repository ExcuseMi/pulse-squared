package io.github.excusemi.pulsesquared.plugin.workoutroutes

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
import kotlin.math.cos

/** A circle on the map: its middle and its radius in metres. */
data class MapArea(val lat: Double, val lon: Double, val radiusM: Int)

/**
 * How an area is drawn: OpenStreetMap in the app, a plain ground with the circle where no map view runs (tests,
 * previews). [color] the circle's; the callback gets the map's new middle after a drag.
 */
val LocalAreaMap = staticCompositionLocalOf<@Composable (MapArea, Color, (Double, Double) -> Unit, Modifier) -> Unit> {
    { area, color, onMove, modifier -> if (LocalInspectionMode.current) AreaSketch(color, modifier) else OsmAreaMap(area, color, onMove, modifier) }
}

/**
 * An area on the map with the attribution on it. The circle stays in the middle; dragging the map moves the area's
 * middle ([onMove], each step of the drag). A pinch zooms; a new radius fits the circle again.
 */
@Composable
fun AreaMapContent(area: MapArea, color: Color, onMove: (Double, Double) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier) {
        LocalAreaMap.current(area, color, onMove, Modifier.matchParentSize())
        Attribution(Modifier.align(Alignment.BottomEnd))
    }
}

/** The area without tiles: the circle in the middle of a plain light ground, for tests and previews. */
@Composable
fun AreaSketch(color: Color, modifier: Modifier) {
    Canvas(modifier.background(Color(0xFFEDEBE6))) {
        val r = minOf(size.width, size.height) * 0.32f
        drawCircle(color.copy(alpha = FILL_ALPHA), r)
        drawCircle(color, r, style = Stroke(2.dp.toPx()))
        drawCircle(color, 4.dp.toPx(), Offset(size.width / 2, size.height / 2))
    }
}

private const val FILL_ALPHA = 0.18f

/** What an area map keeps: the radius it was last fitted to, the middle it last reported or was set to. */
private class AreaState(var fittedRadius: Int = -1, var lat: Double = Double.NaN, var lon: Double = Double.NaN)

@Composable
private fun OsmAreaMap(area: MapArea, color: Color, onMove: (Double, Double) -> Unit, modifier: Modifier) {
    val move = rememberUpdatedState(onMove)
    val radius = rememberUpdatedState(area.radiusM)
    AndroidView(
        factory = { ctx ->
            newMap(ctx).apply {
                val state = AreaState()
                tag = state
                overlays += CircleOverlay({ radius.value }, color.toArgb(), resources.displayMetrics.density)
                addMapListener(object : MapListener {
                    override fun onScroll(event: ScrollEvent?): Boolean {
                        val c = mapCenter
                        // Only a move of the map itself: not the middle set from the page (Use my location, an address).
                        if (!near(c.latitude, state.lat) || !near(c.longitude, state.lon)) {
                            state.lat = c.latitude; state.lon = c.longitude
                            move.value(c.latitude, c.longitude)
                        }
                        return false
                    }
                    override fun onZoom(event: ZoomEvent?) = false
                })
            }
        },
        update = { map -> showArea(map, area, color) },
        onRelease = { it.onDetach() },
        modifier = modifier,
    )
}

// About a metre: below it the map only rounds its own middle, no move by the person.
private fun near(a: Double, b: Double) = !b.isNaN() && kotlin.math.abs(a - b) < 1e-5

private fun showArea(map: MapView, area: MapArea, color: Color) {
    val state = map.tag as AreaState
    map.overlays.filterIsInstance<CircleOverlay>().forEach { it.color = color.toArgb() }
    if (!near(area.lat, state.lat) || !near(area.lon, state.lon)) {
        state.lat = area.lat; state.lon = area.lon
        map.controller.setCenter(GeoPoint(area.lat, area.lon))
    }
    if (state.fittedRadius != area.radiusM) {
        state.fittedRadius = area.radiusM
        if (map.width > 0 && map.height > 0) fitToArea(map, area) else map.addOnFirstLayoutListener { _, _, _, _, _ -> fitToArea(map, area) }
    }
    map.invalidate()
}

/** The zoom at which the whole circle shows with room around it, at a whole level (crisp tiles). */
private fun fitToArea(map: MapView, area: MapArea) {
    val dLat = area.radiusM * 1.4 / 111_320.0
    val dLon = dLat / cos(Math.toRadians(area.lat)).coerceAtLeast(0.01)
    val box = BoundingBox(area.lat + dLat, area.lon + dLon, area.lat - dLat, area.lon - dLon)
    val z = MapView.getTileSystem().getBoundingBoxZoom(box, map.width.coerceAtLeast(1), map.height.coerceAtLeast(1))
        .let { if (it.isFinite()) kotlin.math.floor(it) else 15.0 }
    map.controller.setZoom(z.coerceIn(map.minZoomLevel, MAX_ZOOM))
    map.controller.setCenter(GeoPoint(area.lat, area.lon))
}

/** The circle around the map's middle (where the area's middle is while the map moves), [radius] metres, and a dot in it. */
private class CircleOverlay(val radius: () -> Int, var color: Int, val density: Float) : Overlay() {
    private val pt = android.graphics.Point()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: android.graphics.Canvas, projection: Projection) {
        val c = projection.currentCenter
        projection.toPixels(GeoPoint(c.latitude, c.longitude), pt)
        val r = projection.metersToPixels(radius().toFloat(), c.latitude, projection.zoomLevel)
        paint.color = color
        paint.style = Paint.Style.FILL
        paint.alpha = (FILL_ALPHA * 255).toInt()
        canvas.drawCircle(pt.x.toFloat(), pt.y.toFloat(), r, paint)
        paint.alpha = 255
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2 * density
        canvas.drawCircle(pt.x.toFloat(), pt.y.toFloat(), r, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(pt.x.toFloat(), pt.y.toFloat(), 4 * density, paint)
    }
}
