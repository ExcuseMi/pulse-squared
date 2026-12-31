package io.github.excusemi.pulsesquared.ui.health.history

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp

/** One line or bar series. A null value is a gap: no bar, a broken line. */
data class ChartSeries(
    val values: List<Float?>,
    val color: Color,
    /** A dashed line: what is expected, not measured (the battery's way to empty). Lines only. */
    val dashed: Boolean = false,
    /** A solid line coloured by its height instead of [color] (a battery's green, amber and red), from the bottom up. */
    val tones: List<ChartTone> = emptyList(),
)

/** [color] for the values up to [upTo] (the last one: the rest). */
data class ChartTone(val upTo: Float, val color: Color)

enum class ChartKind { BARS, LINES }

/** The slot the person picked on a chart ([index] in all its slots, null: none) and what a tap or drag picks. */
data class ChartPick(val index: Int?, val onPick: (Int?) -> Unit)

/**
 * A level drawn across the plot as a thin dashed line in [color] with its [label] at the right, above the line, in the axis
 * text (the period's average). The label is left out where it would cover a bar: the card's header names the value too.
 */
data class ChartLevel(val value: Float, val label: String, val color: Color)

/**
 * A range per slot behind a line chart's lines: [low] to [high] (the day's lowest to highest heart rate) in a light tint
 * of [color]. A slot with either one null has none. Up to 31 slots each is a rounded bar, more make one filled band.
 */
data class ChartBand(val low: List<Float?>, val high: List<Float?>, val color: Color)

/**
 * One range across the whole plot, [low] to [high], in a light tint [color] behind the lines: a normal range. With
 * [edge] it is a zone of its own: hatched, a line in that colour along its top and its [label] inside, at the left, in [labelColor] (else the axis text's).
 */
data class ChartRangeBand(val low: Float, val high: Float, val color: Color, val label: String? = null, val edge: Color? = null, val labelColor: Color? = null)

/**
 * A point of a line chart picked out with a ring in [color] and a label above it (the day's highest and lowest heart
 * rate); the label in [labelColor] when given (ink for a word), else in [color].
 */
data class ChartMark(val index: Int, val value: Float, val label: String, val color: Color, val labelColor: Color? = null)

/**
 * A small [icon] in [color] under each slot of [indices], between the plot and its labels; only where a slot is wide enough
 * to read it. [scale]: larger than its slot, for an icon that fills only the middle of its box.
 */
data class ChartUnder(val indices: Set<Int>, val icon: androidx.compose.ui.graphics.painter.Painter, val color: Color, val scale: Float = 1f)

/** The room between the names on the value axis and the plot, in px. */
private const val AXIS_GAP = 6f

/** The width of a sign ([ChartUnder]) over [slots] slots of a plot [plotW] px wide; null: too narrow to read, none is drawn. */
internal fun chartSign(plotW: Float, slots: Int, density: androidx.compose.ui.unit.Density): Float? =
    (plotW / slots.coerceAtLeast(1) * 0.9f).takeIf { it >= with(density) { 6.dp.toPx() } }

/**
 * Whether a chart [width] wide with [slots] slots and [yLabels] on its value axis draws a sign at any of [indices], for
 * the legend beside it: the chart's own rule ([chartSign]), over the slots [zoom] shows.
 */
@Composable
internal fun chartShowsSigns(indices: Set<Int>, width: androidx.compose.ui.unit.Dp, slots: Int, yLabels: List<String>, zoom: ChartZoomState?): Boolean {
    val view = zoom?.window?.slots(slots) ?: (0 until slots)
    if (indices.none { it in view }) return false
    val measurer = rememberTextMeasurer()
    val style = io.github.excusemi.pulsesquared.theme.SwType.axis
    val density = androidx.compose.ui.platform.LocalDensity.current
    val left = (yLabels.maxOfOrNull { measurer.measure(it, style).size.width } ?: 0) + AXIS_GAP
    return chartSign(with(density) { width.toPx() } - left, view.last - view.first + 1, density) != null
}

