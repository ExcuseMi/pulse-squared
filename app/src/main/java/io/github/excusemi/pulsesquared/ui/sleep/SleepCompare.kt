package io.github.excusemi.pulsesquared.ui.sleep

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.CompareRow
import io.github.excusemi.pulsesquared.history.NightCompareModel
import io.github.excusemi.pulsesquared.history.NightInsight
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import java.time.LocalDate
import io.github.excusemi.pulsesquared.i18n.DateText
import java.util.Locale
import kotlin.math.abs

/**
 * The recent nights side by side: per night one bar of its stage minutes (deep, light, REM, then awake) from the left
 * edge, its length the night's minutes on one scale for all rows, so lengths compare how long and colours what kind of
 * sleep; under it the clock times, on the right time asleep and score. [opened] (the night in the card above) is
 * highlighted and compared with the average of the others in one line under the bars. A tap on a row shows that night.
 * With [cap], only the newest [cap] rows (and the opened one) until "Show all". Nights without totals are left out;
 * nothing at all without any. A choice above the rows, "How long" (this, the default) or "When" ([WhenRows]: the same
 * nights by the clock); the period and the opened night are the page's and stay when switching.
 */
@Composable
fun SleepCompareCard(nights: List<NightRow>, today: LocalDate, days: Int, opened: String?, cap: Int? = null, onOpenHistory: (() -> Unit)? = null, onOpen: (String) -> Unit) {
    val c = NightCompareModel.of(nights, today, days) ?: return
    var all by androidx.compose.runtime.saveable.rememberSaveable(days) { androidx.compose.runtime.mutableStateOf(false) }
    val capped = cap != null && !all && c.rows.size > cap
    val rows = if (capped) c.rows.filterIndexed { i, r -> i < cap!! || r.date == opened } else c.rows
    val words = recentWords()
    val h24 = hour24()
    val locale = LocalConfiguration.current.locales[0]
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val totals = c.rows.associate { it.date to TodayModel.hours(it.totalMin ?: it.minutes.filter { m -> m.first != "awake" }.sumOf { m -> m.second }, words) }
    // The right-hand columns as wide as their widest text, so every bar has the same room.
    // Each column under a header ("Asleep", "Score"), as wide as the wider of its header and its values.
    val hasScore = c.rows.any { it.score != null }
    val asleepHead = stringResource(R.string.sleep_nights_col_asleep)
    val scoreHead = stringResource(R.string.sleep_nights_col_score)
    val headStyle = MaterialTheme.typography.labelSmall
    val totalW = with(density) { maxOf(totals.values.maxOf { measurer.measure(it, SwType.value).size.width }, measurer.measure(asleepHead, headStyle).size.width).toDp() }
    val scoreW = with(density) {
        maxOf(c.rows.maxOf { measurer.measure(it.score?.toString() ?: "", SwType.value).size.width }, if (hasScore) measurer.measure(scoreHead, headStyle).size.width else 0).toDp()
    }
    val dayLabelStyle = MaterialTheme.typography.labelMedium
    val dayW = with(density) { c.rows.maxOf { measurer.measure(dayLabel(it, locale), dayLabelStyle).size.width }.toDp() }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val names = (NightCompareModel.ORDER).associateWith { stageName(it) }
    val colors = NightCompareModel.ORDER.associateWith { stageColor(it) } + ("asleep" to Sw.colors.sleep)
    val openLabel = stringResource(R.string.sleep_compare_open)
    var byClock by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val whenNights = androidx.compose.runtime.remember(nights, today, days) { io.github.excusemi.pulsesquared.history.NightWhenModel.of(nights, today, days) }
    SwCard(modifier = Modifier.testTag("sleep-compare")) {
        // The nights' history on a longer period: History with a chevron.
        SectionLabel(stringResource(R.string.sleep_nights_title), dot = Sw.colors.sleep, action = onOpenHistory?.let { o -> {
            Row(Modifier.clip(MaterialTheme.shapes.small).clickable(onClick = o).testTag("sleep-nights-history").padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.sleep_history), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                io.github.excusemi.pulsesquared.ui.today.OpenHint()
            }
        } })
        // How long each night was, or when it was: one at a time, never both in one drawing.
        if (whenNights != null) androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().testTag("sleep-compare-choice"), horizontalArrangement = Arrangement.End) {
            io.github.excusemi.pulsesquared.ui.design.LabelAction(stringResource(R.string.sleep_nights_how_long), { byClock = false }, selected = !byClock)
            io.github.excusemi.pulsesquared.ui.design.LabelAction(stringResource(R.string.sleep_nights_when), { byClock = true }, selected = byClock)
        }
        if (byClock && whenNights != null) {
            WhenRows(whenNights, opened, if (capped) cap else null, onOpen)
        } else Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                Text(asleepHead, style = headStyle, color = muted, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.width(totalW))
                Spacer(Modifier.width(SCORE_GAP.dp))
                Text(if (hasScore) scoreHead else "", style = headStyle, color = muted, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.width(scoreW))
            }
            rows.forEach { r ->
                val window = r.fellAsleep?.let { a -> r.wokeUp?.let { b -> stringResource(R.string.sleep_from_to, ClockText.time(a.hour, a.minute, h24), ClockText.time(b.hour, b.minute, h24)) } }
                val description = rowDescription(r, locale, window, totals.getValue(r.date), names)
                val isOpen = r.date == opened
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                        .then(if (isOpen) Modifier.background(track) else Modifier)
                        .clickable { onOpen(r.date) }
                        .testTag("compare-${r.date}")
                        .clearAndSetSemantics { contentDescription = description; selected = isOpen; onClick(openLabel) { onOpen(r.date); true } }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(dayLabel(r, locale), style = dayLabelStyle, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, modifier = Modifier.width(dayW))
                        Spacer(Modifier.width(GAP.dp))
                        Canvas(Modifier.weight(1f).height(BAR_H.dp)) {
                            val spans = NightCompareModel.spans(r, c.scaleMin, size.width)
                            val barW = spans.sumOf { it.third.toDouble() }.toFloat()
                            val bar = Path().apply { addRoundRect(RoundRect(0f, 0f, barW, size.height, CornerRadius(size.height / 2f))) }
                            clipPath(bar) {
                                spans.forEach { (s, x, w) -> drawRect(colors[s] ?: muted, Offset(x, 0f), Size(w + 0.5f, size.height)) }
                            }
                        }
                        Spacer(Modifier.width(GAP.dp))
                        Text(totals.getValue(r.date), style = SwType.value, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.width(totalW))
                        Spacer(Modifier.width(SCORE_GAP.dp))
                        Text(r.score?.toString() ?: "", style = SwType.value, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.width(scoreW))
                    }
                    // The clock times under the bar, free to use the width under the totals too.
                    if (window != null) Text(window, style = SwType.small, color = muted, modifier = Modifier.padding(start = dayW + GAP.dp, top = 2.dp))
                }
            }
        }
        if (cap != null && c.rows.size > cap) {
            io.github.excusemi.pulsesquared.ui.design.LabelAction(
                if (all) stringResource(R.string.sleep_nights_fewer) else stringResource(R.string.sleep_nights_all, c.rows.size), { all = !all },
            )
        }
        // Only the stages the bars draw: nights without stages are one colour, and then there is no key.
        val drawn = NightCompareModel.ORDER.filter { s -> c.rows.any { r -> r.minutes.any { it.first == s && it.second > 0 } } }
        if (drawn.isNotEmpty() && !(byClock && whenNights != null)) Legend(drawn, names, colors)
        if (!(byClock && whenNights != null)) opened?.let { NightCompareModel.insight(c, it) }?.let { i ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(stringResource(R.string.sleep_compare_versus, dayLabel(c.rows.first { it.date == opened }, locale)), style = MaterialTheme.typography.labelMedium, color = muted)
            insightLines(i, names, words).forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface) }
        }
    }
}

