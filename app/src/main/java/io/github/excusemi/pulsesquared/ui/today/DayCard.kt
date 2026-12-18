package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.material.icons.outlined.Info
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.LabelAction
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.health.history.ChartKind
import io.github.excusemi.pulsesquared.ui.health.history.ChartLabels
import io.github.excusemi.pulsesquared.ui.health.history.HistoryRange
import io.github.excusemi.pulsesquared.ui.health.history.chartScale
import io.github.excusemi.pulsesquared.ui.health.history.text
import io.github.excusemi.pulsesquared.ui.health.history.tickText

/** The order of the categories in a stacked bar, from the baseline up: neighbours far apart in colour. */
internal val BAR_ORDER = listOf(DayPart.WALK, DayPart.CYCLE, DayPart.RUN, DayPart.OTHER)

/** Each category's own colour, fixed per activity (never by rank); any further type is in OTHER. */
@Composable
internal fun partColor(p: DayPart): Color {
    val c = Sw.colors
    return when (p) {
        DayPart.WALK -> c.actWalk
        DayPart.RUN -> c.actRun
        DayPart.CYCLE -> c.actCycle
        DayPart.OTHER -> c.actOther
    }
}

@Composable
internal fun partName(p: DayPart): String = stringResource(
    when (p) {
        DayPart.WALK -> R.string.today_walking
        DayPart.RUN -> R.string.today_running
        DayPart.CYCLE -> R.string.today_cycling
        DayPart.OTHER -> R.string.today_day_other
    },
)

/** "1 h 31 m", "48 m", "< 1 m" (and "0 m" for nothing). */
@Composable
internal fun dayDuration(seconds: Int): String {
    if (seconds in 1..59) return stringResource(R.string.today_day_under_minute)
    val (h, m) = DayActivity.hoursMinutes(seconds)
    return if (h > 0) stringResource(R.string.today_day_hm, h, m) else stringResource(R.string.today_day_m, m)
}

/**
 * "Your day": a donut of the day's active time by the watch's categories, the active time in its middle, and a legend
 * with each category's time, largest first. Only the categories the watch names are drawn: the rest of the day is not
 * a category of the watch, and what it measured outside them is not known, so no "rest of the day" slice. A category
 * under two minutes is left out as the watch's noise. The same categories per day are under Trends ([ActivityTrendCard]).
 * Nothing while no category has two minutes today.
 */
@Composable
fun DayCard(activity: DayActivity?) {
    // A category under two minutes is left out; nothing on the card while every one is that small.
    if (activity == null || activity.shownSlices.isEmpty()) return
    val slices = activity.shownSlices
    val active = dayDuration(activity.activeSeconds)
    val parts = slices.map { (p, s) -> "${partName(p)} ${dayDuration(s)}" }.joinToString(", ")
    val description = stringResource(R.string.today_day_description, active, parts) + ". " + stringResource(R.string.today_day_by_watch)
    var info by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    SwCard(Modifier.testTag("today-day")) {
        // Where the parts come from in a small info icon, not as a line under the card.
        SectionLabel(stringResource(R.string.today_day_title), action = {
            androidx.compose.material3.IconButton(onClick = { info = true }, modifier = Modifier.size(32.dp).testTag("today-day-info")) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.Info, contentDescription = stringResource(R.string.today_day_info_title),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        })
        // The legend beside the donut where it has room, under it on a narrow phone or at a large font size.
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = description }) {
            val legendWidth = maxWidth - DONUT_SIZE - 20.dp
            val beside = legendWidth >= 150.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale
            val donut = @Composable {
                Donut(slices.map { (p, s) -> partColor(p) to s }, Modifier.size(DONUT_SIZE)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(active, style = SwType.medium.copy(fontSize = 18.sp, lineHeight = 22.sp), color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                        Text(stringResource(R.string.today_day_active), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            val legend = @Composable { m: Modifier ->
                Column(m, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    slices.forEach { (p, s) -> LegendRow(p, dayDuration(s)) }
                }
            }
            if (beside) Row(verticalAlignment = Alignment.CenterVertically) {
                donut()
                Spacer(Modifier.width(20.dp))
                legend(Modifier.weight(1f))
            } else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.inner)) {
                donut()
                legend(Modifier.fillMaxWidth())
            }
        }
    }
    if (info) io.github.excusemi.pulsesquared.ui.design.SwDialog(stringResource(R.string.today_day_info_title), { info = false },
        confirm = stringResource(R.string.ok), onConfirm = { info = false }) {
        Text(stringResource(R.string.today_day_info), style = MaterialTheme.typography.bodyMedium)
    }
}