/** What one slot of a chart shows: [NO_DATA] when no series has a value there (never a bar of 0), else [VALUES]. */
enum class ChartSlot { NO_DATA, VALUES }

internal fun chartSlots(series: List<ChartSeries>): List<ChartSlot> {
    val n = series.maxOfOrNull { it.values.size } ?: 0
    return List(n) { i -> if (series.any { it.values.getOrNull(i) != null }) ChartSlot.VALUES else ChartSlot.NO_DATA }
}

/** Where a value falls on the chart: 0 at the bottom, 1 at the top. Shared by the drawing and its test. */
internal fun chartFraction(value: Float, min: Float, max: Float): Float =
    if (max <= min) 0.5f else ((value - min) / (max - min)).let { if (it.isNaN()) 0.5f else it.coerceIn(0f, 1f) }

/** The value range of the series: bars start at 0, lines fit the data with a small margin; null when there is no value. */
internal fun chartRange(series: List<ChartSeries>, kind: ChartKind): Pair<Float, Float>? {
    // A value that is no number (infinite, NaN) has no place on an axis.
    val all = series.flatMap { it.values }.filterNotNull().filter { it.isFinite() }
    if (all.isEmpty()) return null
    val hi = all.max()
    val lo = all.min()
    // Lines get a margin, but values that are never below zero never get an axis below zero.
    return if (kind == ChartKind.BARS) 0f to (if (hi <= 0f) 1f else hi) else (if (lo >= 0f) maxOf(0f, lo - 3f) else lo - 3f) to (hi + 3f)
}

/**
 * A small chart on a Compose Canvas (no chart library in the app), with its axes drawn here and nowhere else: a y-axis with 3 to 5
 * round ticks, light grid lines at the ticks, the unit above the axis and [ChartAxes.xLabels] below. A bar slot without data stays
 * empty: never a short bar that reads as 0, and no words at all (an empty slot says it). A line breaks at a gap, marked by a
 * faint tick on the baseline.
 */