/**
 * The nights by the clock: per evening one bar from falling asleep to waking up on one clock axis (its first and last
 * hour above the rows), the usual falling asleep and waking up as a thin line through the rows and in words under them.
 * An evening without a stored night is an empty row. A tap on a night shows it at the top, as in "How long".
 * With [cap], only the newest [cap] evenings (and the opened one).
 */
@Composable
private fun WhenRows(w: io.github.excusemi.pulsesquared.history.NightWhen, opened: String?, cap: Int?, onOpen: (String) -> Unit) {
    val h24 = hour24()
    val locale = LocalConfiguration.current.locales[0]
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    fun clock(afterNoon: Int) = io.github.excusemi.pulsesquared.history.NightWhenModel.time(afterNoon).let { ClockText.time(it.first, it.second, h24, locale) }
    val rows = if (cap == null) w.rows else w.rows.filterIndexed { i, r -> i < cap || (r.date != null && r.date == opened) }
    val dayStyle = MaterialTheme.typography.labelMedium
    fun day(r: io.github.excusemi.pulsesquared.history.WhenRow) = r.evening.format(DateText.pattern(locale, DateText.WEEKDAY_DAY))
    val dayW = with(density) { rows.maxOf { measurer.measure(day(it), dayStyle).size.width }.toDp() }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val chosen = MaterialTheme.colorScheme.surfaceContainerHigh
    val bar = Sw.colors.sleep
    val mark = MaterialTheme.colorScheme.outline
    val openLabel = stringResource(R.string.sleep_compare_open)
    val none = stringResource(R.string.sleep_when_no_night)
    Column(Modifier.testTag("sleep-when")) {
        // The axis: its first and last hour over the ends of the bars' room.
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).clearAndSetSemantics { }) {
            Spacer(Modifier.width(dayW + GAP.dp))
            Text(clock(w.axisFrom), style = MaterialTheme.typography.labelSmall, color = muted, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Text(clock(w.axisTo), style = MaterialTheme.typography.labelSmall, color = muted, maxLines = 1)
        }
        rows.forEach { r ->
            val from = r.from
            val to = r.to
            val times = if (from != null && to != null) stringResource(R.string.sleep_from_to, clock(from), clock(to)) else null
            val longDay = r.evening.format(DateText.pattern(locale, DateText.LONG_WEEKDAY_DAY_MONTH))
            val description = listOf(longDay, times ?: none).joinToString(", ")
            val isOpen = r.date != null && r.date == opened
            val date = r.date
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                    .then(if (isOpen) Modifier.background(track) else Modifier)
                    .then(if (date != null) Modifier.clickable { onOpen(date) } else Modifier)
                    .testTag("when-${r.evening}")
                    .clearAndSetSemantics {
                        contentDescription = description
                        if (date != null) { selected = isOpen; onClick(openLabel) { onOpen(date); true } }
                    }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(day(r), style = dayStyle, color = if (times != null) MaterialTheme.colorScheme.onSurface else muted, maxLines = 1, modifier = Modifier.width(dayW))
                    Spacer(Modifier.width(GAP.dp))
                    Canvas(Modifier.weight(1f).height(BAR_H.dp)) {
                        fun x(m: Int) = io.github.excusemi.pulsesquared.history.NightWhenModel.at(w, m) * size.width
                        // The room of the night: a quiet track, so an empty evening reads as empty, not as a night of no length.
                        drawRoundRect(if (isOpen) chosen else track, Offset(0f, size.height * 0.35f), Size(size.width, size.height * 0.3f), CornerRadius(size.height * 0.15f))
                        if (from != null && to != null) {
                            val left = x(from)
                            drawRoundRect(bar, Offset(left, 0f), Size((x(to) - left).coerceAtLeast(size.height), size.height), CornerRadius(size.height / 2f))
                        }
                        // The usual falling asleep and waking up: a thin line over the row.
                        listOfNotNull(w.usualFrom, w.usualTo).forEach { u -> drawLine(mark, Offset(x(u), -3.dp.toPx()), Offset(x(u), size.height + 3.dp.toPx()), 1.dp.toPx()) }
                    }
                }
                Text(times ?: none, style = SwType.small, color = muted, modifier = Modifier.padding(start = dayW + GAP.dp, top = 2.dp))
            }
        }
        val uf = w.usualFrom
        val ut = w.usualTo
        if (uf != null && ut != null) Text(stringResource(R.string.sleep_when_usual, clock(uf), clock(ut)), style = SwType.small, color = muted,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp).testTag("sleep-when-usual"))
    }
}

