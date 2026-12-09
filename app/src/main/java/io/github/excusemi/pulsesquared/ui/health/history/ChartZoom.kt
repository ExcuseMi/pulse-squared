package io.github.excusemi.pulsesquared.ui.health.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.DateText
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/*
 * Zoom on the time axis of a chart, shared by every time chart: pinch to zoom the time axis (never the values), a
 * horizontal drag pans while zoomed, a double tap or "Show all" shows the whole range again. A vertical drag is left to
 * the page, so the page still scrolls over a chart; unzoomed a one-finger drag is left alone too.
 */

/**
 * The part of a chart's whole time range that is shown: [start] to [end] as shares (0 to 1) of the whole. Never wider
 * than the whole, never narrower than the chart's least span.
 */
data class ChartWindow(val start: Float = 0f, val end: Float = 1f) {
    val span: Float get() = end - start
    val zoomed: Boolean get() = span < 1f - EPS

    /** Wider or narrower by [factor] (2: half the span), the share [focus] (0 to 1 of the shown part) kept in place. */
    fun zoom(factor: Float, focus: Float, minSpan: Float): ChartWindow {
        if (!factor.isFinite() || factor <= 0f) return this
        val newSpan = (span / factor).coerceIn(minSpan.coerceIn(EPS, 1f), 1f)
        val f = focus.coerceIn(0f, 1f)
        return place(start + f * span - f * newSpan, newSpan)
    }

    /** Moved by a drag of [viewShare] of the shown width: a drag to the right shows earlier times. */
    fun pan(viewShare: Float): ChartWindow = if (!viewShare.isFinite()) this else place(start - viewShare * span, span)

    /** Where a share of the whole falls in the shown part (0 to 1 inside it). */
    fun toView(full: Float): Float = (full - start) / span

    /** The share of the whole at a share of the shown part. */
    fun toFull(view: Float): Float = start + view * span

    /** The slots of [n] equal slots that are shown, at least two where there are two. */
    fun slots(n: Int): IntRange {
        if (n <= 0) return IntRange.EMPTY
        if (!zoomed) return 0 until n
        val first = floor(start * n + EPS).toInt().coerceIn(0, n - 1)
        val last = (ceil(end * n - EPS).toInt() - 1).coerceIn(first, n - 1)
        if (last == first && n > 1) return if (first + 1 < n) first..first + 1 else first - 1..first
        return first..last
    }

    companion object {
        val ALL = ChartWindow()
        private const val EPS = 1e-4f

        private fun place(start: Float, span: Float): ChartWindow {
            val s = span.coerceIn(EPS, 1f)
            val a = start.coerceIn(0f, 1f - s)
            return if (s >= 1f - EPS) ALL else ChartWindow(a, a + s)
        }

        /**
         * The least span of a chart of [slots] slots over [totalMs]: [minSlots] slots, and with a time at least
         * [minMs] (an hour). 1 (no zoom) when the whole is already that small.
         */
        fun minSpan(slots: Int, totalMs: Long? = null, minSlots: Int = MIN_SLOTS, minMs: Long = HOUR_MS): Float {
            val bySlots = if (slots > 0) minSlots.toFloat() / slots else 1f
            val byTime = if (totalMs != null && totalMs > 0) minMs.toFloat() / totalMs else 0f
            return maxOf(bySlots, byTime).coerceIn(0f, 1f)
        }
    }
}

/** The fewest slots a zoomed chart shows. */
const val MIN_SLOTS = 6
const val HOUR_MS = 3_600_000L
const val CHART_SHOW_ALL_TAG = "chart-show-all"

/**
 * The zoom of one chart: the shown [window], its least span [minSpan]. Remember it with [rememberChartZoom]; charts
 * over the same time ([linked]) share one window, so zooming one zooms all.
 */
@Stable
class ChartZoomState(minSpan: Float = 0f, private val shared: MutableState<ChartWindow> = mutableStateOf(ChartWindow.ALL)) {
    var window by shared
    var minSpan: Float = minSpan
    val zoomed: Boolean get() = window.zoomed

