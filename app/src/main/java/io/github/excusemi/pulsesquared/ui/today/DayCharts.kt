package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType

/*
 * The day hour by hour, one measure per chart in its own card: the steps of each hour in the Steps card, the heart rate
 * of each hour as a sparkline in the Heart rate card. Both run 0 to 24 h across the same width (a narrow gutter on the
 * right for the scale), so their hours line up from one card to the next. A tap or a drag puts a cursor on an hour; the
 * line above the chart then reads that hour's values.
 */

/** The steps chart's plot, without the hour labels. */
private val STEPS_PLOT = 88.dp

/** The heart rate sparkline. */
private val HEART_PLOT = 56.dp

/** The usual steps: a neutral ghost bar (the text ink, faint) behind each bar, fainter still in the hours to come. */
private const val GHOST_ALPHA = 0.10f
private const val GHOST_FUTURE_ALPHA = 0.06f

/** A bar or line away from the chosen hour. */
private const val AWAY_ALPHA = 0.35f

/** An hour of heart rate values the watch does not trust ([DayHour.hrDim]). */
internal const val DIM_ALPHA = 0.3f

/**
 * The steps of today per hour, for the Steps card: a bar per hour up to now, a ghost bar for the usual steps of that hour
 * behind it and alone in the hours to come ([usual], the average day of [io.github.excusemi.pulsesquared.history.HourProfiles]),
 * the scale's top on the right, now dashed. A tap reads "14:00 · 820 steps · usual 228". The times of the
 * day's step reminders are one line under it that opens the setting. Nothing without steps or usual steps.
 */
@Composable
fun DayStepsChart(t: DayTimeline, usual: List<Float?>?, hour24: Boolean, onOpenSetting: ((String) -> Unit)? = null) {
    val usualSteps = usual?.takeIf { u -> u.size == 24 && u.any { (it ?: 0f) > 0f } }
    if (!t.hasSteps && usualSteps == null) return
    val locale = LocalConfiguration.current.locales[0]
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    val unit = stringResource(R.string.today_unit_steps)
    val readout = selected?.let { s ->
        val h = t.hours[s]
        val inHour = t.reminders.filter { it / 60 == s }
        listOfNotNull(
            ClockText.time(s, 0, hour24, locale),
            "${h.steps?.let { TodayModel.steps(it, locale) } ?: "--"} $unit",
            usualSteps?.get(s)?.let { stringResource(R.string.today_dayline_usual_value, TodayModel.steps(Math.round(it), locale)) },
            inHour.takeIf { it.isNotEmpty() }?.let { m -> stringResource(R.string.today_dayline_reminders_at, m.joinToString(", ") { ClockText.time(it / 60, it % 60, hour24, locale) }) },
        ).joinToString(" · ")
    }
    val description = stepsDescription(t, hour24)
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).testTag("today-steps-day")) {
        Readout(readout, "today-steps-hour")
        Spacer(Modifier.height(6.dp))
        HourBarsPlot(t.hours.map { it.steps }, t.nowMin, Sw.colors.steps, usualSteps, selected, { selected = it }, hour24,
            Modifier.fillMaxWidth().testTag("today-steps-chart").semantics { contentDescription = description })
        if (t.reminders.isNotEmpty()) Text(
            stringResource(if (t.nowMin == null) R.string.today_dayline_reminders_day else R.string.today_dayline_reminders_today, reminderTimes(t.reminders, hour24)), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = (if (onOpenSetting != null) Modifier.clickable { onOpenSetting("step_reminder") } else Modifier)
                .padding(top = 8.dp, bottom = 2.dp).testTag("today-steps-reminders"),
        )
    }
}

/** The newest of a day's step reminders by their time, and how many came before them: "10:30, 14:15", "13:10, 15:10, 17:10, +4 more". */
@Composable
private fun reminderTimes(minutes: List<Int>, hour24: Boolean): String {
    val locale = LocalConfiguration.current.locales[0]
    val times = minutes.sorted().takeLast(REMINDER_TIMES).joinToString(", ") { ClockText.time(it / 60, it % 60, hour24, locale) }
    val before = minutes.size - REMINDER_TIMES
    return if (before > 0) stringResource(R.string.today_dayline_reminders_more, times, before) else times
}

private const val REMINDER_TIMES = 3

