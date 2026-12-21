package io.github.excusemi.pulsesquared.ui.health.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import AppText
import java.time.LocalDate
import io.github.excusemi.pulsesquared.i18n.DateText
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow

/**
 * What the shared chart draws around the data: the unit above the y-axis, how a tick value is written, and one optional label
 * per slot on the x-axis (null = no label there). One description for every chart, so every chart gets the same axes.
 */
data class ChartAxes(
    val yUnit: String,
    val xLabels: List<String?> = emptyList(),
    val yFormat: ((Float, Float) -> String)? = null,
    /** With a fixed range: a tick at every [yStep] from its low to its high (a battery's steps), not round ones. */
    val yStep: Float? = null,
)

/** The y-axis of a chart: the snapped range [low] to [high] and the tick values at every [step]. */
data class ChartScale(val low: Float, val high: Float, val step: Float) {
    val ticks: List<Float> get() = chartTicks(low, high, step)
}

/** The smallest 1, 2 or 5 times a power of ten so that [range] holds at most [maxIntervals] steps (3 to 5 ticks). */
internal fun niceStep(range: Float, maxIntervals: Int = 4): Float {
    if (range <= 0f || !range.isFinite()) return 1f
    var power = floor(Math.log10(range.toDouble() / maxIntervals)).toInt() - 1
    while (true) {
        for (m in listOf(1f, 2f, 5f)) {
            val step = (m * 10.0.pow(power)).toFloat()
            if (ceil(range / step - 1e-4f) <= maxIntervals) return step
        }
        power++
    }
}

/** The round axis for data between [min] and [max]: bars start at 0, lines snap outwards to the step. Null for no data. */
internal fun chartScale(range: Pair<Float, Float>?, kind: ChartKind): ChartScale? {
    range ?: return null
    if (!range.first.isFinite() || !range.second.isFinite()) return null
    val lo = if (kind == ChartKind.BARS) 0f else range.first
    val hi = if (range.second <= lo) lo + 1f else range.second
    val step = niceStep(hi - lo)
    val low = if (kind == ChartKind.BARS) 0f else floor(lo / step) * step
    val high = ceil(hi / step - 1e-4f) * step
    // Far from zero a Float cannot hold low + step (1e15 + 1 is 1e15): such a range has no axis.
    return ChartScale(low, if (high <= low) low + step else high, step).takeIf { it.low.isFinite() && it.high.isFinite() && it.high > it.low }
}

/** The ticks from [low] to [high]; none for a range that is no number or that would have more than [MAX_TICKS] (never a list of a size that overflowed). */
internal fun chartTicks(low: Float, high: Float, step: Float): List<Float> {
    if (!low.isFinite() || !high.isFinite() || !step.isFinite() || step <= 0f || high < low) return emptyList()
    val count = (high - low) / step
    if (!count.isFinite() || count > MAX_TICKS) return emptyList()
    return List(Math.round(count) + 1) { low + it * step }
}

internal const val MAX_TICKS = 100

/** A tick value written without a needless decimal: 60, 2.5, 1500. */
internal fun tickText(value: Float, step: Float): String =
    if (step >= 1f || abs(value - Math.round(value)) < 1e-4f) Math.round(value).toString() else String.format(Locale.US, "%.1f", value)

/** A pace in seconds per km as m:ss. */
internal fun paceText(seconds: Float): String = Math.round(seconds).coerceAtLeast(0).let { "%d:%02d".format(it / 60, it % 60) }

/** The x labels of the day charts. */
object ChartLabels {
    /** Seven days: the weekday of every day. More: a date every [every] days, counting back from today. */
    fun days(today: LocalDate, n: Int, locale: Locale = Locale.getDefault(), every: Int = 5): List<String?> =
        List(n) { i ->
            val date = today.minusDays((n - 1 - i).toLong())
            when {
                n <= 7 -> date.format(DateText.pattern(locale, DateText.WEEKDAY))
                (n - 1 - i) % every == 0 -> date.format(DateText.pattern(locale, DateText.DAY_MONTH))
                else -> null
            }
        }

    /** 24 hourly slots: 0h, 6h, 12h and 18h ([unit]: the hour unit of the app's language, "u" in Dutch). */
    fun hours(slots: Int = 24, every: Int = 6, unit: String = "h"): List<String?> = List(slots) { if (it % every == 0) "$it$unit" else null }

    /**
     * Four labels spread over a workout: seconds under 2 minutes ("25 s"), m:ss under 10 minutes, minutes under an hour,
     * else h:mm. Needs the elapsed seconds of each slot. With [shown] (a zoomed chart) four labels over those slots
     * only, with seconds once fewer than 10 minutes are shown ("18:20 min", h:mm:ss from an hour on).
     */
    fun elapsed(elapsedSec: List<Int?>, shown: IntRange? = null): List<String?> {
        val total = elapsedSec.filterNotNull().maxOrNull() ?: return emptyList()
        val view = shown?.let { it.first.coerceAtLeast(0)..it.last.coerceAtMost(elapsedSec.lastIndex) } ?: elapsedSec.indices
        val n = view.last - view.first + 1
        if (n < 2) return List(n.coerceAtLeast(0)) { null }
        val at = setOf(0, n / 3, 2 * n / 3, n - 1)
        val span = (elapsedSec[view.last] ?: total) - (elapsedSec[view.first] ?: 0)
        val fine = shown != null && span < 600
        return List(n) { k ->
            val s = elapsedSec[view.first + k]
            when {
                k !in at || s == null -> null
                total < 120 -> "$s s"
                total < 600 -> "%d:%02d".format(s / 60, s % 60)
                fine && total < 3600 -> "%d:%02d min".format(s / 60, s % 60)
                fine -> "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60)
                total < 3600 -> "${s / 60} min"
                else -> "%d:%02d".format(s / 3600, s % 3600 / 60)
            }
        }
    }
}

/** A colour dot and a word for each series, in one row (the heart rate chart: resting and max). */
@Composable
fun ChartLegend(items: List<Pair<String, Color>>, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        items.forEach { (name, color) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                AppText(name, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