    /** The plot's left and right edge in px within the gestures' area, set where the chart is drawn (-1: the whole width). */
    var plotLeft: Float = 0f
    var plotRight: Float = -1f

    fun zoom(factor: Float, focus: Float) { window = window.zoom(factor, focus, minSpan) }
    fun pan(viewShare: Float) { window = window.pan(viewShare) }
    fun reset() { window = ChartWindow.ALL }

    /** Another chart's zoom on the same window, with its own plot edges. */
    fun linked(): ChartZoomState = ChartZoomState(minSpan, shared)
}

/** A zoom that starts over (the whole range) when one of [keys] changes: another range chosen, another night. */
@Composable
fun rememberChartZoom(vararg keys: Any?): ChartZoomState = remember(*keys) { ChartZoomState() }

/**
 * Pinch on the time axis, a horizontal drag to pan while zoomed, and with [doubleTap] a double tap to show all (a chart
 * with its own taps passes false and resets in its own tap detector).
 */
fun Modifier.chartZoom(state: ChartZoomState, doubleTap: Boolean = true): Modifier {
    val gestures = pointerInput(state) { zoomGestures(state) }
    if (!doubleTap) return gestures
    return gestures.pointerInput(state, state.zoomed) {
        if (state.zoomed) detectTapGestures(onDoubleTap = { state.reset() })
    }
}

private suspend fun PointerInputScope.zoomGestures(state: ChartZoomState) = awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false)
    var pinched = false
    var panning = false
    var vertical = false
    var drag = Offset.Zero
    val slop = viewConfiguration.touchSlop
    while (true) {
        val event = awaitPointerEvent()
        val down = event.changes.filter { it.pressed }
        if (down.isEmpty()) break
        val left = state.plotLeft
        val right = if (state.plotRight > left) state.plotRight else size.width.toFloat()
        val w = (right - left).coerceAtLeast(1f)
        if (down.size >= 2) {
            pinched = true
            val a = down[0]
            val b = down[1]
            // Horizontal only: the change of the fingers' distance across; fingers above each other use the plain distance.
            val before = abs(a.previousPosition.x - b.previousPosition.x)
            val now = abs(a.position.x - b.position.x)
            val factor = if (before > PINCH_MIN_PX && now > PINCH_MIN_PX) now / before else event.calculateZoom()
            val focus = ((a.position.x + b.position.x) / 2f - left) / w
            val moved = ((a.position.x + b.position.x) - (a.previousPosition.x + b.previousPosition.x)) / 2f / w
            state.zoom(factor, focus)
            if (state.zoomed) state.pan(moved)
            event.changes.forEach { it.consume() }
        } else if (!pinched && !vertical && state.zoomed) {
            val c = down[0]
            val d = c.positionChange()
            if (!panning) {
                drag += d
                if (abs(drag.x) > slop && abs(drag.x) > abs(drag.y)) panning = true
                else if (abs(drag.y) > slop) vertical = true
            }
            if (panning) {
                state.pan(d.x / w)
                c.consume()
            }
        }
    }
}

private const val PINCH_MIN_PX = 24f

/** "Show all" under a zoomed chart, at the right, in the text ink; nothing while the whole range is shown. */
@Composable
fun ChartShowAll(state: ChartZoomState, modifier: Modifier = Modifier) {
    if (!state.zoomed) return
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Text(
            stringResource(R.string.chart_show_all),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.clip(MaterialTheme.shapes.small).clickable { state.reset() }
                .padding(horizontal = 8.dp, vertical = 4.dp).testTag(CHART_SHOW_ALL_TAG),
        )
    }
}

/** How far apart the labels of a time axis are: a day or more, hours or minutes. */
enum class ChartTimeUnit { DAY, HOUR, MINUTE }

data class ChartTimeStep(val unit: ChartTimeUnit, val every: Int) {
    val ms: Long get() = every * when (unit) { ChartTimeUnit.DAY -> 24 * HOUR_MS; ChartTimeUnit.HOUR -> HOUR_MS; ChartTimeUnit.MINUTE -> 60_000L }
}

/**
 * The times of a time axis, about three to five labels for any span: dates for days, whole hours for a day or so,
 * quarter or half hours for an hour or two.
 */