/** The stage that differs most from the average (or that none does), and the bedtime when it differs much. */
@Composable
private fun insightLines(i: NightInsight, names: Map<String, String>, words: io.github.excusemi.pulsesquared.log.Words): List<String> = listOfNotNull(
    if (i.stage == null) stringResource(R.string.sleep_compare_close)
    else stringResource(if (i.difference > 0) R.string.sleep_compare_more else R.string.sleep_compare_less, names.getValue(i.stage), i.minutes, abs(i.difference)),
    i.bedtimeDifference?.let { d ->
        val amount = if (abs(d) >= 60) TodayModel.hours(abs(d), words) else "${abs(d)} min"
        stringResource(if (d > 0) R.string.sleep_compare_later else R.string.sleep_compare_earlier, amount)
    },
)

@Composable
private fun Legend(stages: List<String>, names: Map<String, String>, colors: Map<String, Color>) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        stages.forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(colors.getValue(s)))
                Spacer(Modifier.width(4.dp))
                Text(names.getValue(s), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** "Fri 27" / "vr 27": the night's evening. */
private fun dayLabel(r: CompareRow, locale: Locale): String = r.evening?.format(DateText.pattern(locale, DateText.WEEKDAY_DAY)) ?: r.date

@Composable
private fun rowDescription(r: CompareRow, locale: Locale, window: String?, asleep: String, names: Map<String, String>): String {
    val day = r.evening?.format(DateText.pattern(locale, DateText.LONG_WEEKDAY_DAY_MONTH)) ?: r.date
    val stages = r.minutes.filter { it.first in names }.joinToString(", ") { (s, m) -> "${names.getValue(s)} $m min" }
    return listOfNotNull(day, window, stringResource(R.string.sleep_compare_asleep, asleep), r.score?.let { stringResource(R.string.sleep_score, it) },
        stages.ifEmpty { null }).joinToString(", ")
}

private const val BAR_H = 14
private const val GAP = 10
private const val SCORE_GAP = 12
