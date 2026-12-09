package io.github.excusemi.pulsesquared.plugin.workoutroutes

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import kotlin.math.atan2
import kotlin.math.cos

/** One thing drawn on a route map; [routeLayers] gives them bottom to top. */
sealed interface RouteLayer {
    /** The gap between two stretches (a pause or no GPS): a thin dashed grey line, under the route. */
    data class Join(val from: RoutePoint, val to: RoutePoint) : RouteLayer
    /** One stretch of the route, the solid line. */
    data class Line(val points: List<RoutePoint>) : RouteLayer
    /** A small white chevron inside the line at [at], pointing from [from] to [to] (the path about 30 m either side). */
    data class Chevron(val at: RoutePoint, val from: RoutePoint, val to: RoutePoint) : RouteLayer
    /** The start: a solid green circle with a white edge. */
    data class Start(val at: RoutePoint) : RouteLayer
    /** The end: a solid ink circle with a white edge; [live]: where the phone is now, a larger green dot with a soft halo. */
    data class End(val at: RoutePoint, val live: Boolean = false) : RouteLayer
    /** A loop's start and end in one: the circle split in half, green on the left, ink on the right. */
    data class StartEnd(val at: RoutePoint) : RouteLayer
    /** A stay in one place (a point with an until time): a small white circle with an ink edge and pause bars, smaller than start and end. */
    data class Stay(val at: RoutePoint) : RouteLayer
    /**
     * A position picked on the full screen map: a hollow ink ring around it (a selection, never a solid dot like the
     * end; a stay's mark shows through), [label] (its time) in a white bubble above.
     */
    data class Picked(val at: RoutePoint, val label: String) : RouteLayer
}

/** At most this many chevrons on a route; one on a short one, none under [CHEVRON_MIN_ROUTE_M]. */
const val MAX_CHEVRONS = 4
const val CHEVRON_MIN_ROUTE_M = 150.0
/** About one chevron per this many metres, so a 1 km walk gets 2 and from 1.6 km the most. */
const val CHEVRON_EVERY_M = 400.0
/** The direction of a chevron: the path this far either side of it. */
const val CHEVRON_SPAN_M = 30.0
/** No chevron this close to the start or the end mark. */
const val CHEVRON_CLEAR_M = 40.0
/** A start and end this close together is a loop (also out and back): one mark for both, none at the turn. */
const val LOOP_M = 40.0
/** A gap between two stretches shorter than this (a pause on the spot, a link back) gets no dashed line, nor a legend item. */
const val JOIN_MIN_M = 20.0

/**
 * What a route map draws, bottom to top: the dashed joins between stretches, the stretches, the chevrons, the start
 * and the end on top (one mark for both on a loop). [arrows] false (the live map) leaves the chevrons out; [live]: the
 * end is where the phone is now, never joined with the start. Pure.
 */
fun routeLayers(route: WorkoutRoute, arrows: Boolean = true, live: Boolean = false): List<RouteLayer> {
    val stretches = route.stretches.filter { it.isNotEmpty() }
    if (stretches.isEmpty()) return emptyList()
    val joins = joinsOf(stretches)
    val lines = stretches.filter { it.size >= 2 }.map { RouteLayer.Line(it) }
    val first = stretches.first().first(); val last = stretches.last().last()
    val ends = if (!live && route.isLoop()) listOf(RouteLayer.StartEnd(first)) else listOf(RouteLayer.Start(first), RouteLayer.End(last, live))
    val stays = if (live) emptyList() else route.stays().map { RouteLayer.Stay(it) }
    return joins + lines + (if (arrows) chevronsOf(stretches) else emptyList()) + stays + ends
}

/**
 * The stays drawn on the map: points with an until time, all but one at the start or the end (that mark is on top
 * already); a stay where one stretch ends and the next begins (or two within [WorkoutRoute.STILL_M]) once.
 */