/**
 * The heart rate of a day per hour, for the Heart rate card and a day opened in the heart rate history: each hour's
 * lowest to highest as a light band behind the hour's mean as a thin line, the day's highest and lowest hour ringed, a
 * dot at the latest value, the scale's low and high at the right end, now dashed. Only values the watch trusts count
 * ([io.github.excusemi.pulsesquared.history.HourlyHeart]); an hour of only untrusted values is drawn dimmed and never
 * ringed. A tap reads "14:00 · 62-118 bpm, avg 81". Nothing without a heart rate.
 */
@Composable
fun DayHeartChart(t: DayTimeline, hour24: Boolean) {
    if (!t.hasHeart) return
    val locale = LocalConfiguration.current.locales[0]
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    val readout = selected?.let { s ->
        val h = t.hours[s]
        val value = h.hr?.let { v ->
            val lo = h.hrLow; val hi = h.hrHigh
            if (lo != null && hi != null && lo != hi) stringResource(R.string.today_dayline_hr_range, v, lo, hi) else "$v bpm"
        } ?: "-- bpm"
        ClockText.time(s, 0, hour24, locale) + " · " + value
    }
    val low = t.hours.mapNotNull { it.hrLow }.min()
    val high = t.hours.mapNotNull { it.hrHigh }.max()
    // The day's own high and low are of trusted values only; the scale holds the dimmed hours too.
    val marks = t.hrHighLow
    val dayHigh = marks?.let { t.hours[it.first].hrHigh } ?: high
    // The day's low as the Today tile has it ([DayTimeline.hrDayLow]).
    val dayLow = t.hrDayLow ?: low
    val description = stringResource(R.string.today_dayline_axis_heart) + ": " + stringResource(R.string.today_dayline_desc_heart, dayLow, dayHigh)
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).testTag("today-heart-day")) {
        Readout(readout, "today-heart-hour")
        Spacer(Modifier.height(6.dp))
        HeartPlot(t, low, high, selected, { selected = it },
            Modifier.fillMaxWidth().height(HEART_PLOT).testTag("today-heart-chart").semantics { contentDescription = description })
    }
}

/** The line above a day chart: "Per hour" until an hour is chosen, then that hour's values, in the same height. */
@Composable
private fun Readout(text: String?, tag: String) {
    Text(
        text ?: stringResource(R.string.today_dayline_per_hour), style = SwType.small, maxLines = 1, overflow = TextOverflow.Ellipsis,
        color = if (text == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        fontWeight = if (text == null) FontWeight.Normal else FontWeight.Medium,
        modifier = if (text == null) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().testTag(tag),
    )
}

/** What a screen reader says for the steps chart: the steps and their busiest hour, the step reminders. */
@Composable
private fun stepsDescription(t: DayTimeline, hour24: Boolean): String {
    val locale = LocalConfiguration.current.locales[0]
    fun clock(min: Int) = ClockText.time((min / 60) % 24, min % 60, hour24, locale)
    val parts = mutableListOf<String>()
    t.hours.filter { (it.steps ?: 0) > 0 }.maxByOrNull { it.steps!! }?.let { top ->
        parts += stringResource(R.string.today_dayline_desc_steps, TodayModel.steps(t.totalSteps, locale), clock(top.hour * 60))
    }
    if (t.reminders.isNotEmpty()) parts += stringResource(R.string.today_dayline_desc_reminders, t.reminders.joinToString(", ") { clock(it) })
    return stringResource(R.string.today_dayline_axis_steps) + ": " + parts.joinToString(". ") { p -> p.replaceFirstChar { it.titlecase(locale) } }
}

/** The hour labels under the steps chart: every six hours. */
internal fun hourLabel(h: Int, hour24: Boolean): String = when {
    hour24 -> "%02d".format(h)
    h % 24 == 0 -> "12a"
    h == 12 -> "12p"
    h < 12 -> "${h}a"
    else -> "${h - 12}p"
}

/** The numbers of the charts: the axis style, muted. */
@Composable
internal fun scaleStyle() = SwType.axis.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)

/**
 * The plot's width in a chart [width] px wide: the same in both charts, the rest a gutter on the right as wide as the
 * widest scale number either can have, so their hours line up.
 */
internal fun plotWidth(measurer: TextMeasurer, style: TextStyle, d: Density, width: Float): Float {
    val gutter = measurer.measure("00,000", style).size.width + with(d) { 6.dp.toPx() }
    return (width - gutter).coerceAtLeast(1f)
}

