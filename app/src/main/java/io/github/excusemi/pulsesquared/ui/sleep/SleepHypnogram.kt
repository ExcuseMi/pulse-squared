package io.github.excusemi.pulsesquared.ui.sleep

import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clipToBounds
import io.github.excusemi.pulsesquared.ui.health.history.chartZoom
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.Hypnogram
import io.github.excusemi.pulsesquared.history.HypnogramModel
import io.github.excusemi.pulsesquared.history.NightHeartRate
import io.github.excusemi.pulsesquared.history.NightHeartRateModel
import io.github.excusemi.pulsesquared.theme.Sw

/** The stage colours, one per hypnogram row (design/tokens.json "stage*"). */
@Composable
fun stageColor(stage: String): Color = when (stage) {
    "awake" -> Sw.colors.stageAwake
    "rem" -> Sw.colors.stageRem
    "light" -> Sw.colors.stageLight
    "deep" -> Sw.colors.stageDeep
    else -> MaterialTheme.colorScheme.outline
}

/** The name of a sleep stage ("deep", "light", "rem", "awake"); another stage as it is, capitalised. */
@Composable
fun stageName(stage: String): String = when (stage) {
    "deep" -> stringResource(R.string.sleep_stage_deep)
    "light" -> stringResource(R.string.sleep_stage_light)
    "rem" -> stringResource(R.string.sleep_stage_rem)
    "awake" -> stringResource(R.string.sleep_stage_awake)
    else -> stage.replaceFirstChar { it.uppercase() }
}

/**
 * A night as a hypnogram: one row per stage (awake on top, deep at the bottom), each stretch drawn on its own row over
 * the night's time axis (from the first stage to waking up, hour ticks); the label on the left gives the stage's minutes
 * and share. [HypnogramModel.of] is null without a timeline: the caller lists the totals instead. A timeline that does
 * not quite add up to the watch's totals ([Hypnogram.fits]) is still drawn, with one short line under it.
 *
 * With [hr] the night's heart rate is a thin line under the stages on the same time axis, its lowest and highest value
 * marked with their numbers and [averageBpm] (the watch's value for the night) in its label; a hole in the values is a
 * hole in the line. A tap on the chart, or a finger moved over it,
 * shows that moment in a small label above it ("04:12 · Deep · 52 bpm"): a drag's label goes when the finger lifts, a
 * tap's on the next tap. A pinch zooms the time axis (down to an hour, the times closer together as it does); zoomed in, a
 * drag moves along the night and a double tap or "Show all" shows the whole night again.
 */