/** One legend line: the part's dot and name, its time. */
@Composable
private fun LegendRow(p: DayPart, value: String) {
    Row(Modifier.fillMaxWidth().testTag("today-day-part-${p.name}"), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 6.dp).size(8.dp).clip(CircleShape).background(partColor(p)))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            // Two lines at a large font size rather than a name cut short.
            Text(partName(p), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
        Spacer(Modifier.width(8.dp))
        Text(value, style = SwType.value, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

private val DONUT_SIZE = 116.dp

/** A ring of [slices] (colour, size) from twelve o'clock clockwise, a thin gap of the card's colour between them. */
@Composable
private fun Donut(slices: List<Pair<Color, Int>>, modifier: Modifier, content: @Composable () -> Unit) {
    val gapColor = MaterialTheme.colorScheme.surfaceContainer
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(DONUT_SIZE)) {
            val stroke = 14.dp.toPx()
            val arc = Size(size.width - stroke, size.height - stroke)
            val tl = Offset(stroke / 2, stroke / 2)
            val sweeps = donutSweeps(slices.map { it.second })
            val gapDeg = if (slices.size > 1) Math.toDegrees((2.dp.toPx() / (arc.width / 2)).toDouble()).toFloat() else 0f
            var start = -90f
            sweeps.forEachIndexed { i, sweep ->
                drawArc(slices[i].first, start + gapDeg / 2, (sweep - gapDeg).coerceAtLeast(0.6f), false, tl, arc, style = Stroke(stroke))
                start += sweep
            }
            if (sweeps.isEmpty()) drawArc(gapColor, 0f, 360f, false, tl, arc, style = Stroke(stroke))
        }
        content()
    }
}

/**
 * The degrees of each slice: in proportion, but a slice that has time is never thinner than [MIN_SWEEP] (a few seconds
 * of running stay visible); what that adds is taken from the largest slice.
 */
internal fun donutSweeps(values: List<Int>): List<Float> {
    val total = values.sum().toFloat()
    if (total <= 0f) return emptyList()
    val raw = values.map { 360f * it / total }
    val lifted = raw.map { if (it > 0f) maxOf(it, MIN_SWEEP) else 0f }
    val extra = lifted.sum() - 360f
    val big = lifted.indices.maxByOrNull { lifted[it] } ?: return lifted
    return lifted.mapIndexed { i, s -> if (i == big) s - extra else s }
}

internal const val MIN_SWEEP = 5f

/** The slot of [today] among [dates]; -1 when the dates do not hold it (a period stepped back). Pure. */
internal fun todaySlot(dates: List<LocalDate>, today: LocalDate): Int = dates.indexOf(today)

/**
 * The active time of each day as a stacked bar ([BAR_ORDER]), in minutes, with the axes of the app's other charts; today's
 * slot has a faint band behind it and its label in the text colour. A day without data stays empty.
 */
