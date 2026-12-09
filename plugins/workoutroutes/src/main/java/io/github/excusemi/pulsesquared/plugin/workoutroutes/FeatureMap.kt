package io.github.excusemi.pulsesquared.plugin.workoutroutes

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Typeface
import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
import kotlin.math.cos
import kotlin.math.hypot

/** A pin on the map: one position. */
data class MapPin(val lat: Double, val lon: Double)

/** A place on the map: its circle and its name, shown next to its mark. */
data class MapPlace(val area: MapArea, val name: String)

/**
 * The map's colours: [place] the places' marks, [pin] the waypoints', [surface] the rings and the labels' ground, [ink]
 * the labels' text. A dark [surface] dims the tiles instead of lightening them.
 */
data class FeatureInks(val place: Color, val pin: Color, val surface: Color, val ink: Color) {
    val dark: Boolean get() = surface.luminance() < 0.5f
}

/** The box around circles and pins, in degrees; a lone pin gets [MIN_M] metres around it. Pure. */
data class FeatureBox(val north: Double, val south: Double, val east: Double, val west: Double) {
    val midLat get() = (north + south) / 2
    val midLon get() = (east + west) / 2

    companion object {
        const val MIN_M = 300.0

        fun of(areas: List<MapArea>, pins: List<MapPin>): FeatureBox? {
            if (areas.isEmpty() && pins.isEmpty()) return null
            fun dLat(m: Double) = m / 111_320.0
            fun dLon(m: Double, lat: Double) = dLat(m) / cos(Math.toRadians(lat)).coerceAtLeast(0.01)
            val parts = areas.map { a -> FeatureBox(a.lat + dLat(a.radiusM.toDouble()), a.lat - dLat(a.radiusM.toDouble()), a.lon + dLon(a.radiusM.toDouble(), a.lat), a.lon - dLon(a.radiusM.toDouble(), a.lat)) } +
                pins.map { FeatureBox(it.lat, it.lat, it.lon, it.lon) }
            val box = FeatureBox(parts.maxOf { it.north }, parts.minOf { it.south }, parts.maxOf { it.east }, parts.minOf { it.west })
            // Never closer than a street's width around: one pin alone is shown with its neighbourhood.
            val padLat = ((dLat(MIN_M) * 2 - (box.north - box.south)) / 2).coerceAtLeast(0.0)
            val padLon = ((dLon(MIN_M, box.midLat) * 2 - (box.east - box.west)) / 2).coerceAtLeast(0.0)
            return FeatureBox(box.north + padLat, box.south - padLat, box.east + padLon, box.west - padLon)
        }
    }
}

/** A place as drawn: its middle on screen and its circle's radius at this zoom, in px. */
data class PlaceSpot(val x: Float, val y: Float, val radiusPx: Float)

/** A label's box on screen, in px. */
data class LabelBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun hits(o: LabelBox) = left < o.right && o.left < right && top < o.bottom && o.top < bottom
    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
}

/**
 * Where the places' marks and names go, in px at [density]. Pure. A circle smaller than [DOT_DP] on screen is a
 * filled dot of that size instead, so a place far out still shows; a larger one is its real circle with a small dot
 * in its middle. A name sits right of its dot, else left of it; it is left out where it would cover an earlier
 * name or another dot, or leave the view.
 */
object FeatureMarks {
    const val DOT_DP = 7f
    const val CENTRE_DP = 3.5f
    const val GAP_DP = 4f
    const val TOUCH_DP = 22f

    fun circleShown(s: PlaceSpot, density: Float) = s.radiusPx >= DOT_DP * density

    /** The dot's radius: full size while the circle is too small to show, small in the middle of a shown circle. */
    fun dotRadius(s: PlaceSpot, density: Float) = (if (circleShown(s, density)) CENTRE_DP else DOT_DP) * density

    /** Each name's box ([sizes]: its pill's width and height), or null where it is left out. */
    fun labels(spots: List<PlaceSpot>, sizes: List<Size>, width: Float, height: Float, density: Float): List<LabelBox?> {
        val dots = spots.map { s -> dotRadius(s, density).let { r -> LabelBox(s.x - r, s.y - r, s.x + r, s.y + r) } }
        val placed = mutableListOf<LabelBox>()
        return spots.mapIndexed { i, s ->
            val (w, h) = sizes[i].width to sizes[i].height
            val off = dotRadius(s, density) + GAP_DP * density
            val top = s.y - h / 2
            listOf(LabelBox(s.x + off, top, s.x + off + w, top + h), LabelBox(s.x - off - w, top, s.x - off, top + h)).firstOrNull { b ->
                b.left >= 0 && b.top >= 0 && b.right <= width && b.bottom <= height &&
                    placed.none { it.hits(b) } && dots.withIndex().none { (j, d) -> j != i && d.hits(b) }
            }?.also { placed += it }
        }
    }