@Composable
fun SleepHypnogram(h: Hypnogram, hr: NightHeartRate? = null, modifier: Modifier = Modifier, averageBpm: Int? = null) {
    Column(modifier.fillMaxWidth()) {
        // The labels beside the rows have a fixed room: with a large font they stay at the normal size, and every number is said again at the large one under the chart.
        val density = LocalDensity.current
        if (density.fontScale <= LABEL_FONT) HypnogramRows(h, hr, averageBpm)
        else {
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) { HypnogramRows(h, hr, averageBpm) }
            Column(Modifier.padding(top = 8.dp).testTag("sleep-stage-numbers"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                h.rows.forEach { io.github.excusemi.pulsesquared.ui.design.StatRow(stageName(it.stage), "${it.minutes} min", stageColor(it.stage)) }
                if (hr != null && averageBpm != null) io.github.excusemi.pulsesquared.ui.design.StatRow(stringResource(R.string.sleep_heart_average), "$averageBpm bpm", Sw.colors.heart)
            }
        }
        if (!h.fits) Text(stringResource(R.string.sleep_stages_differ), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun HypnogramRows(h: Hypnogram, hr: NightHeartRate?, averageBpm: Int?, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val step = MaterialTheme.colorScheme.outline
    val cursor = MaterialTheme.colorScheme.onSurface
    val tipBack = MaterialTheme.colorScheme.inverseSurface
    val tipText = MaterialTheme.colorScheme.inverseOnSurface
    val heart = Sw.colors.heart
    val measurer = rememberTextMeasurer()
    val h24 = io.github.excusemi.pulsesquared.i18n.hour24()
    val axisStyle = io.github.excusemi.pulsesquared.theme.SwType.axis.copy(color = muted)
    val colors = h.rows.associate { it.stage to stageColor(it.stage) }
    val names = h.rows.associate { it.stage to stageName(it.stage) }
    // As wide as its longest name needs ("Herzfrequenz"), so none is cut.
    val nameStyle = MaterialTheme.typography.labelMedium
    val rowNames = names.values + listOfNotNull(hr?.let { stringResource(R.string.sleep_heart_rate) })
    val labelW = with(LocalDensity.current) { maxOf(LABEL_W.dp, rowNames.maxOf { measurer.measure(it, nameStyle, maxLines = 1).size.width }.toDp() + 18.dp) }
    val summary = h.rows.joinToString(", ") { "${names.getValue(it.stage)} ${it.minutes} min ${it.percent}%" }
    val description = stringResource(R.string.sleep_stages_description, summary) +
        (hr?.let { ", " + stringResource(R.string.sleep_heart_range, it.low.bpm, it.high.bpm) } ?: "")
    // The picked minute of the night; null = no label.
    var picked by remember(h) { mutableStateOf<Int?>(null) }
    val zoom = io.github.excusemi.pulsesquared.ui.health.history.rememberChartZoom(h)
    zoom.minSpan = (60f / h.endMin.coerceAtLeast(1)).coerceAtMost(1f)
    val win = zoom.window
    val zoomed = win.zoomed
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    fun minuteAt(x: Float, width: Float): Int =
        if (!zoomed || width <= 0f) NightHeartRateModel.minuteAt(x, width, h.endMin)
        else Math.round(win.toFull(x / width) * h.endMin).coerceIn(0, h.endMin.coerceAtLeast(0))
    val moment = picked?.let { NightHeartRateModel.moment(h, hr, it) }
    val momentText = moment?.let { m ->
        listOfNotNull(clock(m.time, h24), m.stage?.let { names[it] ?: it }, m.bpm?.let { "$it bpm" }).joinToString(" · ")
    }
    Column(modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().semantics { contentDescription = description; momentText?.let { stateDescription = it } }) {
        Column(Modifier.width(labelW).padding(top = TIP_H.dp)) {
            h.rows.forEach { r ->
                Column(Modifier.height(ROW_H.dp), verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(colors.getValue(r.stage)))
                        Spacer(Modifier.width(6.dp))
                        Text(names.getValue(r.stage), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                    }
                    val share = "${r.minutes} min  ${r.percent}%" // same in every language
                    Text(share, style = MaterialTheme.typography.labelSmall, color = muted, maxLines = 1, modifier = Modifier.padding(start = 14.dp))
                }
            }
            if (hr != null) Column(Modifier.height(HR_H.dp), verticalArrangement = Arrangement.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(width = 8.dp, height = 2.dp).background(heart))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.sleep_heart_rate), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                }
                val unit = averageBpm?.let { stringResource(R.string.sleep_average, "$it") } ?: "bpm" // "bpm" is the same in every language
                Text(unit, style = MaterialTheme.typography.labelSmall, color = muted, maxLines = 1, modifier = Modifier.padding(start = 14.dp))
            }
        }
        val hrH = if (hr != null) HR_H else 0
        Canvas(
            Modifier.weight(1f).height((TIP_H + ROW_H * h.rows.size + hrH + AXIS_H).dp).testTag("sleep-chart")
                .then(if (zoomed) Modifier.clipToBounds() else Modifier)
                .chartZoom(zoom, doubleTap = false)
                .pointerInput(h, zoomed) {
                    val reset: ((Offset) -> Unit)? = if (zoomed) ({ _ -> zoom.reset() }) else null
                    detectTapGestures(onDoubleTap = reset) { p ->
                        picked = if (picked != null) null else minuteAt(p.x, size.width.toFloat())
                    }
                }
                .pointerInput(h, zoomed) {
                    // Zoomed in, a drag moves along the night; a tap still picks a moment.
                    if (zoomed) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { p -> picked = minuteAt(p.x, size.width.toFloat()) },
                        onDragEnd = { picked = null }, onDragCancel = { picked = null },
                    ) { change, _ -> picked = minuteAt(change.position.x, size.width.toFloat()) }
                },
        ) {
            val rowH = ROW_H.dp.toPx()
            val barH = rowH * 0.56f
            val minW = MIN_SEG.dp.toPx()
            val total = h.endMin
            val w = size.width
            val top = TIP_H.dp.toPx()
            val rowsBottom = top + rowH * h.rows.size
            val plotBottom = rowsBottom + hrH.dp.toPx()
            // Zoomed: the shown part of the night across the width, what lies outside cut off at the edges.
            fun xf(minute: Float) = win.toView(minute / total.coerceAtLeast(1)) * w
            fun xAt(minute: Float) = if (zoomed) xf(minute) else (minute / total.coerceAtLeast(1) * w).coerceIn(0f, w)
            fun seg(a: Int, b: Int): Pair<Float, Float> = if (!zoomed) HypnogramModel.span(a, b, total, w, minW)
                else xf(a.toFloat()).let { x0 -> x0 to (xf(b.toFloat()) - x0).coerceAtLeast(minW) }
            // Row guides and hour ticks first, recessive.
            h.rows.indices.forEach { i ->
                val cy = top + rowH * i + rowH / 2f
                drawLine(grid, Offset(0f, cy), Offset(w, cy), strokeWidth = 1f)
            }
            val labels = if (zoomed) {
                // The night's clock in the phone's zone, so the ticks fall on its own whole hours and quarters, also over a clock change.
                val utc = io.github.excusemi.pulsesquared.history.SleepTimeline.zone()
                val startMs = h.startAt.toEpochMilli()
                val from = startMs + (win.start * total * 60_000L).toLong()
                val to = startMs + (win.end * total * 60_000L).toLong()
                val axis = io.github.excusemi.pulsesquared.ui.health.history.ChartTimeAxis
                val step = axis.step(to - from)
                axis.ticks(from, to, utc, step).map { ((it - startMs) / 60_000L).toInt() to axis.text(it, step, utc, locale, h24) }
            } else buildList {
                add(0 to clock(h.start, h24))
                h.ticks.forEach { add(it.minute to (it.label.toIntOrNull()?.let { h -> io.github.excusemi.pulsesquared.i18n.ClockText.hour(h, h24) } ?: it.label)) }
                add(total to clock(h.timeAt(total), h24))
            }
            var lastRight = -100f
            // The wake-up time at the right end wins over an hour label it would touch.
            val endText = measurer.measure(labels.lastOrNull()?.second ?: "", axisStyle)
            val endX = w - endText.size.width
            labels.forEachIndexed { i, (m, text) ->
                val x = if (zoomed) xf(m.toFloat()) else m / total.toFloat() * w
                drawLine(grid, Offset(x, top), Offset(x, plotBottom), strokeWidth = 1f)
                val t = if (i == labels.lastIndex) endText else measurer.measure(text, axisStyle)
                val tx = (x - t.size.width / 2f).coerceIn(0f, (w - t.size.width).coerceAtLeast(0f))
                // A clear gap between two times (6 px let "03:04 04" read as one), the same before the wake-up time.
                val gap = 10.dp.toPx()
                val fits = tx > lastRight + gap && (i == labels.lastIndex || tx + t.size.width + gap < endX)
                if (fits) { drawText(t, topLeft = Offset(tx, plotBottom + 4f)); lastRight = tx + t.size.width }
            }
            // The step line joins one stretch to the next, so the order of the night reads at a glance.
            val all = h.rows.flatMapIndexed { i, r -> r.segments.map { i to it } }.sortedBy { it.second.startMin }
            all.zipWithNext().forEach { (a, b) ->
                if (a.first == b.first) return@forEach
                val x = seg(b.second.startMin, b.second.endMin).first
                drawLine(step, Offset(x, top + rowH * a.first + rowH / 2f), Offset(x, top + rowH * b.first + rowH / 2f), strokeWidth = 2f)
            }
            all.forEach { (i, s) ->
                val (x, sw) = seg(s.startMin, s.endMin)
                val barTop = top + rowH * i + (rowH - barH) / 2f
                drawRoundRect(colors.getValue(h.rows[i].stage), Offset(x, barTop), Size(sw, barH), CornerRadius(2.dp.toPx()))
            }
            // The heart rate: a thin line per stretch of values (a hole stays open), the lowest and highest value named.
            val pad = HR_PAD.dp.toPx()
            fun yOf(bpm: Int): Float {
                val lo = hr!!.low.bpm
                val hi = hr.high.bpm
                val f = if (hi <= lo) 0.5f else (bpm - lo) / (hi - lo).toFloat()
                return plotBottom - pad - f * (plotBottom - rowsBottom - 2 * pad)
            }
            if (hr != null) {
                val line = 1.5.dp.toPx()
                hr.runs.forEach { run ->
                    if (run.size == 1) drawCircle(heart, radius = line, center = Offset(xAt(run[0].at), yOf(run[0].bpm)))
                    run.zipWithNext().forEach { (a, b) ->
                        drawLine(heart, Offset(xAt(a.at), yOf(a.bpm)), Offset(xAt(b.at), yOf(b.bpm)), strokeWidth = line, cap = StrokeCap.Round)
                    }
                }
                val markStyle = axisStyle.copy(color = cursor)
                val r = 3.dp.toPx()
                listOfNotNull(hr.high to true, (hr.low to false).takeIf { hr.low.bpm != hr.high.bpm }).forEach { (p, above) ->
                    val c = Offset(xAt(p.at), yOf(p.bpm))
                    // Zoomed in: only the ones in the shown part.
                    if (c.x < 0f || c.x > w) return@forEach
                    drawCircle(heart, radius = r, center = c)
                    val t = measurer.measure("${p.bpm}", markStyle)
                    val tx = (c.x - t.size.width / 2f).coerceIn(0f, (w - t.size.width).coerceAtLeast(0f))
                    drawText(t, topLeft = Offset(tx, if (above) c.y - r - t.size.height else c.y + r))
                }
            }
            // The picked moment: a line through the stages and the heart rate, and its label above.
            if (moment != null && momentText != null) {
                val x = xAt(moment.minute.toFloat())
                drawLine(cursor, Offset(x, top), Offset(x, plotBottom), strokeWidth = 1.dp.toPx())
                moment.point?.let { p ->
                    drawCircle(cursor, radius = 4.dp.toPx(), center = Offset(xAt(p.at), yOf(p.bpm)))
                    drawCircle(heart, radius = 2.5.dp.toPx(), center = Offset(xAt(p.at), yOf(p.bpm)))
                }
                val t = measurer.measure(momentText, io.github.excusemi.pulsesquared.theme.SwType.small.copy(color = tipText))
                val padX = 6.dp.toPx()
                val boxW = (t.size.width + 2 * padX).coerceAtMost(w)
                val boxH = top - 3.dp.toPx()
                val bx = (x - boxW / 2f).coerceIn(0f, (w - boxW).coerceAtLeast(0f))
                drawRoundRect(tipBack, Offset(bx, 0f), Size(boxW, boxH), CornerRadius(4.dp.toPx()))
                drawText(t, topLeft = Offset(bx + padX, (boxH - t.size.height) / 2f))
            }
        }
    }
    io.github.excusemi.pulsesquared.ui.health.history.ChartShowAll(zoom)
    }
}

private fun clock(t: java.time.LocalDateTime, hour24: Boolean) = io.github.excusemi.pulsesquared.i18n.ClockText.time(t.hour, t.minute, hour24)

private const val LABEL_W = 96
/** Above this font scale the labels no longer fit their room beside the rows. */
private const val LABEL_FONT = 1.15f
private const val ROW_H = 34
private const val AXIS_H = 18
/** The band above the rows where the picked moment's label is drawn. */
private const val TIP_H = 24
/** The band of the heart rate line under the stage rows, and the room in it above and below the line for the two numbers. */
private const val HR_H = 64
private const val HR_PAD = 16
/** A one-minute wake-up is still a block this wide. */
private const val MIN_SEG = 3
