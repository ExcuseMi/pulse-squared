package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.HourlyHeart
import io.github.excusemi.pulsesquared.history.HrTrust
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import org.avmedia.gshockapi.model.HeartRateSlot
import java.time.LocalDate
import java.time.LocalDateTime

/** One 2-minute value of the day: [minute] after midnight, [dim]: the watch does not trust it. */
data class HeartDayPoint(val minute: Int, val bpm: Int, val dim: Boolean = false)

/** Today's heart rate in the detail it is stored in. [low] and [high]: the scale, a round number just under the lowest value and over the highest. */
data class HeartDay(val points: List<HeartDayPoint>, val low: Int, val high: Int) {
    /** The stretches measured without a break: a line never runs over a time without measurements. */
    val runs: List<List<HeartDayPoint>> = points.fold(mutableListOf<MutableList<HeartDayPoint>>()) { acc, p ->
        val last = acc.lastOrNull()?.last()
        if (last != null && p.dim == last.dim && p.minute - last.minute <= BREAK_MIN) acc.last() += p else acc += mutableListOf(p)
        acc
    }

    /** The value nearest to [minute], within [NEAR_MIN]; null where nothing was measured. */
    fun near(minute: Int): HeartDayPoint? = points.minByOrNull { kotlin.math.abs(it.minute - minute) }?.takeIf { kotlin.math.abs(it.minute - minute) <= NEAR_MIN }

    companion object {
        /** Values further apart than this are two stretches (the watch stores one per 2 minutes; a few may miss). */
        const val BREAK_MIN = 10
        const val NEAR_MIN = 15

        /**
         * The day [day] up to [now] from its [slots]; null without a value. As the hourly chart has it: values the watch
         * does not trust show dimmed, and only in an hour without a trusted one.
         */
        fun of(slots: List<HeartRateSlot>, day: LocalDate, now: LocalDateTime): HeartDay? {
            val real = slots.filter { it.time.toLocalDate() == day && !it.time.isAfter(now) && it.bpm in HourlyHeart.MIN_BPM..HourlyHeart.MAX_BPM }
                .distinctBy { it.time }.sortedBy { it.time }
            val trustedHours = real.filter { HrTrust.trusted(it.reliability) }.map { it.time.hour }.toSet()
            val points = real.filter { HrTrust.trusted(it.reliability) || it.time.hour !in trustedHours }
                .map { HeartDayPoint(it.time.hour * 60 + it.time.minute, it.bpm, !HrTrust.trusted(it.reliability)) }
            if (points.isEmpty()) return null
            val (lo, hi) = DayTimelineModel.hrRange(points.minOf { it.bpm }, points.maxOf { it.bpm })
            return HeartDay(points, lo, hi)
        }
    }
}

private val HEART_DAY_PLOT = 104.dp

/**
 * Today's heart rate as a fine line over 24 hours, times without a measurement left empty; [low] and [high] (the numbers
 * beside it) for a screen reader. A tap or a drag reads one value: "14:02 · 81 bpm". [nowMin]: now, dashed.
 */