    /** The place a tap at ([x], [y]) opens: the nearest dot within reach, else the smallest shown circle around it, else a name. */
    fun hit(spots: List<PlaceSpot>, labels: List<LabelBox?>, x: Float, y: Float, density: Float): Int? {
        val reach = TOUCH_DP * density
        spots.withIndex().map { (i, s) -> i to hypot(s.x - x, s.y - y) }.filter { it.second <= reach }.minByOrNull { it.second }?.let { return it.first }
        labels.indexOfFirst { it?.contains(x, y) == true }.takeIf { it >= 0 }?.let { return it }
        return spots.withIndex().filter { (_, s) -> circleShown(s, density) && hypot(s.x - x, s.y - y) <= s.radiusPx }.minByOrNull { it.value.radiusPx }?.index
    }

    /**
     * The tiles' colour filter, a 4x5 colour matrix: mostly grey and lighter on a light page, mostly grey and dimmer on a
     * dark one, so the marks stand out.
     */
    fun muteMatrix(dark: Boolean): FloatArray {
        val sat = if (dark) 0.25f else 0.3f
        // Lighten: towards white by a third. Dim: to well under half.
        val scale = if (dark) 0.42f else 0.66f
        val add = if (dark) 0f else 255f * 0.34f
        val (r, g, b) = Triple(0.213f, 0.715f, 0.072f)
        fun row(c: Int) = FloatArray(5) { k ->
            when (k) {
                0 -> (r * (1 - sat) + if (c == 0) sat else 0f) * scale
                1 -> (g * (1 - sat) + if (c == 1) sat else 0f) * scale
                2 -> (b * (1 - sat) + if (c == 2) sat else 0f) * scale
                3 -> 0f
                else -> add
            }
        }
        return row(0) + row(1) + row(2) + floatArrayOf(0f, 0f, 0f, 1f, 0f)
    }

    /** [argb] through [m] (see [muteMatrix]). */
    fun filter(argb: Int, m: FloatArray): Int {
        val c = floatArrayOf((argb shr 16 and 0xFF).toFloat(), (argb shr 8 and 0xFF).toFloat(), (argb and 0xFF).toFloat(), (argb ushr 24).toFloat())
        fun ch(i: Int) = (m[i * 5] * c[0] + m[i * 5 + 1] * c[1] + m[i * 5 + 2] * c[2] + m[i * 5 + 3] * c[3] + m[i * 5 + 4]).toInt().coerceIn(0, 255)
        return (ch(3) shl 24) or (ch(0) shl 16) or (ch(1) shl 8) or ch(2)
    }
}

/**
 * How places and pins are drawn together: OpenStreetMap in the app, a plain ground with the same marks where no map view
 * runs (tests, previews). Arguments: the places, the pins, the colours, a tap on a place (its index), the modifier.
 */
val LocalFeatureMap = staticCompositionLocalOf<@Composable (List<MapPlace>, List<MapPin>, FeatureInks, (Int) -> Unit, Modifier) -> Unit> {
    { places, pins, inks, onPlace, modifier ->
        if (LocalInspectionMode.current) FeatureSketch(places, pins, inks, onPlace, modifier) else OsmFeatureMap(places, pins, inks, onPlace, modifier)
    }
}

/** Places and pins on one map with the attribution on it, fitted to all of them; pan and pinch zoom; a tap on a place opens it. */
@Composable
fun FeatureMapContent(places: List<MapPlace>, pins: List<MapPin>, inks: FeatureInks, onPlace: (Int) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier) {
        LocalFeatureMap.current(places, pins, inks, onPlace, Modifier.matchParentSize())
        Attribution(Modifier.align(Alignment.BottomEnd))
    }
}

/** The tiles' stand-in in a sketch: a light ground, muted like the tiles. */
private const val SKETCH_GROUND = 0xFFEDEBE6.toInt()