fun WorkoutRoute.stays(): List<RoutePoint> {
    val s = stretches.filter { it.isNotEmpty() }
    if (s.isEmpty()) return emptyList()
    val first = s.first().first(); val last = s.last().last()
    return s.flatten().filter { it.untilMs != null && it != first && it != last }
        .fold(listOf()) { kept, p -> if (kept.any { metres(it, p) <= WorkoutRoute.STILL_M }) kept else kept + p }
}

private fun joinsOf(stretches: List<List<RoutePoint>>) =
    stretches.filter { it.isNotEmpty() }.zipWithNext { a, b -> RouteLayer.Join(a.last(), b.first()) }.filter { metres(it.from, it.to) >= JOIN_MIN_M }

/** Whether the map draws a dashed gap (a stretch [JOIN_MIN_M] or more from the one before), the "No GPS" of the legend. */
fun WorkoutRoute.hasGaps(): Boolean = joinsOf(stretches).isNotEmpty()

/** Whether the route ends within [LOOP_M] of where it began: one mark (and one legend item) for start and end. */
fun WorkoutRoute.isLoop(): Boolean {
    val s = stretches.filter { it.isNotEmpty() }
    if (s.isEmpty()) return false
    val all = s.flatten()
    return all.size >= 2 && metres(all.first(), all.last()) <= LOOP_M && all.any { metres(all.first(), it) > LOOP_M }
}

/** A stretch with the distance walked to each of its points, to find the position at a distance along it. */
private class Walked(val points: List<RoutePoint>) {
    val at = DoubleArray(points.size).also { d -> for (i in 1 until points.size) d[i] = d[i - 1] + metres(points[i - 1], points[i]) }
    val length get() = at.last()
    fun point(d: Double): RoutePoint {
        var i = 1
        while (i < points.size - 1 && at[i] < d) i++
        val a = points[i - 1]; val b = points[i]
        val f = if (at[i] > at[i - 1]) ((d - at[i - 1]) / (at[i] - at[i - 1])).coerceIn(0.0, 1.0) else 0.0
        return RoutePoint(a.lat + (b.lat - a.lat) * f, a.lon + (b.lon - a.lon) * f)
    }
}

/**
 * A few chevrons spread evenly along the stretches (not the gaps): one per [CHEVRON_EVERY_M], at most [MAX_CHEVRONS],
 * none on a route under [CHEVRON_MIN_ROUTE_M]. Each points along the path [CHEVRON_SPAN_M] either side (so a curve or
 * GPS jitter does not tilt it), only where the path twice that far is fairly straight and not within [CHEVRON_CLEAR_M] of the start
 * or end; a spot that fails moves along a little, else that chevron is left out.
 */
private fun chevronsOf(stretches: List<List<RoutePoint>>): List<RouteLayer.Chevron> {
    val walked = stretches.filter { it.size >= 2 }.map(::Walked).filter { it.length > 0 }
    val total = walked.sumOf { it.length }
    if (total < CHEVRON_MIN_ROUTE_M) return emptyList()
    val first = stretches.first().first(); val last = stretches.last().last()
    val n = (total / CHEVRON_EVERY_M).toInt().coerceIn(1, MAX_CHEVRONS)
    val gap = total / (n + 1)
    fun chevronAt(d: Double): RouteLayer.Chevron? {
        var done = 0.0
        for (w in walked) {
            if (d < done + w.length) {
                val x = d - done
                val wide = 2 * CHEVRON_SPAN_M
                if (x < wide || x > w.length - wide) return null
                val p = w.point(x)
                if (metres(p, first) < CHEVRON_CLEAR_M || metres(p, last) < CHEVRON_CLEAR_M) return null
                val from = w.point(x - CHEVRON_SPAN_M); val to = w.point(x + CHEVRON_SPAN_M)
                // Fairly straight, also over twice the span: both halves going the same way (GPS jitter makes the path a
                // little longer than the way it goes, so the ends may be a bit closer than the path between them).
                if (metres(from, to) < 0.7 * 2 * CHEVRON_SPAN_M || turn(from, p, to) > 20.0 || turn(w.point(x - wide), p, w.point(x + wide)) > 20.0) return null
                return RouteLayer.Chevron(p, from, to)
            }
            done += w.length
        }
        return null
    }
    val step = 10.0
    val reach = (gap * 0.4).coerceAtMost(150.0)
    return (1..n).mapNotNull { k ->
        val d = gap * k
        generateSequence(0.0) { it + step }.takeWhile { it <= reach }
            .flatMap { o -> if (o == 0.0) sequenceOf(d) else sequenceOf(d + o, d - o) }
            .firstNotNullOfOrNull(::chevronAt)
    }
}

