package io.github.excusemi.pulsesquared.plugin.workoutroutes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PointF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.luminance
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline
import java.io.File
import kotlin.math.cos

const val ROUTE_MAP_TAG = "workout-route-map"

/**
 * How a route is drawn: the OpenStreetMap view in the app, a plain sketch where no map view can run (tests, previews).
 * The card's map: still, fitted to the route.
 */
val LocalRouteMap = staticCompositionLocalOf<@Composable (WorkoutRoute, Modifier) -> Unit> {
    { route, modifier -> if (LocalInspectionMode.current) RouteSketch(route, modifier) else OsmRouteMap(route, modifier) }
}

/**
 * The full screen map: pan and pinch zoom, [picked] the position whose time shows, [onTap] a tap on the map (the
 * nearest position with a time within reach, or null).
 */
val LocalFullRouteMap = staticCompositionLocalOf<@Composable (WorkoutRoute, RoutePick?, (RoutePoint?) -> Unit, Modifier) -> Unit> {
    { route, picked, onTap, modifier ->
        if (LocalInspectionMode.current) RouteSketch(route, modifier, picked = picked) else OsmRouteMap(route, modifier, interactive = true, picked = picked, onTap = onTap)
    }
}

/** A position picked on the full screen map and its time as shown ("10:47", a stay "10:47 to 10:56"). */
data class RoutePick(val at: RoutePoint, val label: String)

const val ROUTE_MAP_OPEN_TAG = "workout-route-map-open"
const val ROUTE_FULL_PAGE_TAG = "workout-route-full"

/**
 * The route card's content (the host draws the card and its title): the map (tiles fetched only while it shows; still:
 * no drag or zoom in the card, always fitted to the route), the attribution on it, the legend under it. A tap opens the
 * map full screen ([onOpen]).
 */
@Composable
fun RouteCardContent(route: WorkoutRoute, onOpen: (() -> Unit)? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().height(240.dp).clip(RoundedCornerShape(12.dp)).testTag(ROUTE_MAP_TAG)) {
            LocalRouteMap.current(route, Modifier.matchParentSize())
            Attribution(Modifier.align(Alignment.BottomEnd))
            // Over the map, so the map itself never takes a touch: a tap opens it, a drag scrolls the page.
            val open = stringResource(R.string.wr_route_full)
            if (onOpen != null) Box(Modifier.matchParentSize().testTag(ROUTE_MAP_OPEN_TAG).clickable(onClickLabel = open, onClick = onOpen))
        }
        RouteLegend(route)
    }
}

/** The tile usage policy: the attribution on the map, always visible. */
@Composable
internal fun Attribution(modifier: Modifier) = Text(
    stringResource(R.string.wr_attribution),
    style = MaterialTheme.typography.labelSmall,
    color = Color(0xFF333333),
    modifier = modifier.background(Color.White.copy(alpha = 0.85f)).padding(horizontal = 4.dp, vertical = 1.dp),
)

/** Tests: the full screen map starts with this time picked on it. */
val LocalInitialRoutePick = staticCompositionLocalOf<RoutePick?> { null }

/**
 * The route full screen, under the host's top bar: the same layers, pan and pinch zoom, the legend under it. A tap near
 * the route shows the time it was there (where the positions have one). [zone] and [hour24] (the app's clock; null:
 * the phone's) for the times.
 */