/** A tap or a drag on [onSelect]'s hour, at most [lastHour]; a tap on the chosen hour lets it go. */
private fun Modifier.hourCursor(lastHour: () -> Int, measurer: TextMeasurer, style: TextStyle, current: () -> Int?, onSelect: (Int?) -> Unit): Modifier {
    fun PointerInputScope.hourAt(x: Float): Int = ((x / plotWidth(measurer, style, this, size.width.toFloat())) * 24).toInt().coerceIn(0, lastHour())
    // Never keyed on the time: that would end a finger on the chart each time it moves on.
    return pointerInput(measurer) { detectTapGestures { p -> val h = hourAt(p.x); onSelect(if (h == current()) null else h) } }
        .pointerInput(measurer) { detectHorizontalDragGestures(onDragStart = { onSelect(hourAt(it.x)) }) { change, _ -> onSelect(hourAt(change.position.x)) } }
}

/** As [hourCursor] to the minute, at most [lastMinute]; a tap within a quarter of an hour of the chosen one lets it go. */
internal fun Modifier.minuteCursor(lastMinute: () -> Int, measurer: TextMeasurer, style: TextStyle, current: () -> Int?, onSelect: (Int?) -> Unit): Modifier {
    fun PointerInputScope.minuteAt(x: Float): Int = ((x / plotWidth(measurer, style, this, size.width.toFloat())) * 24 * 60).toInt().coerceIn(0, lastMinute())
    return pointerInput(measurer) { detectTapGestures { p -> val m = minuteAt(p.x); onSelect(if (current()?.let { kotlin.math.abs(it - m) <= 15 } == true) null else m) } }
        .pointerInput(measurer) { detectHorizontalDragGestures(onDragStart = { onSelect(minuteAt(it.x)) }) { change, _ -> onSelect(minuteAt(change.position.x)) } }
}

/** A thin dashed line from [from] to [to]: now, or a scale's top. */
internal fun DrawScope.dashed(color: Color, from: Offset, to: Offset) =
    drawLine(color, from, to, 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx())))

/**
 * Today's energy per hour, for the energy card: a bar per hour up to now, the scale's top on the right, now dashed, as
 * the steps per hour; [kj]: in kilojoules. A tap reads "14:00 · 96 kcal". Nothing without energy.
 */
@Composable
fun DayEnergyChart(t: DayTimeline, kj: Boolean, hour24: Boolean) {
    if (!t.hasKcal) return
    val locale = LocalConfiguration.current.locales[0]
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    val values = t.hours.map { h -> h.kcal?.let { Math.round(io.github.excusemi.pulsesquared.utils.Energy.value(it.toDouble(), kj)).toInt() } }
    val readout = selected?.let { s ->
        listOf(ClockText.time(s, 0, hour24, locale), t.hours[s].kcal?.let { io.github.excusemi.pulsesquared.utils.Energy.text(it, kj, locale) } ?: "--").joinToString(" · ")
    }
    val top = t.hours.filter { (it.kcal ?: 0) > 0 }.maxByOrNull { it.kcal!! }
    val description = stringResource(R.string.trend_energy_today) + ": " + io.github.excusemi.pulsesquared.utils.Energy.text(t.hours.sumOf { it.kcal ?: 0 }, kj, locale) +
        (top?.let { ", " + ClockText.time(it.hour, 0, hour24, locale) + " " + io.github.excusemi.pulsesquared.utils.Energy.text(it.kcal!!, kj, locale) } ?: "")
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).testTag("today-energy-day")) {
        Readout(readout, "today-energy-hour")
        Spacer(Modifier.height(6.dp))
        HourBarsPlot(values, t.nowMin, Sw.colors.steps, null, selected, { selected = it }, hour24,
            Modifier.fillMaxWidth().testTag("today-energy-chart").semantics { contentDescription = description })
    }
}

