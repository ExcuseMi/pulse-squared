package io.github.excusemi.pulsesquared.ui.tide

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.tide.Level
import io.github.excusemi.pulsesquared.tide.MarineReport
import io.github.excusemi.pulsesquared.tide.TideCurve
import io.github.excusemi.pulsesquared.tide.TideText
import io.github.excusemi.pulsesquared.ui.health.history.chartZoom

/** Hours shown before and after now. */
private const val BEFORE_H = 6
private const val AFTER_H = 30

/** The levels inside the window around [nowSec] (one hour beyond each end, so the line reaches the edges). */
internal fun window(levels: List<Level>, nowSec: Long): List<Level> =
    levels.filter { it.atSec >= nowSec - (BEFORE_H + 1) * 3600 && it.atSec <= nowSec + (AFTER_H + 1) * 3600 }

/**
 * The tide curve from 6 h before now to 30 h after: one line in the tide colour over a faint fill, now as a vertical
 * line with a dot, high and low water labelled with their time, six-hour ticks in the sea point's time. A pinch zooms
 * the time axis (down to three hours), the ticks closer together as it does; the height scale stays that of the whole.
 */
@Composable
fun TideChart(report: MarineReport, nowSec: Long, modifier: Modifier = Modifier) {
    val line = Sw.colors.tide
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val surface = MaterialTheme.colorScheme.surfaceContainer
    val measurer = rememberTextMeasurer()
    val h24 = io.github.excusemi.pulsesquared.i18n.hour24()
    val feet = io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val axis = io.github.excusemi.pulsesquared.theme.SwType.axis.copy(color = muted)
    val label = io.github.excusemi.pulsesquared.theme.SwType.axis.copy(color = ink)
    val pts = window(report.levels, nowSec)
    val zoom = io.github.excusemi.pulsesquared.ui.health.history.rememberChartZoom(report)
    zoom.minSpan = MIN_ZOOM_H / (BEFORE_H + AFTER_H).toFloat()
    val whole = nowSec - BEFORE_H * 3600 to nowSec + AFTER_H * 3600
    val win = zoom.window
    val start = whole.first + (win.start * (whole.second - whole.first)).toLong()
    val end = whole.first + (win.end * (whole.second - whole.first)).toLong()
    val extremes = TideCurve.extremes(report.levels).filter { it.atSec in start..end }
    val high = androidx.compose.ui.res.stringResource(io.github.excusemi.pulsesquared.R.string.tide_high)
    val low = androidx.compose.ui.res.stringResource(io.github.excusemi.pulsesquared.R.string.tide_low)
    val nowWord = androidx.compose.ui.res.stringResource(io.github.excusemi.pulsesquared.R.string.tide_chart_now)
    val summary = extremes.joinToString(", ") { "${if (it.high) high else low} ${TideText.clock(it.atSec, report.utcOffsetSeconds, h24)} ${TideText.height(it.m, feet, locale)}" }
    val described = androidx.compose.ui.res.stringResource(io.github.excusemi.pulsesquared.R.string.tide_curve_description, summary)
    androidx.compose.foundation.layout.Column(modifier.fillMaxWidth()) {
    Canvas(Modifier.fillMaxWidth().height(196.dp).testTag(TIDE_CHART_TAG).semantics { contentDescription = described }
        .chartZoom(zoom)) {
        if (pts.size < 2) return@Canvas
        val top = 18.dp.toPx()
        // Below the plot: a band for the low water times, then the hour axis, so the two never meet.
        val axisH = 14.dp.toPx()
        val bottom = size.height - axisH - 18.dp.toPx()
        val lo = pts.minOf { it.m }
        val hi = pts.maxOf { it.m }
        val span = (hi - lo).coerceAtLeast(0.2)
        fun x(t: Long) = ((t - start).toFloat() / (end - start)) * size.width
        fun y(m: Double) = (bottom - (m - lo) / span * (bottom - top)).toFloat()
        // Six-hour ticks in the sea point's own time, recessive; zoomed in, closer together.
        val off = report.utcOffsetSeconds
        val zoomed = win.zoomed
        val axisZone = java.time.ZoneOffset.ofTotalSeconds(off)
        val step = io.github.excusemi.pulsesquared.ui.health.history.ChartTimeAxis.step((end - start) * 1000)
        val zoomTicks = if (zoomed) io.github.excusemi.pulsesquared.ui.health.history.ChartTimeAxis.ticks(start * 1000 + 1, end * 1000 - 1, axisZone, step).map { it / 1000 } else emptyList()
        val ticks = if (zoomed) zoomTicks else generateSequence(((start + off) / 21600 + 1) * 21600 - off) { it + 21600 }.takeWhile { it < end }.toList()
        ticks.forEach { tick ->
            val tx = x(tick)
            drawLine(grid, Offset(tx, top), Offset(tx, bottom), strokeWidth = 1f)
            // A whole hour: "18:00", or "6 PM" where the phone shows 12 hours (six full times do not fit side by side).
            val text = when {
                zoomed -> io.github.excusemi.pulsesquared.ui.health.history.ChartTimeAxis.text(tick * 1000, step, axisZone, locale, h24)
                h24 -> TideText.clock(tick, off)
                else -> io.github.excusemi.pulsesquared.i18n.ClockText.hour(((tick + off) / 3600 % 24).toInt().let { if (it < 0) it + 24 else it }, false)
            }
            val t = measurer.measure(text, axis)
            drawText(t, topLeft = Offset((tx - t.size.width / 2f).coerceIn(0f, size.width - t.size.width), size.height - axisH))
        }
        // A smooth line through the hours (Catmull-Rom as cubic curves), clipped to the window.
        val path = Path()
        val p = pts.map { Offset(x(it.atSec), y(it.m)) }
        path.moveTo(p[0].x, p[0].y)
        for (i in 0 until p.lastIndex) {
            val p0 = p[maxOf(i - 1, 0)]
            val p1 = p[i]
            val p2 = p[i + 1]
            val p3 = p[minOf(i + 2, p.lastIndex)]
            path.cubicTo(p1.x + (p2.x - p0.x) / 6f, p1.y + (p2.y - p0.y) / 6f, p2.x - (p3.x - p1.x) / 6f, p2.y - (p3.y - p1.y) / 6f, p2.x, p2.y)
        }
        val fill = Path().apply { addPath(path); lineTo(p.last().x, bottom); lineTo(p.first().x, bottom); close() }
        clipRect(0f, 0f, size.width, size.height) {
            drawPath(fill, line.copy(alpha = 0.12f))
            drawPath(path, line, style = Stroke(2.dp.toPx()))
        }
        // High and low water: a small dot, the time above a high and below a low.
        extremes.forEach { e ->
            val c = Offset(x(e.atSec), y(e.m))
            drawCircle(surface, 5.dp.toPx(), c)
            drawCircle(line, 3.dp.toPx(), c)
            val t = measurer.measure(TideText.clock(e.atSec, off, h24), label)
            val ty = if (e.high) c.y - t.size.height - 4f else c.y + 6f
            drawText(t, topLeft = Offset((c.x - t.size.width / 2f).coerceIn(0f, size.width - t.size.width), ty.coerceIn(0f, size.height - t.size.height)))
        }
        // Now: a vertical line and a dot with a ring in the surface colour.
        if (nowSec !in start..end) return@Canvas
        val nx = x(nowSec)
        drawLine(ink.copy(alpha = 0.6f), Offset(nx, top - 8f), Offset(nx, bottom), strokeWidth = 1.5.dp.toPx())
        TideCurve.levelAt(report.levels, nowSec)?.let { m ->
            val c = Offset(nx, y(m))
            drawCircle(surface, 7.dp.toPx(), c)
            drawCircle(ink, 5.dp.toPx(), c)
        }
        val n = measurer.measure(nowWord, axis)
        drawText(n, topLeft = Offset((nx + 4f).coerceAtMost(size.width - n.size.width), 0f))
    }
    io.github.excusemi.pulsesquared.ui.health.history.ChartShowAll(zoom)
    }
}

const val TIDE_CHART_TAG = "tide-chart"

/** The narrowest zoom of the tide curve, in hours: a few hourly levels. */
private const val MIN_ZOOM_H = 3f