@Composable
internal fun ActiveBars(c: DayCompare, today: LocalDate, modifier: Modifier, realToday: LocalDate = today) {
    // The band and the ink label only on the real today: a week stepped back has no "today" slot.
    val todayAt = todaySlot(c.dates, realToday)
    val measurer = rememberTextMeasurer()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val style = SwType.axis.copy(color = muted)
    val todayStyle = style.copy(color = MaterialTheme.colorScheme.onSurface)
    val grid = MaterialTheme.colorScheme.outline
    val colors = BAR_ORDER.associateWith { partColor(it) }
    val labels = ChartLabels.days(today, c.dates.size, LocalConfiguration.current.locales[0])
    val minutes = c.days.map { d -> d?.let { a -> BAR_ORDER.map { (a.seconds[it] ?: 0) / 60f } } }
    Canvas(modifier) {
        val totals = minutes.map { it?.sum() }
        val scale = chartScale(0f to (totals.filterNotNull().maxOrNull()?.takeIf { it > 0f } ?: 60f), ChartKind.BARS) ?: return@Canvas
        val tickTexts = scale.ticks.map { tickText(it, scale.step) }
        val tickSizes = tickTexts.map { measurer.measure(it, style).size }
        val unit = measurer.measure("min", style)
        val left = (tickSizes.maxOfOrNull { it.width } ?: 0) + 6f
        val top = unit.size.height + 4f + (tickSizes.maxOfOrNull { it.height } ?: 0) / 2f
        val bottom = unit.size.height + 4f
        val plotW = (size.width - left).coerceAtLeast(1f)
        val plotH = (size.height - top - bottom).coerceAtLeast(1f)
        val base = top + plotH
        fun y(v: Float) = base - ((v - scale.low) / (scale.high - scale.low)).coerceIn(0f, 1f) * plotH
        drawText(measurer, "min", Offset(0f, 0f), style)
        val n = c.dates.size
        val slot = plotW / n
        // Today: a faint band behind its slot.
        if (todayAt >= 0) drawRoundRect(grid.copy(alpha = 0.45f), Offset(left + slot * todayAt + slot * 0.06f, top - 2f), Size(slot * 0.88f, plotH + 2f), CornerRadius(3.dp.toPx()))
        scale.ticks.forEachIndexed { i, t ->
            val ty = y(t)
            drawLine(grid, Offset(left, ty), Offset(size.width, ty), strokeWidth = if (i == 0) 2f else 1f)
            drawText(measurer, tickTexts[i], Offset(left - 6f - tickSizes[i].width, ty - tickSizes[i].height / 2f), style)
        }
        var lastRight = -1f
        labels.forEachIndexed { i, text ->
            val isToday = i == todayAt
            if (text == null) return@forEachIndexed
            val m = measurer.measure(text, if (isToday) todayStyle else style)
            val x = (left + slot * (i + 0.5f) - m.size.width / 2f).coerceIn(left, (size.width - m.size.width).coerceAtLeast(left))
            if (x > lastRight + 4f) {
                drawText(m, topLeft = Offset(x, base + 4f))
                lastRight = x + m.size.width
            }
        }
        val bar = (slot * 0.6f).coerceAtMost(28.dp.toPx())
        val gap = 2.dp.toPx()
        val radius = minOf(4.dp.toPx(), bar / 2)
        minutes.forEachIndexed { i, parts ->
            parts ?: return@forEachIndexed
            val x = left + slot * (i + 0.5f) - bar / 2
            var from = 0f
            val lastShown = parts.indexOfLast { it > 0f }
            parts.forEachIndexed { k, v ->
                if (v <= 0f) return@forEachIndexed
                val yTop = y(from + v)
                val yBottom = y(from) - if (from > 0f) gap else 0f
                val h = (yBottom - yTop).coerceAtLeast(1f)
                val color = colors.getValue(BAR_ORDER[k])
                if (k == lastShown) {
                    // The top segment: rounded at the top only.
                    drawRoundRect(color, Offset(x, yTop), Size(bar, h), CornerRadius(radius))
                    if (h > radius) drawRect(color, Offset(x, yTop + h - radius), Size(bar, radius))
                } else drawRect(color, Offset(x, yTop), Size(bar, h))
                from += v
            }
        }
    }
}