@Composable
private fun HourBarsPlot(values: List<Int?>, nowMin: Int?, steps: Color, usual: List<Float?>?, selected: Int?, onSelect: (Int?) -> Unit, hour24: Boolean, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val style = scaleStyle()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val fg = MaterialTheme.colorScheme.onSurface
    val grid = MaterialTheme.colorScheme.outline
    // Ghost and dimmed bars as solid tints of the card, so a bar over its ghost shows one colour, not two.
    val card = MaterialTheme.colorScheme.surfaceContainer
    fun tint(alpha: Float) = lerp(card, steps, alpha)
    fun ghost(alpha: Float) = lerp(card, fg, alpha)
    val nowStyle = style.copy(color = fg, fontWeight = FontWeight.Medium)
    val nowText = stringResource(R.string.today_now)
    val locale = LocalConfiguration.current.locales[0]
    val current by rememberUpdatedState(selected)
    val lastHour by rememberUpdatedState(nowMin?.let { it / 60 } ?: 23)
    val maxSteps = maxOf(values.maxOfOrNull { it ?: 0 } ?: 0, usual?.maxOf { it ?: 0f }?.let { Math.round(it) } ?: 0)
    val stepsTop = DayTimelineModel.stepsTop(maxSteps)
    val topText = TodayModel.steps(stepsTop, locale)
    val labelH = with(androidx.compose.ui.platform.LocalDensity.current) { measurer.measure("0", style).size.height.toDp() }
    Canvas(modifier.height(STEPS_PLOT + labelH + 6.dp).hourCursor({ lastHour }, measurer, style, { current }, onSelect)) {
        val plotW = plotWidth(measurer, style, this, size.width)
        val slot = plotW / 24f
        val tickH = measurer.measure("0", style).size.height.toFloat()
        val top = tickH / 2f
        val base = STEPS_PLOT.toPx()
        fun x(min: Float) = min / (24 * 60f) * plotW
        // The scale's top: a faint dashed line with its number in the gutter.
        dashed(grid.copy(alpha = 0.6f), Offset(0f, top), Offset(plotW, top))
        measurer.measure(topText, style).let { m -> drawText(m, topLeft = Offset(size.width - m.size.width, top - m.size.height / 2f)) }
        val bar = (slot * 0.62f).coerceAtMost(14.dp.toPx())
        val radius = minOf(2.dp.toPx(), bar / 2)
        fun drawBar(hour: Int, v: Float, c: Color) {
            val bh = (v / stepsTop * (base - top)).coerceIn(2f, base - top)
            val bx = slot * (hour + 0.5f) - bar / 2
            // Rounded at the top only, in one shape so a dimmed bar has no darker seam.
            val r = CornerRadius(minOf(radius, bh / 2))
            drawPath(Path().apply { addRoundRect(RoundRect(bx, base - bh, bx + bar, base, r, r, CornerRadius.Zero, CornerRadius.Zero)) }, c)
        }
        // The usual steps of each hour as a ghost bar behind it; after now the ghost alone, fainter.
        usual?.forEachIndexed { hour, v ->
            if (v == null || v <= 0f) return@forEachIndexed
            drawBar(hour, v, ghost(if (hour > lastHour) GHOST_FUTURE_ALPHA else GHOST_ALPHA))
        }
        values.forEachIndexed { hour, v ->
            val s = v ?: return@forEachIndexed
            if (hour > lastHour || s <= 0) return@forEachIndexed
            drawBar(hour, s.toFloat(), if (selected == null || selected == hour) steps else tint(AWAY_ALPHA))
        }
        // The hour axis.
        drawLine(grid, Offset(0f, base), Offset(plotW, base), 1.dp.toPx())
        // Now: dashed, with its label among the hours.
        val labelY = base + 4.dp.toPx()
        var nowSpan: ClosedFloatingPointRange<Float>? = null
        nowMin?.let { now ->
            val nx = x(now.toFloat())
            dashed(muted.copy(alpha = 0.7f), Offset(nx, top), Offset(nx, base))
            val m = measurer.measure(nowText, nowStyle)
            val lx = (nx - m.size.width / 2f).coerceIn(0f, plotW - m.size.width)
            drawText(m, topLeft = Offset(lx, labelY))
            nowSpan = (lx - 4.dp.toPx())..(lx + m.size.width + 4.dp.toPx())
        }
        listOf(0, 6, 12, 18, 24).forEach { h ->
            val m = measurer.measure(hourLabel(h, hour24), style)
            val lx = (x(h * 60f) - m.size.width / 2f).coerceIn(0f, plotW - m.size.width)
            val span = nowSpan
            if (span == null || lx + m.size.width < span.start || lx > span.endInclusive) drawText(m, topLeft = Offset(lx, labelY))
        }
        selected?.let { s -> drawLine(fg.copy(alpha = 0.5f), Offset(slot * (s + 0.5f), top), Offset(slot * (s + 0.5f), base), 1.dp.toPx()) }
    }
}