/** The marks without tiles on a plain ground: for tests and previews. */
@Composable
fun FeatureSketch(places: List<MapPlace>, pins: List<MapPin>, inks: FeatureInks, onPlace: (Int) -> Unit, modifier: Modifier) {
    val density = LocalDensity.current
    val painter = FeaturePainter(density.density, density.fontScale)
    val tap = rememberUpdatedState(onPlace)
    val ground = Color(FeatureMarks.filter(SKETCH_GROUND, FeatureMarks.muteMatrix(inks.dark)))
    // The same small projection for drawing and for taps.
    fun layout(size: Size): Pair<List<PlaceSpot>, List<Pair<Float, Float>>>? {
        val box = FeatureBox.of(places.map { it.area }, pins) ?: return null
        val k = cos(Math.toRadians(box.midLat))
        val pad = 24 * density.density
        val w = ((box.east - box.west) * k).coerceAtLeast(1e-9)
        val h = (box.north - box.south).coerceAtLeast(1e-9)
        val scale = minOf((size.width - 2 * pad) / w, (size.height - 2 * pad) / h)
        val ox = (size.width - w * scale) / 2
        val oy = (size.height - h * scale) / 2
        fun at(lat: Double, lon: Double) = (ox + (lon - box.west) * k * scale).toFloat() to (oy + (box.north - lat) * scale).toFloat()
        return places.map { p -> at(p.area.lat, p.area.lon).let { (x, y) -> PlaceSpot(x, y, (p.area.radiusM / 111_320.0 * scale).toFloat()) } } to
            pins.map { at(it.lat, it.lon) }
    }
    Canvas(modifier.background(ground).pointerInput(places, pins) {
        detectTapGestures { o ->
            val (spots, _) = layout(Size(size.width.toFloat(), size.height.toFloat())) ?: return@detectTapGestures
            FeatureMarks.hit(spots, painter.labels(spots, places.map { it.name }, size.width.toFloat(), size.height.toFloat()), o.x, o.y, density.density)?.let { tap.value(it) }
        }
    }) {
        val (spots, pts) = layout(size) ?: return@Canvas
        drawIntoCanvas { painter.draw(it.nativeCanvas, spots, places.map { p -> p.name }, pts, inks.argb(), size.width, size.height) }
    }
}

/** The colours as Android colours, for the painter. */
private data class Argb(val place: Int, val pin: Int, val surface: Int, val ink: Int)

private fun FeatureInks.argb() = Argb(place.toArgb(), pin.toArgb(), surface.toArgb(), ink.toArgb())

/** Draws the places (circles or dots, names on pills) and the pins on an Android canvas, in map and sketch alike. */
private class FeaturePainter(val density: Float, fontScale: Float) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = 12f * density * fontScale
    }
    private val path = android.graphics.Path()
    private val padX = 6 * density
    private val padY = 3 * density

    fun labels(spots: List<PlaceSpot>, names: List<String>, width: Float, height: Float): List<LabelBox?> {
        val fm = text.fontMetrics
        val h = fm.descent - fm.ascent + 2 * padY
        return FeatureMarks.labels(spots, names.map { Size(if (it.isBlank()) 0f else text.measureText(it) + 2 * padX, h) }, width, height, density)
            .mapIndexed { i, b -> b?.takeIf { names[i].isNotBlank() } }
    }

    fun draw(canvas: android.graphics.Canvas, spots: List<PlaceSpot>, names: List<String>, pins: List<Pair<Float, Float>>, c: Argb, width: Float, height: Float) {
        // Bottom to top: the shown circles, the waypoints' pins, the places' dots, the names.
        spots.filter { FeatureMarks.circleShown(it, density) }.forEach { s ->
            paint.style = Paint.Style.FILL
            paint.color = c.place
            paint.alpha = (FEATURE_FILL * 255).toInt()
            canvas.drawCircle(s.x, s.y, s.radiusPx, paint)
            paint.alpha = 255
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2 * density
            canvas.drawCircle(s.x, s.y, s.radiusPx, paint)
        }
        paint.style = Paint.Style.FILL
        pins.forEach { (x, y) -> drawPin(canvas, x, y, c) }
        spots.forEach { s ->
            val r = FeatureMarks.dotRadius(s, density)
            paint.color = c.surface
            canvas.drawCircle(s.x, s.y, r + 2 * density, paint)
            paint.color = c.place
            canvas.drawCircle(s.x, s.y, r, paint)
        }
        val fm = text.fontMetrics
        labels(spots, names, width, height).forEachIndexed { i, b ->
            if (b == null) return@forEachIndexed
            paint.color = c.surface
            paint.alpha = (0.92f * 255).toInt()
            val rr = (b.bottom - b.top) / 2
            canvas.drawRoundRect(b.left, b.top, b.right, b.bottom, rr, rr, paint)
            // A faint edge in the ink, so a light pill still reads on light tiles.
            paint.color = c.ink
            paint.alpha = (0.16f * 255).toInt()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = density
            canvas.drawRoundRect(b.left, b.top, b.right, b.bottom, rr, rr, paint)
            paint.style = Paint.Style.FILL
            paint.alpha = 255
            text.color = c.ink
            canvas.drawText(names[i], b.left + padX, b.top + padY - fm.ascent, text)
        }
    }

    /** A pin whose point is at ([x], [y]): a round head on a short point, with a light ring and dot so it reads on any tile. */
    private fun drawPin(canvas: android.graphics.Canvas, x: Float, y: Float, c: Argb) {
        val d = density
        val hy = y - 14 * d
        path.reset()
        path.moveTo(x, y); path.lineTo(x - 6 * d, hy + 3 * d); path.lineTo(x + 6 * d, hy + 3 * d); path.close()
        paint.color = c.pin
        canvas.drawPath(path, paint)
        paint.color = c.surface
        canvas.drawCircle(x, hy, 8.5f * d, paint)
        paint.color = c.pin
        canvas.drawCircle(x, hy, 7 * d, paint)
        paint.color = c.surface
        canvas.drawCircle(x, hy, 2.5f * d, paint)
    }
}