object ChartTimeAxis {
    fun step(spanMs: Long): ChartTimeStep {
        val h = spanMs.toDouble() / HOUR_MS
        return when {
            h >= 72 -> ChartTimeStep(ChartTimeUnit.DAY, ceil(h / 24 / 4).toInt().coerceAtLeast(1))
            h >= 36 -> ChartTimeStep(ChartTimeUnit.HOUR, 12)
            h >= 16 -> ChartTimeStep(ChartTimeUnit.HOUR, 6)
            h >= 8 -> ChartTimeStep(ChartTimeUnit.HOUR, 3)
            h >= 4 -> ChartTimeStep(ChartTimeUnit.HOUR, 2)
            h >= 2 -> ChartTimeStep(ChartTimeUnit.HOUR, 1)
            h >= 1.25 -> ChartTimeStep(ChartTimeUnit.MINUTE, 30)
            else -> ChartTimeStep(ChartTimeUnit.MINUTE, 15)
        }
    }

    /** The label times from [fromMs] to [toMs] in [zone]: midnights (every [ChartTimeStep.every]th day), whole hours, quarters. */
    fun ticks(fromMs: Long, toMs: Long, zone: ZoneId, step: ChartTimeStep = step(toMs - fromMs)): List<Long> {
        if (toMs < fromMs) return emptyList()
        val out = mutableListOf<Long>()
        var t: ZonedDateTime = Instant.ofEpochMilli(fromMs).atZone(zone).truncatedTo(ChronoUnit.DAYS)
        while (out.size < TICK_LIMIT) {
            val ms = t.toInstant().toEpochMilli()
            if (ms > toMs) break
            val keep = step.unit != ChartTimeUnit.DAY || t.toLocalDate().toEpochDay() % step.every == 0L
            if (ms >= fromMs && keep) out += ms
            t = when (step.unit) {
                ChartTimeUnit.DAY -> t.plusDays(1).truncatedTo(ChronoUnit.DAYS)
                ChartTimeUnit.HOUR -> t.plusHours(step.every.toLong())
                ChartTimeUnit.MINUTE -> t.plusMinutes(step.every.toLong())
            }
        }
        return out
    }

    /** A label: the date ("5 Dec") for days and at midnight between hours, else the time ("14:00", "6 PM", "2:15 PM"). */
    fun text(ms: Long, step: ChartTimeStep, zone: ZoneId, locale: Locale, hour24: Boolean): String {
        val t = Instant.ofEpochMilli(ms).atZone(zone)
        val midnight = t.hour == 0 && t.minute == 0
        return if (step.unit == ChartTimeUnit.DAY || (step.unit == ChartTimeUnit.HOUR && midnight)) {
            t.format(DateText.pattern(locale, DateText.DAY_MONTH)).trimEnd('.')
        } else if (!hour24 && t.minute == 0) ClockText.hour(t.hour, false, locale) // "6 PM": "6:00 PM" leaves little room
        else ClockText.time(t.hour, t.minute, hour24, locale)
    }

    /**
     * One label or null per slot [from] to [to] (inclusive) of a chart whose slot i is at [slotMs]: a label at the first
     * slot at or after each tick.
     */
    fun slotLabels(slotMs: (Int) -> Long, from: Int, to: Int, zone: ZoneId, locale: Locale, hour24: Boolean): List<String?> {
        if (to < from) return emptyList()
        val step = step(slotMs(to) - slotMs(from))
        val ticks = ArrayDeque(ticks(slotMs(from), slotMs(to), zone, step))
        return (from..to).map { i ->
            val at = slotMs(i)
            var hit: Long? = null
            while (ticks.isNotEmpty() && ticks.first() <= at) hit = ticks.removeFirst()
            hit?.let { text(it, step, zone, locale, hour24) }
        }
    }

    private const val TICK_LIMIT = 200
}

/** The times of a chart's slots for the labels of a zoomed view: slot i is at [slotMs]. */
class ChartTime(val zone: ZoneId, val locale: Locale, val hour24: Boolean, val slotMs: (Int) -> Long)