@Composable
private fun HeartPlot(t: DayTimeline, low: Int, high: Int, selected: Int?, onSelect: (Int?) -> Unit, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val style = scaleStyle()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val fg = MaterialTheme.colorScheme.onSurface
    val card = MaterialTheme.colorScheme.surfaceContainer
    val heart = Sw.colors.heart
    val current by rememberUpdatedState(selected)
    val lastHour by rememberUpdatedState(t.nowMin?.let { it / 60 } ?: 23)
    // The scale is the day's own low to high, a little wider when they are one value.
    val lo = if (high > low) low else low - 5
    val hi = if (high > low) high else high + 5
    Canvas(modifier.hourCursor({ lastHour }, measurer, style, { current }, onSelect)) {
        val plotW = plotWidth(measurer, style, this, size.width)
        val slot = plotW / 24f
        val pad = 4.dp.toPx()
        val top = pad
        val base = size.height - pad
        fun cx(h: Int) = slot * (h + 0.5f)
        fun y(v: Int) = base - ((v - lo).toFloat() / (hi - lo)).coerceIn(0f, 1f) * (base - top)
        // The day's low and high at the right end.
        measurer.measure(hi.toString(), style).let { m -> drawText(m, topLeft = Offset(size.width - m.size.width, top - m.size.height / 2f).let { o -> o.copy(y = o.y.coerceAtLeast(0f)) }) }
        measurer.measure(lo.toString(), style).let { m -> drawText(m, topLeft = Offset(size.width - m.size.width, (base - m.size.height / 2f).coerceAtMost(size.height - m.size.height))) }
        val runs = mutableListOf<MutableList<DayHour>>()
        t.hours.forEach { hr -> if (hr.hr == null) runs += mutableListOf<DayHour>() else (runs.lastOrNull()?.takeIf { it.lastOrNull()?.hour == hr.hour - 1 } ?: mutableListOf<DayHour>().also { runs += it }) += hr }
        val stroke = 1.5.dp.toPx()
        runs.filter { it.isNotEmpty() }.forEach { run ->
            if (run.size > 1) {
                val band = Path().apply {
                    moveTo(cx(run.first().hour), y(run.first().hrHigh!!))
                    run.drop(1).forEach { lineTo(cx(it.hour), y(it.hrHigh!!)) }
                    run.reversed().forEach { lineTo(cx(it.hour), y(it.hrLow!!)) }
                    close()
                }
                drawPath(band, heart.copy(alpha = 0.18f))
                // An hour of values the watch does not trust: the line into and out of it dimmed, not hidden.
                run.zipWithNext().forEach { (a, b) ->
                    // Solid tints of the card, so the round ends of the segments do not show as beads where they meet.
                    val c = if (a.hrDim || b.hrDim) lerp(card, heart, DIM_ALPHA) else if (selected == null) heart else lerp(card, heart, 0.6f)
                    drawLine(c, Offset(cx(a.hour), y(a.hr!!)), Offset(cx(b.hour), y(b.hr!!)), stroke, StrokeCap.Round)
                }
            } else {
                // One hour alone: its low to high as a short whisker with its mean on it.
                val one = run.first()
                drawLine(heart.copy(alpha = 0.2f), Offset(cx(one.hour), y(one.hrHigh!!)), Offset(cx(one.hour), y(one.hrLow!!)), 2.dp.toPx(), StrokeCap.Round)
                drawCircle(if (one.hrDim) lerp(card, heart, DIM_ALPHA) else heart, 1.5.dp.toPx(), Offset(cx(one.hour), y(one.hr!!)))
            }
        }
        // The day's highest and lowest: a small ring on the band's top and bottom at their hours.
        t.hrHighLow?.let { (hiHour, loHour) ->
            listOf(hiHour to t.hours[hiHour].hrHigh, loHour to t.hrDayLow).forEach { (h, v) ->
                if (v == null) return@forEach
                val c = Offset(cx(h), y(v))
                drawCircle(card, 3.5.dp.toPx(), c)
                drawCircle(heart, 2.5.dp.toPx(), c, style = androidx.compose.ui.graphics.drawscope.Stroke(1.25.dp.toPx()))
            }
        }
        t.nowMin?.let { now -> val nx = now / (24 * 60f) * plotW; dashed(muted.copy(alpha = 0.7f), Offset(nx, 0f), Offset(nx, size.height)) }
        // The latest value, or the chosen hour's, as the one dot.
        val dot = selected?.let { t.hours[it] }?.takeIf { it.hr != null } ?: t.hours.lastOrNull { it.hr != null }
        selected?.let { s -> drawLine(fg.copy(alpha = 0.5f), Offset(cx(s), 0f), Offset(cx(s), size.height), 1.dp.toPx()) }
        dot?.let { p ->
            if (selected != null && selected != p.hour) return@let
            drawCircle(card, 4.5.dp.toPx(), Offset(cx(p.hour), y(p.hr!!)))
            drawCircle(if (p.hrDim) heart.copy(alpha = 0.5f) else heart, 3.dp.toPx(), Offset(cx(p.hour), y(p.hr)))
        }
    }
}