private const val FEATURE_FILL = 0.18f

@Composable
private fun OsmFeatureMap(places: List<MapPlace>, pins: List<MapPin>, inks: FeatureInks, onPlace: (Int) -> Unit, modifier: Modifier) {
    val tap = rememberUpdatedState(onPlace)
    val fontScale = LocalDensity.current.fontScale
    AndroidView(
        factory = { ctx ->
            newMap(ctx, interactive = true).apply {
                overlays += FeatureOverlay(FeaturePainter(resources.displayMetrics.density, fontScale)) { tap.value(it) }
            }
        },
        update = { map ->
            val o = map.overlays.filterIsInstance<FeatureOverlay>().first()
            o.places = places; o.pins = pins; o.inks = inks.argb()
            map.overlayManager.tilesOverlay.setColorFilter(ColorMatrixColorFilter(ColorMatrix(FeatureMarks.muteMatrix(inks.dark))))
            // Fitted again only when what is on it changed, so a pan or zoom of the person stays.
            val key = places.map { it.area } to pins
            if (map.tag != key) {
                map.tag = key
                FeatureBox.of(places.map { it.area }, pins)?.let { box ->
                    if (map.width > 0 && map.height > 0) fit(map, box) else map.addOnFirstLayoutListener { _, _, _, _, _ -> fit(map, box) }
                }
            }
            map.invalidate()
        },
        onRelease = { it.onDetach() },
        modifier = modifier,
    )
}

/**
 * The camera on [box] at the closest whole zoom level (crisp tiles) that still shows it with a dot's room around it;
 * names that would leave the view go to the other side of their dot or are left out.
 */
private fun fit(map: MapView, box: FeatureBox) {
    val pad = (16 * map.resources.displayMetrics.density).toInt()
    val b = BoundingBox(box.north, box.east, box.south, box.west)
    val z = MapView.getTileSystem().getBoundingBoxZoom(b, (map.width - 2 * pad).coerceAtLeast(1), (map.height - 2 * pad).coerceAtLeast(1))
        .let { if (it.isFinite()) kotlin.math.floor(it) else 15.0 }
    map.controller.setZoom(z.coerceIn(map.minZoomLevel, MAX_ZOOM - 1))
    map.controller.setCenter(GeoPoint(box.midLat, box.midLon))
}

/** The places and the pins, drawn at their places on the map; a tap on a place's mark, circle or name calls [onPlace]. */
private class FeatureOverlay(val painter: FeaturePainter, val onPlace: (Int) -> Unit) : Overlay() {
    var places: List<MapPlace> = emptyList()
    var pins: List<MapPin> = emptyList()
    var inks = Argb(0, 0, 0, 0)
    private val pt = android.graphics.Point()

    private fun spots(projection: Projection) = places.map { p ->
        projection.toPixels(GeoPoint(p.area.lat, p.area.lon), pt)
        PlaceSpot(pt.x.toFloat(), pt.y.toFloat(), projection.metersToPixels(p.area.radiusM.toFloat(), p.area.lat, projection.zoomLevel))
    }

    override fun draw(canvas: android.graphics.Canvas, projection: Projection) {
        val pts = pins.map { p -> projection.toPixels(GeoPoint(p.lat, p.lon), pt); pt.x.toFloat() to pt.y.toFloat() }
        painter.draw(canvas, spots(projection), places.map { it.name }, pts, inks, projection.intrinsicScreenRect.width().toFloat(), projection.intrinsicScreenRect.height().toFloat())
    }

    override fun onSingleTapConfirmed(e: MotionEvent, mapView: MapView): Boolean {
        val p = mapView.projection
        val spots = spots(p)
        val labels = painter.labels(spots, places.map { it.name }, mapView.width.toFloat(), mapView.height.toFloat())
        val i = FeatureMarks.hit(spots, labels, e.x, e.y, painter.density) ?: return false
        onPlace(i)
        return true
    }
}