/** The radius of the start and end marks with their white ring, in dp (an 18 dp circle over the 6 dp line). */
const val MARK_R = 9f
/** The white ring of a mark, in dp. */
const val MARK_RING = 2.5f
/** The radius of a stay's mark, in dp: smaller than start and end. */
const val STAY_R = 6.5f
/** The radius of the picked ring, in dp: around a stay's mark, larger than start and end. */
const val PICK_R = 11f

/**
 * The ground of a start or end mark: a white ring with a faint dark edge outside it, so the mark stands clear of the
 * line under it and of light tiles.
 */
private fun ring(canvas: Canvas, p: PointF, density: Float, inks: RouteInks) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    paint.color = 0x40000000; canvas.drawCircle(p.x, p.y, (MARK_R + 0.75f) * density, paint)
    paint.color = inks.edge; canvas.drawCircle(p.x, p.y, MARK_R * density, paint)
}

/** Degrees between the way from [a] to [b] and the way from [b] to [c]. */
private fun turn(a: RoutePoint, b: RoutePoint, c: RoutePoint): Double {
    val k = cos(Math.toRadians(b.lat))
    val h1 = atan2((b.lat - a.lat), (b.lon - a.lon) * k); val h2 = atan2((c.lat - b.lat), (c.lon - b.lon) * k)
    val d = Math.toDegrees(kotlin.math.abs(h2 - h1)) % 360
    return if (d > 180) 360 - d else d
}

/** The colours of a route map, as ARGB ints (the map is always light tiles). */
data class RouteInks(val line: Int, val end: Int, val join: Int, val edge: Int = android.graphics.Color.WHITE)

/**
 * Draws [layer] (all but [RouteLayer.Line]) on [canvas], [at] turning a position into pixels, sizes in dp times
 * [density]. One drawing for the map, the sketch and the legend, so they look the same.
 */