@Composable
fun RouteFullContent(route: WorkoutRoute, zone: java.time.ZoneId, hour24: Boolean? = null) {
    val initial = LocalInitialRoutePick.current
    var picked by androidx.compose.runtime.remember(route) { androidx.compose.runtime.mutableStateOf(initial) }
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val context = androidx.compose.ui.platform.LocalContext.current
    val h24 = hour24 ?: android.text.format.DateFormat.is24HourFormat(context)
    val stay = stringResource(R.string.wr_route_stay)
    val timed = route.points.any { it.timeMs != null }
    Column(Modifier.fillMaxSize().testTag(ROUTE_FULL_PAGE_TAG)) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            LocalFullRouteMap.current(route, picked, { p ->
                picked = p?.timeMs?.let { RoutePick(p, routeTime(p, zone, locale, h24, stay)) }
            }, Modifier.matchParentSize())
            Attribution(Modifier.align(Alignment.BottomEnd))
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RouteLegend(route)
                if (timed) Text(stringResource(R.string.wr_route_tap_time), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The time at [p] in the phone's clock format: "10:47", a stay "10:47 to 10:56" ([stay] the words around the two). */
fun routeTime(p: RoutePoint, zone: java.time.ZoneId, locale: java.util.Locale, hour24: Boolean, stay: String): String {
    val f = java.time.format.DateTimeFormatter.ofPattern(if (hour24) "HH:mm" else "h:mm a", locale)
    fun t(ms: Long) = f.format(java.time.Instant.ofEpochMilli(ms).atZone(zone))
    val from = p.timeMs ?: return ""
    val until = p.untilMs
    return if (until != null && t(until) != t(from)) stay.format(t(from), t(until)) else t(from)
}

/** The position with a time nearest to [x],[y] (pixels, [at] turning a position into pixels) within [reach] pixels; null: none. */
fun nearestTimed(route: WorkoutRoute, x: Float, y: Float, reach: Float, at: (RoutePoint) -> PointF): RoutePoint? =
    route.points.filter { it.timeMs != null }
        .map { it to at(it).let { q -> (q.x - x) * (q.x - x) + (q.y - y) * (q.y - y) } }
        .filter { it.second <= reach * reach }.minByOrNull { it.second }?.first

const val ROUTE_LEGEND_TAG = "workout-route-legend"

/**
 * What the marks mean, each only when the route has it: start and end (one item on a loop or out and back), a stop
 * where the route has a stay, and the dashed No GPS line only where the map draws a gap; drawn as on the map.
 */
@Composable
fun RouteLegend(route: WorkoutRoute) {
    // The marks as on the map; the end in the theme's ink and the edge in the card's colour, so they read on a dark card too.
    val inks = routeInks().copy(end = MaterialTheme.colorScheme.onSurface.toArgb(), edge = MaterialTheme.colorScheme.surface.toArgb())
    val here = RoutePoint(0.0, 0.0)
    Row(Modifier.testTag(ROUTE_LEGEND_TAG), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (route.isLoop()) {
            LegendItem(RouteLayer.StartEnd(here), inks, stringResource(R.string.wr_route_start_end))
        } else {
            LegendItem(RouteLayer.Start(here), inks, stringResource(R.string.wr_route_start))
            LegendItem(RouteLayer.End(here), inks, stringResource(R.string.wr_route_end))
        }
        if (route.stays().isNotEmpty()) LegendItem(RouteLayer.Stay(here), inks, stringResource(R.string.wr_route_stop))
        if (route.hasGaps()) LegendItem(RouteLayer.Join(RoutePoint(0.0, -1.0), RoutePoint(0.0, 1.0)), inks, stringResource(R.string.wr_route_no_gps))
    }
}

@Composable
private fun LegendItem(mark: RouteLayer, inks: RouteInks, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val wide = mark is RouteLayer.Join
        Canvas(Modifier.size(width = if (wide) 22.dp else 20.dp, height = 20.dp)) {
            val c = center
            val half = size.width / 2 - 1.dp.toPx()
            drawIntoCanvas { canvas ->
                drawRouteMark(canvas.nativeCanvas, mark, { p -> PointF(c.x + (p.lon * half).toFloat(), c.y) }, density, inks)
            }
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * The map's colours: the route in the app's walk green (the steps mark of its palette, light or dark), the end in ink
 * and the gaps in grey (the tiles are light in both themes).
 */
@Composable
fun routeInks(): RouteInks {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return RouteInks(line = (if (dark) STEPS_DARK else STEPS_LIGHT).toArgb(), end = INK.toArgb(), join = MUTED.toArgb())
}

/** The app's palette (its validated marks): the walk green of the light and the dark theme, the light theme's ink and muted. */
private val STEPS_LIGHT = Color(0xFF008A17)
private val STEPS_DARK = Color(0xFF0AAC23)
private val INK = Color(0xFF141414)
private val MUTED = Color(0xFF595959)

/**
 * The route on OpenStreetMap tiles (osmdroid), fitted to the route. [interactive] false (the card): still, the touches
 * go to what lies over it; true (full screen): pan and pinch zoom, a tap reports the nearest timed position ([onTap])
 * and [picked] shows its time.
 */
@Composable
private fun OsmRouteMap(route: WorkoutRoute, modifier: Modifier, interactive: Boolean = false, picked: RoutePick? = null, onTap: (RoutePoint?) -> Unit = {}) {
    val inks = routeInks()
    val tap = androidx.compose.runtime.rememberUpdatedState(onTap)
    // The tap asks the route of now: a new read while the page is open gives a new route, not a map made once.
    val current = androidx.compose.runtime.rememberUpdatedState(route)
    AndroidView(
        factory = { ctx -> newMap(ctx, interactive).also { m -> if (interactive) m.overlays += TapOverlay({ current.value }) { p -> tap.value(p) } } },
        update = { map -> draw(map, route, inks, picked) },
        onRelease = { it.onDetach() },
        modifier = modifier,
    )
}

/** osmdroid's settings for this app: a user agent naming the app (tile usage policy), a small cache in the app's own cache folder. */
private fun configure(ctx: Context) {
    Configuration.getInstance().apply {
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0"
        userAgentValue = "PulseSquared/$version (Android; ${ctx.packageName})"
        val base = File(ctx.cacheDir, "osmdroid")
        osmdroidBasePath = base
        osmdroidTileCache = File(base, "tiles")
        tileFileSystemCacheMaxBytes = 40L * 1024 * 1024
        tileFileSystemCacheTrimBytes = 30L * 1024 * 1024
    }
}

/**
 * How much a 256 px tile is enlarged on a screen of [density]: a whole number, at most 2. Scaled by the full density
 * (2.6 on many phones) and at a zoom between two levels, a tile was stretched up to 5 times and looked blurred; now 2
 * at a whole zoom level, the street names still readable. Smaller tiles mean a few more of them (cached as before).
 */
fun tileScale(density: Float): Float = kotlin.math.floor(density).coerceIn(1f, 2f)

/** OpenStreetMap's standard tiles go to this zoom level. */
internal const val MAX_ZOOM = 19.0

@SuppressLint("ClickableViewAccessibility")
internal fun newMap(ctx: Context, interactive: Boolean = true): MapView {
    configure(ctx)
    return MapView(ctx).apply {
        setTileSource(TileSourceFactory.MAPNIK)
        isTilesScaledToDpi = false
        setTilesScaleFactor(tileScale(resources.displayMetrics.density))
        // Whole zoom levels only, so the tiles are never stretched between two levels (also after a pinch).
        setZoomRounding(true)
        setMultiTouchControls(interactive)
        setFlingEnabled(interactive)
        zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        isVerticalMapRepetitionEnabled = false
        minZoomLevel = 3.0
        maxZoomLevel = MAX_ZOOM
        if (interactive) {
            // A drag moves the map, not the page around it.
            setOnTouchListener { v, _ -> v.parent?.requestDisallowInterceptTouchEvent(true); false }
        } else {
            setOnTouchListener { _, _ -> true }
            isClickable = false
        }
    }
}

/** The camera on the whole route with [padPx] around it, at a whole zoom level (crisp tiles); the route's middle in the middle. */
private fun fitToRoute(map: MapView, route: WorkoutRoute, padPx: Int) {
    val points = route.points.map { GeoPoint(it.lat, it.lon) }
    val box = BoundingBox.fromGeoPointsSafe(points)
    val w = (map.width - 2 * padPx).coerceAtLeast(1)
    val h = (map.height - 2 * padPx).coerceAtLeast(1)
    val z = MapView.getTileSystem().getBoundingBoxZoom(box, w, h).let { if (it.isFinite()) kotlin.math.floor(it) else MAX_ZOOM - 1 }
    map.controller.setZoom(z.coerceIn(map.minZoomLevel, MAX_ZOOM - 1))
    map.controller.setCenter(box.centerWithDateLine)
}

private fun draw(map: MapView, route: WorkoutRoute, inks: RouteInks, picked: RoutePick? = null) {
    val px = map.resources.displayMetrics.density
    val tap = map.overlays.filterIsInstance<TapOverlay>()
    val fitted = map.tag == route
    map.overlays.clear()
    // In order, bottom to top: the dashed gaps, the stretches, then the chevrons and the start and end marks on top.
    var marks: MarksOverlay? = null
    for (layer in routeLayers(route) + listOfNotNull(picked?.let { RouteLayer.Picked(it.at, it.label) })) {
        if (layer is RouteLayer.Line) {
            marks = null
            map.overlays += line(map, layer.points, inks.line, px)
        } else {
            val m = marks ?: MarksOverlay(inks, px).also { marks = it; map.overlays += it }
            m.layers += layer
        }
    }
    // The tap on top: it is asked first (a line would take a tap on it for its own bubble).
    map.overlays += tap
    // Fitted once per route: a tap that picks a time does not move the camera back.
    if (!fitted) {
        map.tag = route
        val pad = (28 * px).toInt()
        if (map.width > 0 && map.height > 0) fitToRoute(map, route, pad) else map.addOnFirstLayoutListener { _, _, _, _, _ -> fitToRoute(map, route, pad) }
    }
    map.invalidate()
}

/** A single tap on the full screen map: the nearest position with a time within 32 dp, or null (the time goes away). */
/** The full screen map's tap: the nearest timed position of the route shown now ([route] is asked at each tap). */
internal class TapOverlay(val route: () -> WorkoutRoute, val onTap: (RoutePoint?) -> Unit) : Overlay() {
    override fun onSingleTapConfirmed(e: android.view.MotionEvent, mapView: MapView): Boolean {
        val pt = android.graphics.Point()
        val reach = 32 * mapView.resources.displayMetrics.density
        val proj = mapView.projection
        onTap(nearest(e.x, e.y, reach) { p -> proj.toPixels(GeoPoint(p.lat, p.lon), pt); PointF(pt.x.toFloat(), pt.y.toFloat()) })
        return true
    }

    fun nearest(x: Float, y: Float, reach: Float, at: (RoutePoint) -> PointF): RoutePoint? = nearestTimed(route(), x, y, reach, at)
}

/** One stretch: the solid line in the walk's green. */
private fun line(map: MapView, points: List<RoutePoint>, color: Int, px: Float) = Polyline(map).apply {
    setPoints(points.map { GeoPoint(it.lat, it.lon) })
    outlinePaint.color = color
    outlinePaint.strokeWidth = 6 * px
    outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
    outlinePaint.strokeJoin = android.graphics.Paint.Join.ROUND
    infoWindow = null
}

/** The marks of a route (gaps, chevrons, stays, start, end) drawn straight on the map's canvas, in dp, at the map's projection. */
private class MarksOverlay(val inks: RouteInks, val density: Float, val layers: MutableList<RouteLayer> = mutableListOf()) : Overlay() {
    private val pt = android.graphics.Point()
    override fun draw(canvas: android.graphics.Canvas, projection: Projection) {
        val at = { p: RoutePoint -> projection.toPixels(GeoPoint(p.lat, p.lon), pt); PointF(pt.x.toFloat(), pt.y.toFloat()) }
        layers.forEach { drawRouteMark(canvas, it, at, density, inks) }
    }
}

/** The route without tiles, on a plain light ground: for tests and previews (no map view runs there). Same layers as the map. */
@Composable
fun RouteSketch(route: WorkoutRoute, modifier: Modifier, live: Boolean = false, picked: RoutePick? = null) {
    val inks = routeInks()
    Canvas(modifier.background(Color(0xFFEDEBE6))) {
        val pts = route.points
        val midLat = Math.toRadians((pts.minOf { it.lat } + pts.maxOf { it.lat }) / 2)
        fun x(p: RoutePoint) = p.lon * cos(midLat)
        val minX = pts.minOf(::x); val maxX = pts.maxOf(::x)
        val minY = pts.minOf { it.lat }; val maxY = pts.maxOf { it.lat }
        val pad = 24.dp.toPx()
        val scale = minOf((size.width - 2 * pad) / (maxX - minX).coerceAtLeast(1e-9), (size.height - 2 * pad) / (maxY - minY).coerceAtLeast(1e-9))
        val ox = (size.width - (maxX - minX) * scale) / 2
        val oy = (size.height - (maxY - minY) * scale) / 2
        fun at(p: RoutePoint) = Offset((ox + (x(p) - minX) * scale).toFloat(), (oy + (maxY - p.lat) * scale).toFloat())
        drawIntoCanvas { canvas ->
            for (layer in routeLayers(route, arrows = !live, live = live) + listOfNotNull(picked?.let { RouteLayer.Picked(it.at, it.label) })) {
                if (layer is RouteLayer.Line) {
                    val path = Path().apply { moveTo(at(layer.points.first()).x, at(layer.points.first()).y); layer.points.drop(1).forEach { lineTo(at(it).x, at(it).y) } }
                    drawPath(path, Color(inks.line), style = Stroke(6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                } else {
                    drawRouteMark(canvas.nativeCanvas, layer, { p -> at(p).let { PointF(it.x, it.y) } }, density, inks)
                }
            }
        }
    }
}

/**
 * How the live route is drawn: OpenStreetMap in the app, the sketch in tests and previews. [follow]: the camera keeps
 * the dot in the middle; [onPanned]: the user moved the map (following stops).
 */
val LocalLiveRouteMap = staticCompositionLocalOf<@Composable (LiveRoute, Boolean, () -> Unit, Modifier) -> Unit> {
    { route, follow, onPanned, modifier ->
        if (LocalInspectionMode.current) route.drawn()?.let { RouteSketch(it, modifier, live = true) } else OsmLiveMap(route, follow, onPanned, modifier)
    }
}

/** What a live map keeps between updates: its lines and the marks under and over them, changed in place. */
private class LiveLayers(val under: MarksOverlay, val over: MarksOverlay, val lines: MutableList<Polyline> = mutableListOf(), var centred: Boolean = false)

@SuppressLint("ClickableViewAccessibility")
@Composable
private fun OsmLiveMap(route: LiveRoute, follow: Boolean, onPanned: () -> Unit, modifier: Modifier) {
    val inks = routeInks()
    val panned = androidx.compose.runtime.rememberUpdatedState(onPanned)
    AndroidView(
        factory = { ctx ->
            newMap(ctx).apply {
                val px = resources.displayMetrics.density
                tag = LiveLayers(MarksOverlay(inks, px), MarksOverlay(inks, px)).also { overlays += it.under; overlays += it.over }
                controller.setZoom(16.0)
                // A drag or a pinch is the user's: the camera stops following.
                setOnTouchListener { v, e ->
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    if (e.actionMasked == android.view.MotionEvent.ACTION_MOVE) panned.value()
                    false
                }
            }
        },
        update = { map -> drawLive(map, route, follow, inks) },
        onRelease = { it.onDetach() },
        modifier = modifier,
    )
}

private fun drawLive(map: MapView, route: LiveRoute, follow: Boolean, inks: RouteInks) {
    val layers = map.tag as LiveLayers
    val drawn = route.drawn() ?: return
    val px = map.resources.displayMetrics.density
    // Only the lines that changed get new points: a new stretch adds a line (between the gaps and the marks), the last one grows.
    drawn.stretches.forEachIndexed { i, s ->
        val line = layers.lines.getOrNull(i) ?: line(map, emptyList(), inks.line, px).also {
            layers.lines += it
            map.overlays.add(map.overlays.indexOf(layers.over), it)
        }
        if (line.actualPoints.size != s.size || i == drawn.stretches.lastIndex) line.setPoints(s.map { GeoPoint(it.lat, it.lon) })
    }
    // The dashed gaps under the lines; the start ring and the dot where the phone is on top.
    val all = routeLayers(drawn, arrows = false, live = true)
    layers.under.layers.apply { clear(); addAll(all.filterIsInstance<RouteLayer.Join>()) }
    layers.over.layers.apply { clear(); addAll(all.filter { it is RouteLayer.Start || it is RouteLayer.End }) }
    val here = GeoPoint(drawn.end.lat, drawn.end.lon)
    if (follow || !layers.centred) {
        if (layers.centred) map.controller.animateTo(here) else map.controller.setCenter(here)
        layers.centred = true
    }
    map.invalidate()
}

/**
 * The live map ([LocalLiveRouteMap]) with the attribution on it. The camera follows the dot until the user drags or
 * pinches the map; then a button brings the following back.
 */
@Composable
fun LiveMapContent(route: LiveRoute, modifier: Modifier) {
    var follow by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
    Box(modifier) {
        LocalLiveRouteMap.current(route, follow, { follow = false }, Modifier.matchParentSize())
        if (!follow) {
            androidx.compose.material3.IconButton(onClick = { follow = true },
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(36.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color.White.copy(alpha = 0.9f)).testTag(LIVE_FOLLOW_TAG)) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.MyLocation, contentDescription = stringResource(R.string.wr_follow),
                    tint = Color(0xFF333333), modifier = Modifier.size(20.dp))
            }
        }
        Attribution(Modifier.align(Alignment.BottomEnd))
    }
}

const val LIVE_MAP_TAG = "workout-route-live-map"
const val LIVE_FOLLOW_TAG = "workout-route-live-follow"