@Composable
fun HeartDayChart(d: HeartDay, nowMin: Int?, low: Int?, high: Int?, hour24: Boolean) {
    val locale = LocalConfiguration.current.locales[0]
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    val at = selected?.let { d.near(it) }
    val readout = selected?.let { s -> (at?.minute ?: s).let { ClockText.time(it / 60, it % 60, hour24, locale) } + " · " + (at?.bpm ?: "--") + " bpm" }
    val description = stringResource(R.string.today_heart_rate) + ": " +
        stringResource(R.string.today_dayline_desc_heart, low ?: d.points.minOf { it.bpm }, high ?: d.points.maxOf { it.bpm })
    val measurer = rememberTextMeasurer()
    val style = scaleStyle()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val fg = MaterialTheme.colorScheme.onSurface
    val grid = MaterialTheme.colorScheme.outline
    val card = MaterialTheme.colorScheme.surfaceContainer
    val heart = Sw.colors.heart
    val nowText = stringResource(R.string.today_now)
    val nowStyle = style.copy(color = fg, fontWeight = FontWeight.Medium)
    val current by rememberUpdatedState(selected)
    val last by rememberUpdatedState(nowMin ?: (24 * 60 - 1))
    val labelH = with(LocalDensity.current) { measurer.measure("0", style).size.height.toDp() }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).testTag("today-heart-fine")) {
        Text(readout ?: "bpm", style = SwType.small, maxLines = 1, color = if (readout == null) muted else fg,
            fontWeight = if (readout == null) FontWeight.Normal else FontWeight.Medium,
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp).then(if (readout == null) Modifier else Modifier.testTag("today-heart-value")))
        Canvas(Modifier.fillMaxWidth().height(HEART_DAY_PLOT + labelH + 6.dp).testTag("today-heart-fine-chart").semantics { contentDescription = description }
            .minuteCursor({ last }, measurer, style, { current }) { selected = it }) {
            val plotW = plotWidth(measurer, style, this, size.width)
            val tickH = measurer.measure("0", style).size.height.toFloat()
            val top = tickH / 2f
            val base = HEART_DAY_PLOT.toPx()
            fun x(min: Int) = min / (24 * 60f) * plotW
            fun y(v: Int) = base - ((v - d.low).toFloat() / (d.high - d.low)).coerceIn(0f, 1f) * (base - top)
            // The scale: its floor, middle and top, with their numbers in the gutter.
            listOf(d.low, (d.low + d.high) / 2, d.high).forEach { v ->
                if (v == d.low) drawLine(grid, Offset(0f, y(v)), Offset(plotW, y(v)), 1.dp.toPx())
                else dashed(grid.copy(alpha = 0.6f), Offset(0f, y(v)), Offset(plotW, y(v)))
                measurer.measure(v.toString(), style).let { m -> drawText(m, topLeft = Offset(size.width - m.size.width, y(v) - m.size.height / 2f)) }
            }
            d.runs.forEach { run ->
                val color = if (run.first().dim) lerp(card, heart, DIM_ALPHA) else heart
                if (run.size == 1) {
                    drawCircle(color, 1.5.dp.toPx(), Offset(x(run[0].minute), y(run[0].bpm)))
                    return@forEach
                }
                val line = Path().apply { run.forEachIndexed { i, p -> if (i == 0) moveTo(x(p.minute), y(p.bpm)) else lineTo(x(p.minute), y(p.bpm)) } }
                if (!run.first().dim) drawPath(Path().apply {
                    addPath(line)
                    lineTo(x(run.last().minute), base)
                    lineTo(x(run.first().minute), base)
                    close()
                }, heart.copy(alpha = 0.12f))
                drawPath(line, color, style = Stroke(1.25.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            val labelY = base + 4.dp.toPx()
            var nowSpan: ClosedFloatingPointRange<Float>? = null
            nowMin?.let { now ->
                dashed(muted.copy(alpha = 0.7f), Offset(x(now), top), Offset(x(now), base))
                val m = measurer.measure(nowText, nowStyle)
                val lx = (x(now) - m.size.width / 2f).coerceIn(0f, plotW - m.size.width)
                drawText(m, topLeft = Offset(lx, labelY))
                nowSpan = (lx - 4.dp.toPx())..(lx + m.size.width + 4.dp.toPx())
            }
            listOf(0, 6, 12, 18, 24).forEach { h ->
                val m = measurer.measure(hourLabel(h, hour24), style)
                val lx = (x(h * 60) - m.size.width / 2f).coerceIn(0f, plotW - m.size.width)
                val span = nowSpan
                if (span == null || lx + m.size.width < span.start || lx > span.endInclusive) drawText(m, topLeft = Offset(lx, labelY))
            }
            selected?.let { s -> x(at?.minute ?: s).let { drawLine(fg.copy(alpha = 0.5f), Offset(it, top), Offset(it, base), 1.dp.toPx()) } }
            // The latest value, or the chosen one, as the one dot.
            (if (selected != null) at else d.points.last())?.let { p ->
                drawCircle(card, 4.5.dp.toPx(), Offset(x(p.minute), y(p.bpm)))
                drawCircle(if (p.dim) lerp(card, heart, 0.5f) else heart, 3.dp.toPx(), Offset(x(p.minute), y(p.bpm)))
            }
        }
    }
}