fun drawRouteMark(canvas: Canvas, layer: RouteLayer, at: (RoutePoint) -> PointF, density: Float, inks: RouteInks) {
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    when (layer) {
        is RouteLayer.Join -> {
            val a = at(layer.from); val b = at(layer.to)
            stroke.color = inks.join
            stroke.strokeWidth = 2f * density
            stroke.strokeCap = Paint.Cap.ROUND
            stroke.pathEffect = DashPathEffect(floatArrayOf(5f * density, 4f * density), 0f)
            // A path, not drawLine: a dash effect is not kept on lines everywhere.
            canvas.drawPath(Path().apply { moveTo(a.x, a.y); lineTo(b.x, b.y) }, stroke)
        }
        is RouteLayer.Chevron -> {
            val p = at(layer.at); val a = at(layer.from); val b = at(layer.to)
            if (a.x == b.x && a.y == b.y) return
            val angle = Math.toDegrees(atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())).toFloat()
            // An open ">" about 3 dp across, inside the 6 dp line.
            val h = 1.6f * density; val d = 1.6f * density
            canvas.save()
            canvas.translate(p.x, p.y)
            canvas.rotate(angle)
            stroke.color = inks.edge; stroke.strokeWidth = 1.5f * density
            stroke.strokeCap = Paint.Cap.ROUND; stroke.strokeJoin = Paint.Join.ROUND
            canvas.drawPath(Path().apply { moveTo(-d / 2, -h); lineTo(d / 2, 0f); lineTo(-d / 2, h) }, stroke)
            canvas.restore()
        }
        is RouteLayer.Start -> {
            val p = at(layer.at)
            ring(canvas, p, density, inks)
            fill.color = inks.line; canvas.drawCircle(p.x, p.y, (MARK_R - MARK_RING) * density, fill)
        }
        is RouteLayer.End -> {
            val p = at(layer.at)
            if (layer.live) {
                // Where the phone is: larger than the start, in a soft halo.
                fill.color = (inks.line and 0x00FFFFFF) or 0x40000000
                canvas.drawCircle(p.x, p.y, 14f * density, fill)
                fill.color = inks.edge; canvas.drawCircle(p.x, p.y, 8.5f * density, fill)
                fill.color = inks.line; canvas.drawCircle(p.x, p.y, 6.5f * density, fill)
            } else {
                ring(canvas, p, density, inks)
                fill.color = inks.end; canvas.drawCircle(p.x, p.y, (MARK_R - MARK_RING) * density, fill)
            }
        }
        is RouteLayer.StartEnd -> {
            val p = at(layer.at)
            ring(canvas, p, density, inks)
            val r = (MARK_R - MARK_RING) * density
            val box = RectF(p.x - r, p.y - r, p.x + r, p.y + r)
            fill.color = inks.line; canvas.drawArc(box, 90f, 180f, true, fill)
            fill.color = inks.end; canvas.drawArc(box, 270f, 180f, true, fill)
        }
        is RouteLayer.Stay -> {
            val p = at(layer.at)
            fill.color = 0x40000000; canvas.drawCircle(p.x, p.y, (STAY_R + 0.75f) * density, fill)
            fill.color = inks.edge; canvas.drawCircle(p.x, p.y, STAY_R * density, fill)
            stroke.color = inks.end; stroke.strokeWidth = 1.5f * density
            canvas.drawCircle(p.x, p.y, (STAY_R - 0.75f) * density, stroke)
            // A pause sign: two short bars.
            val bw = 1.2f * density; val bh = 2.4f * density; val gap = 1.3f * density
            fill.color = inks.end
            canvas.drawRect(p.x - gap - bw, p.y - bh, p.x - gap, p.y + bh, fill)
            canvas.drawRect(p.x + gap, p.y - bh, p.x + gap + bw, p.y + bh, fill)
        }
        is RouteLayer.Picked -> {
            val p = at(layer.at)
            // A hollow ring around the spot (ink with a white edge either side), open in the middle: a selection.
            stroke.color = inks.edge; stroke.strokeWidth = 4.5f * density
            canvas.drawCircle(p.x, p.y, PICK_R * density, stroke)
            stroke.color = inks.end; stroke.strokeWidth = 2f * density
            canvas.drawCircle(p.x, p.y, PICK_R * density, stroke)
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = inks.end; textSize = 13f * density }
            val w = text.measureText(layer.label); val pad = 6f * density
            val fm = text.fontMetrics
            val h = fm.descent - fm.ascent + 2 * 3f * density
            val lift = (PICK_R + 5f) * density
            val box = RectF(p.x - w / 2 - pad, p.y - lift - h, p.x + w / 2 + pad, p.y - lift)
            // Kept inside the map: moved in from an edge, below the dot when there is no room above.
            val bounds = canvas.clipBounds
            val edge = 4f * density
            if (box.right > bounds.right - edge) box.offset(bounds.right - edge - box.right, 0f)
            if (box.left < bounds.left + edge) box.offset(bounds.left + edge - box.left, 0f)
            if (box.top < bounds.top + edge) box.offset(0f, 2 * lift + h)
            fill.color = 0x40000000; canvas.drawRoundRect(RectF(box.left - density, box.top - density, box.right + density, box.bottom + density), 7f * density, 7f * density, fill)
            fill.color = inks.edge; canvas.drawRoundRect(box, 6f * density, 6f * density, fill)
            canvas.drawText(layer.label, box.left + pad, box.top + 3f * density - fm.ascent, text)
        }
        is RouteLayer.Line -> Unit
    }
}