@Composable
fun HistoryChart(
    series: List<ChartSeries>,
    kind: ChartKind,
    axes: ChartAxes,
    modifier: Modifier = Modifier,
    grid: Color,
    gapColor: Color,
    labelColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    /** False draws a line without a dot per value (a day of 5-minute values). */
    dots: Boolean = true,
    marks: List<ChartMark> = emptyList(),
    /** Faint vertical lines over the plot, each a share (0 to 1) of its width: the laps of a workout. */
    vLines: List<Float> = emptyList(),
    height: androidx.compose.ui.unit.Dp = CHART_HEIGHT.dp,
    /** A fixed value range instead of the one that fits the data (a percentage: 0 to 100). */
    range: Pair<Float, Float>? = null,
    /** A dashed level across the plot, over the bars or lines: the average of the period. */
    level: ChartLevel? = null,
    /** Ranges behind the lines (lines only): the day's lowest to highest. */
    bands: List<ChartBand> = emptyList(),
    /** One range across the plot behind everything but the grid: a normal range. */
    rangeBand: ChartRangeBand? = null,
    /**
     * Spans (shares 0 to 1 of the width) drawn as a light neutral band from top to bottom, behind everything, each
     * named [spanLabel] where the name fits (the widest one always): when a workout was paused.
     */
    spans: List<ClosedFloatingPointRange<Float>> = emptyList(),
    spanLabel: String? = null,
    /** Lines only: a line runs on over a slot without a value (two kinds of runs, each its own line over the same slots). */
    joinGaps: Boolean = false,
    /** Lines only: a line runs on over at most this many slots without a value (readings a little further apart than a slot). */
    joinUpTo: Int = 0,
    /** Pinch zoom on the time axis ([rememberChartZoom]); "Show all" under the chart while zoomed. */
    zoom: ChartZoomState? = null,
    /** The slots' times, for labels that follow the zoom (days, hours, minutes); without them the given labels are cut to the view. */
    time: ChartTime? = null,
    /** Labels for the shown slots of a zoomed chart whose time is no clock (a workout's own time); else [time] or the given ones cut. */
    zoomLabels: ((IntRange) -> List<String?>)? = null,
    /** A tap (or a drag while not zoomed) picks a slot: [ChartPick.onPick] gets its index in all slots; the picked one has a faint line. */
    pick: ChartPick? = null,
    /** Signs under some slots (the days the heart rate sensor was always on), each kind on a line of its own. */
    under: List<ChartUnder> = emptyList(),
) {
    // Zoomed: only the slots shown, everything placed by slot or share moved with them; the value range fits the
    // shown values unless the chart has a fixed one.
    val all = series.maxOfOrNull { it.values.size } ?: 0
    zoom?.minSpan = ChartWindow.minSpan(all, time?.takeIf { all > 1 }?.let { it.slotMs(all - 1) - it.slotMs(0) })
    val window = zoom?.window?.takeIf { it.zoomed && all > 1 }
    val view = window?.slots(all)
    fun <T> List<T>.cut(): List<T> = if (view == null) this else subList(view.first.coerceAtMost(size), (view.last + 1).coerceAtMost(size))
    fun share(f: Float): Float = if (view == null) f else (f * all - view.first) / (view.last - view.first + 1)
    val series = series.map { it.copy(values = it.values.cut()) }
    val bands = bands.map { it.copy(low = it.low.cut(), high = it.high.cut()) }
    val axes = if (view == null) axes else axes.copy(xLabels = time?.let { t ->
        ChartTimeAxis.slotLabels(t.slotMs, view.first, view.last, t.zone, t.locale, t.hour24)
    } ?: zoomLabels?.invoke(view) ?: axes.xLabels.cut())
    val marks = if (view == null) marks else marks.filter { it.index in view }.map { it.copy(index = it.index - view.first) }
    val vLines = if (view == null) vLines else vLines.map(::share)
    val spans = if (view == null) spans else spans.map { share(it.start)..share(it.endInclusive) }.filter { it.endInclusive > 0f && it.start < 1f }
    val measurer = rememberTextMeasurer()
    val style = io.github.excusemi.pulsesquared.theme.SwType.axis.copy(color = labelColor)
    // A band's values count as values: in the range and as a slot that is not empty.
    val withBands = series + bands.flatMap { b -> listOf(ChartSeries(b.low, b.color), ChartSeries(b.high, b.color)) }
    val slots = chartSlots(withBands)
    androidx.compose.foundation.layout.Column(modifier.fillMaxWidth()) {
    // Where the slots are, for a tap: set while drawing.
    val geo = androidx.compose.runtime.remember { FloatArray(3) }
    val first = view?.first ?: 0
    fun slotAt(x: Float): Int? {
        val (l, w, count) = Triple(geo[0], geo[1], geo[2].toInt())
        if (count <= 0 || w <= 0f || x < l) return null
        return (((x - l) / w * count).toInt().coerceIn(0, count - 1)) + first
    }
    val picking = if (pick == null) Modifier else Modifier
        .pointerInput(pick.onPick, first) { detectTapGestures { o -> pick.onPick(slotAt(o.x)) } }
        .then(if (zoom?.zoomed == true) Modifier else Modifier.pointerInput(pick.onPick, first) {
            detectHorizontalDragGestures { change, _ -> pick.onPick(slotAt(change.position.x)) }
        })
    Canvas(Modifier.fillMaxWidth().height(height).then(if (zoom != null) Modifier.chartZoom(zoom, doubleTap = pick == null) else Modifier).then(picking)) {
        val scale = if (range != null && axes.yStep != null && range.second > range.first) ChartScale(range.first, range.second, axes.yStep)
        else chartScale(range ?: chartRange(withBands, kind)?.let { r -> listOfNotNull(level?.value, rangeBand?.low, rangeBand?.high).filter { it.isFinite() }
            .fold(r) { acc, v -> minOf(acc.first, v) to maxOf(acc.second, v) } }, kind)
        val n = series.maxOfOrNull { it.values.size } ?: 0
        val ticks = scale?.ticks ?: emptyList()
        val tickTexts = ticks.map { axes.yFormat?.invoke(it, scale!!.step) ?: tickText(it, scale!!.step) }
        val tickSizes = tickTexts.map { measurer.measure(it, style).size }
        val unit = measurer.measure(axes.yUnit, style)
        val left = (tickSizes.maxOfOrNull { it.width } ?: 0) + AXIS_GAP
        val top = unit.size.height + 4f + (tickSizes.maxOfOrNull { it.height } ?: 0) / 2f
        val bottom = if (axes.xLabels.any { it != null }) unit.size.height + 4f else 0f
        val plotW = (size.width - left).coerceAtLeast(1f)
        // The signs under the slots take a line for each kind above the labels.
        val sign = chartSign(plotW, n, this)
        val signs = if (sign == null) emptyList() else under.filter { u -> u.indices.any { it - first in 0 until n } }
        val signSize = (sign ?: 0f).coerceAtMost(12.dp.toPx())
        val signRow = signs.sumOf { (signSize * it.scale + 6.dp.toPx()).toDouble() }.toFloat()
        val plotH = (size.height - top - bottom - signRow).coerceAtLeast(1f)
        zoom?.plotLeft = left
        val base = top + plotH
        fun y(v: Float) = base - chartFraction(v, scale?.low ?: 0f, scale?.high ?: 1f) * plotH
        drawText(measurer, axes.yUnit, Offset(0f, 0f), style)
        ticks.forEachIndexed { i, t ->
            val ty = y(t)
            drawLine(grid, Offset(left, ty), Offset(size.width, ty), strokeWidth = if (i == 0) 2f else 1f)
            drawText(measurer, tickTexts[i], Offset(left - 6f - tickSizes[i].width, ty - tickSizes[i].height / 2f), style)
        }
        if (scale == null) drawLine(grid, Offset(left, base), Offset(size.width, base), strokeWidth = 2f)
        // The paused spans: a light band in the label's colour (no status colour), the name at its top.
        val shown = spans.filter { it.endInclusive > it.start }
        if (shown.isNotEmpty()) {
            val tint = labelColor.copy(alpha = 0.10f)
            val label = spanLabel?.let { measurer.measure(it, style) }
            val widest = shown.maxBy { it.endInclusive - it.start }
            shown.forEach { sp ->
                val x0 = left + sp.start.coerceIn(0f, 1f) * plotW
                val x1 = left + sp.endInclusive.coerceIn(0f, 1f) * plotW
                drawRect(tint, Offset(x0, top), Size((x1 - x0).coerceAtLeast(1f), base - top))
                if (label != null && (label.size.width <= x1 - x0 - 4.dp.toPx() || sp == widest)) {
                    val tx = ((x0 + x1) / 2f - label.size.width / 2f).coerceIn(left, (size.width - label.size.width).coerceAtLeast(left))
                    drawText(label, topLeft = Offset(tx, top + 2.dp.toPx()))
                }
            }
        }
        vLines.filter { it > 0f && it < 1f }.forEach { f ->
            drawLine(grid, Offset(left + f * plotW, top), Offset(left + f * plotW, base), strokeWidth = 1f)
        }
        if (n == 0) return@Canvas
        val slot = plotW / n
        fun cx(i: Int) = left + slot * (i + 0.5f)
        geo[0] = left; geo[1] = plotW; geo[2] = n.toFloat()
        pick?.index?.let { it - first }?.takeIf { it in 0 until n }?.let { i ->
            drawLine(labelColor.copy(alpha = 0.35f), Offset(cx(i), top), Offset(cx(i), base), strokeWidth = slot.coerceIn(2f, 1.5f * density * 8f))
        }
        // A line breaks at a gap by itself; the faint tick only marks where. An empty bar slot stays empty.
        if (kind == ChartKind.LINES) slots.forEachIndexed { i, slotKind ->
            // Inside a paused span the band says why: no tick.
            val inSpan = shown.any { sp -> (i + 0.5f) / n in sp }
            if (slotKind == ChartSlot.NO_DATA && !inSpan) drawLine(gapColor, Offset(cx(i), base - 6f), Offset(cx(i), base), strokeWidth = 3f, cap = StrokeCap.Round)
        }
        var signTop = base + 4.dp.toPx()
        signs.forEach { u ->
            val across = signSize * u.scale
            u.indices.map { it - first }.filter { it in 0 until n }.forEach { i ->
                translate(cx(i) - across / 2f, signTop) {
                    with(u.icon) { draw(Size(across, across), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(u.color)) }
                }
            }
            signTop += across + 6.dp.toPx()
        }
        var lastRight = -1f
        axes.xLabels.take(n).forEachIndexed { i, text ->
            if (text == null) return@forEachIndexed
            val m = measurer.measure(text, style)
            val x = (cx(i) - m.size.width / 2f).coerceIn(left, (size.width - m.size.width).coerceAtLeast(left))
            if (x > lastRight + 4f) {
                drawText(m, topLeft = Offset(x, base + 4f + signRow))
                lastRight = x + m.size.width
            }
        }
        if (scale == null) return@Canvas
        rangeBand?.takeIf { it.low.isFinite() && it.high.isFinite() }?.let { b ->
            val y0 = y(maxOf(b.low, b.high))
            val h = (y(minOf(b.low, b.high)) - y0).coerceAtLeast(1f)
            drawRect(b.color, Offset(left, y0), Size(plotW, h))
            if (b.edge != null) {
                clipRect(left, y0, left + plotW, y0 + h) {
                    var x = left - h
                    while (x < left + plotW) {
                        drawLine(b.color, Offset(x, y0 + h), Offset(x + h, y0), strokeWidth = 1.dp.toPx())
                        x += 7.dp.toPx()
                    }
                }
                drawLine(b.edge, Offset(left, y0), Offset(left + plotW, y0), strokeWidth = 1.5.dp.toPx())
            }
            b.label?.let {
                val t = measurer.measure(it, if (b.labelColor != null) style.copy(color = b.labelColor) else style)
                drawText(t, topLeft = Offset(left + 6.dp.toPx(), y0 + (h - t.size.height) / 2f))
            }
        }
        fun drawLevel() = level?.takeIf { it.value.isFinite() }?.let { l ->
            val ly = y(l.value)
            drawLine(l.color, Offset(left, ly), Offset(size.width, ly), strokeWidth = 1.dp.toPx(),
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
            val t = measurer.measure(l.label, style)
            val gap = 3.dp.toPx()
            val ty = ly - gap - t.size.height
            val tx = size.width - t.size.width
            if (ty < 0f) return@let
            // Only where no bar or point reaches into the label: else the header's value says it.
            val covered = (0 until n).any { i ->
                val x0 = left + slot * i
                if (x0 + slot < tx) return@any false
                series.any { s -> s.values.getOrNull(i)?.let { v -> y(v) < ly - gap / 2f } ?: false }
            }
            if (!covered) drawText(t, topLeft = Offset(tx, ty))
        }
        if (kind == ChartKind.BARS) {
            val bar = slot * 0.7f / series.size
            series.forEachIndexed { s, ser ->
                ser.values.forEachIndexed { i, v ->
                    if (v != null) {
                        val barTop = y(v).coerceAtMost(base - 2f)
                        drawRect(ser.color, Offset(left + slot * i + slot * 0.15f + bar * s, barTop), Size(bar, base - barTop))
                    }
                }
            }
            drawLevel()
        } else {
            bands.forEach { b ->
                fun at(i: Int): Pair<Float, Float>? {
                    val lo = b.low.getOrNull(i) ?: return null
                    val hi = b.high.getOrNull(i) ?: return null
                    return if (lo.isFinite() && hi.isFinite()) minOf(lo, hi) to maxOf(lo, hi) else null
                }
                if (n <= 31) {
                    // One rounded bar per day, as wide as a dot's ring at most, so the line over it stays the thing read.
                    val w = minOf(slot * 0.5f, 8.dp.toPx())
                    (0 until n).forEach { i ->
                        val (lo, hi) = at(i) ?: return@forEach
                        val top = y(hi)
                        val h = (y(lo) - top).coerceAtLeast(w)
                        drawRoundRect(b.color, Offset(cx(i) - w / 2f, top - (h - (y(lo) - top)) / 2f), Size(w, h),
                            androidx.compose.ui.geometry.CornerRadius(w / 2f))
                    }
                } else {
                    // Many days: one filled band per run of days with a range.
                    var run = mutableListOf<Int>()
                    fun close() {
                        if (run.size > 1) drawPath(androidx.compose.ui.graphics.Path().apply {
                            moveTo(cx(run.first()), y(at(run.first())!!.second))
                            run.drop(1).forEach { lineTo(cx(it), y(at(it)!!.second)) }
                            run.reversed().forEach { lineTo(cx(it), y(at(it)!!.first)) }
                            this.close()
                        }, b.color)
                        else if (run.size == 1) at(run[0])!!.let { (lo, hi) -> drawLine(b.color, Offset(cx(run[0]), y(hi)), Offset(cx(run[0]), y(lo)), 3f, StrokeCap.Round) }
                        run = mutableListOf()
                    }
                    (0 until n).forEach { i -> if (at(i) != null) run += i else close() }
                    close()
                }
            }
            series.filter { it.dashed }.forEach { ser ->
                // One path, so the dashes run on over the slots.
                val path = androidx.compose.ui.graphics.Path()
                var open = false
                ser.values.forEachIndexed { i, v ->
                    if (v == null) { open = false; return@forEachIndexed }
                    if (open) path.lineTo(cx(i), y(v)) else path.moveTo(cx(i), y(v))
                    open = true
                }
                drawPath(path, ser.color, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4f,
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(14f, 10f))))
            }
            series.filter { !it.dashed }.forEach { ser ->
                // Colours that must be told apart need a little more width than one colour.
                val stroke = if (ser.tones.isEmpty()) 4f else 2.5.dp.toPx()
                val brush = toneBrush(ser, base, base - plotH, ::y)
                var prev: Offset? = null
                var empty = 0
                ser.values.forEachIndexed { i, v ->
                    if (v == null) { empty++; if (!joinGaps && empty > joinUpTo) prev = null; return@forEachIndexed }
                    empty = 0
                    val p = Offset(cx(i), y(v))
                    prev?.let { drawLine(brush, it, p, strokeWidth = stroke, cap = StrokeCap.Round) }
                    if (dots) drawCircle(brush, radius = 4f, center = p)
                    prev = p
                }
            }
            drawLevel()
            marks.filter { it.index in 0 until n }.forEach { m ->
                val p = Offset(cx(m.index), y(m.value))
                drawCircle(m.color, radius = 7f, center = p, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f))
                val t = measurer.measure(m.label, style.copy(color = m.labelColor ?: m.color))
                val tx = (p.x - t.size.width / 2f).coerceIn(left, (size.width - t.size.width).coerceAtLeast(left))
                val ty = (p.y - 10f - t.size.height).let { if (it < 0f) p.y + 10f else it }
                drawText(t, topLeft = Offset(tx, ty))
            }
        }
    }
    zoom?.let { ChartShowAll(it) }
    }
}

/** The ink of a line: its colour, or its tones as bands with hard edges from [bottom] up to [top]. */
private fun toneBrush(s: ChartSeries, bottom: Float, top: Float, y: (Float) -> Float): Brush {
    if (s.tones.size < 2) return SolidColor(s.tones.firstOrNull()?.color ?: s.color)
    val stops = mutableListOf<Pair<Float, Color>>()
    var from = 0f
    s.tones.forEachIndexed { i, t ->
        val to = if (i == s.tones.lastIndex) 1f else ((bottom - y(t.upTo)) / (bottom - top)).coerceIn(from, 1f)
        stops += from to t.color
        stops += to to t.color
        from = to
    }
    return Brush.verticalGradient(*stops.toTypedArray(), startY = bottom, endY = top)
}

/** Whether the line under the chart about empty slots is shown: some slots have values and some have none. */
private const val CHART_HEIGHT = 150
