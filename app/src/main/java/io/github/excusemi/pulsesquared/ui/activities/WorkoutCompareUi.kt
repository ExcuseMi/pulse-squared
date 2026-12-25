package io.github.excusemi.pulsesquared.ui.activities

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.CompareBar
import io.github.excusemi.pulsesquared.history.CompareField
import io.github.excusemi.pulsesquared.history.EffortBy
import io.github.excusemi.pulsesquared.history.RecordKind
import io.github.excusemi.pulsesquared.history.VsUsual
import io.github.excusemi.pulsesquared.history.WorkoutChartModel
import io.github.excusemi.pulsesquared.history.WorkoutCompare
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutSort
import io.github.excusemi.pulsesquared.i18n.LibraryNames
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.i18n.DateText
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwChip
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutText
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import io.github.excusemi.pulsesquared.utils.Distance
import java.util.Locale

const val WORKOUT_COMPARE_TAG = "workout-compare"
const val WORKOUT_RECORDS_TAG = "workout-records"
const val WORKOUT_SORT_TAG = "workout-sort-"

/** The list's marks, worked out once per list: each workout's effort share of its sport's biggest, and the record holders. */
internal data class WorkoutMarks(val by: EffortBy?, val shares: Map<Pair<Long, Int>, Float>, val records: Map<Pair<Long, Int>, List<RecordKind>>) {
    fun share(w: WorkoutRow): Float? = shares[w.startMs to w.sport]
    fun record(w: WorkoutRow): List<RecordKind> = records[w.startMs to w.sport].orEmpty()

    companion object {
        fun of(shown: List<WorkoutRow>): WorkoutMarks {
            val by = WorkoutCompare.effortBy(shown)
            return WorkoutMarks(by, by?.let { WorkoutCompare.shares(shown, it) }.orEmpty(), WorkoutCompare.recordHolders(shown))
        }
    }
}

/** The icon of each workout figure, the same in every workout screen; in muted ink, decorative (its label is next to it). */
internal enum class FigureIcon(val vector: androidx.compose.ui.graphics.vector.ImageVector) {
    TIME(Icons.Outlined.Timer), DISTANCE(Icons.Outlined.Route), ENERGY(Icons.Outlined.LocalFireDepartment),
    SPEED(Icons.Outlined.Speed), HEART(Icons.Outlined.FavoriteBorder);

    companion object {
        fun of(field: CompareField) = when (field) {
            CompareField.TIME -> TIME
            CompareField.DISTANCE -> DISTANCE
            CompareField.SPEED -> SPEED
            CompareField.HEART -> HEART
        }
        fun of(kind: RecordKind) = when (kind) {
            RecordKind.FARTHEST -> DISTANCE
            RecordKind.LONGEST -> TIME
            RecordKind.FASTEST -> SPEED
        }
    }
}

/** A small figure icon before [text] (a label), both in muted ink. */
@Composable
internal fun FigureLabel(icon: FigureIcon, text: String, style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.labelSmall,
    color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon.vector, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
        Spacer(Modifier.size(4.dp))
        Text(text, style = style, color = color, maxLines = 1)
    }
}

/** "Farthest", "Longest", "Fastest". */
@Composable
internal fun recordWord(kind: RecordKind): String = stringResource(when (kind) {
    RecordKind.FARTHEST -> R.string.workout_record_farthest
    RecordKind.LONGEST -> R.string.workout_record_longest
    RecordKind.FASTEST -> R.string.workout_record_fastest
})

/** The records [kinds] as one mark: "Farthest, longest"; null for none. */
@Composable
internal fun recordMark(kinds: List<RecordKind>): String? {
    if (kinds.isEmpty()) return null
    val locale = LocalConfiguration.current.locales[0]
    return kinds.mapIndexed { i, k -> recordWord(k).let { if (i == 0) it else io.github.excusemi.pulsesquared.i18n.MidSentence.lower(it, locale) } }.joinToString(", ")
}

/** The one line under a list with bars: what they measure. */
@Composable
internal fun effortNote(by: EffortBy?): String? = when (by) {
    EffortBy.LOAD -> stringResource(R.string.workouts_effort_load)
    EffortBy.KCAL -> stringResource(R.string.workouts_effort_kcal)
    EffortBy.TIME -> stringResource(R.string.workouts_effort_time)
    null -> null
}

/** The order of All workouts as one row of choices. */
@Composable
internal fun WorkoutSortRow(sort: WorkoutSort, hasEffort: Boolean, onSort: (WorkoutSort) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WorkoutSort.entries.filter { it != WorkoutSort.EFFORT || hasEffort }.forEach { s ->
            val label = when (s) {
                WorkoutSort.NEWEST -> R.string.workouts_sort_newest
                WorkoutSort.EFFORT -> R.string.workouts_sort_effort
                WorkoutSort.LONGEST -> R.string.workouts_sort_longest
                WorkoutSort.FARTHEST -> R.string.workouts_sort_farthest
            }
            androidx.compose.foundation.layout.Box(Modifier.testTag(WORKOUT_SORT_TAG + s.name)) { SwChip(stringResource(label), s == sort) { onSort(s) } }
        }
    }
}

/** "3rd" in English, "3e" in Dutch, "3." in German. */
internal fun ordinal(n: Int, locale: Locale): String = when {
    locale.language == "nl" -> "${n}e"
    locale.language == "de" -> "$n."
    n % 100 in 11..13 -> "${n}th"
    n % 10 == 1 -> "${n}st"
    n % 10 == 2 -> "${n}nd"
    n % 10 == 3 -> "${n}rd"
    else -> "${n}th"
}

/**
 * The opened workout against the others of its own sport: one sentence (its place by time and its pace against the
 * usual), then a small bar per figure with a tick at the usual (the middle of the sport's workouts). Too few: how many more.
 */
@Composable
internal fun WorkoutCompareCard(w: WorkoutRow, all: List<WorkoutRow>, miles: Boolean) {
    val c = WorkoutCompare.compare(w, all)
    val locale = LocalConfiguration.current.locales[0]
    val sport = io.github.excusemi.pulsesquared.i18n.MidSentence.lower(LibraryNames.sport(w.sport, w.sportName), locale)
    SwCard(Modifier.testTag(WORKOUT_COMPARE_TAG)) {
        SectionLabel(stringResource(R.string.workout_compare_title, sport))
        if (c.needMore > 0) {
            EmptyLine(pluralStringResource(R.plurals.workout_compare_need_more, c.needMore, c.needMore))
            return@SwCard
        }
        val rank = c.rank?.let { r ->
            when {
                r == 1 && c.byDistance -> stringResource(R.string.workout_compare_farthest_first, c.count)
                r == 1 -> stringResource(R.string.workout_compare_longest_first, c.count)
                c.byDistance -> stringResource(R.string.workout_compare_farthest, ordinal(r, locale), c.count)
                else -> stringResource(R.string.workout_compare_longest, ordinal(r, locale), c.count)
            }
        }
        val pace = when (c.pace) {
            VsUsual.FASTER -> stringResource(R.string.workout_compare_faster)
            VsUsual.SLOWER -> stringResource(R.string.workout_compare_slower)
            VsUsual.SAME -> stringResource(R.string.workout_compare_as_fast)
            null -> null
        }
        val line = listOfNotNull(rank, pace).joinToString(", ").replaceFirstChar { it.titlecase(locale) }
        if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodyLarge)
        if (c.bars.isEmpty()) return@SwCard
        Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val color = sportColor(w.sportName)
            c.bars.forEach { b -> CompareBarRow(b, w, miles, color) }
        }
        Text(stringResource(R.string.workout_compare_tick), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CompareBarRow(b: CompareBar, w: WorkoutRow, miles: Boolean, color: androidx.compose.ui.graphics.Color) {
    val locale = LocalConfiguration.current.locales[0]
    val pace = WorkoutChartModel.showsPace(w.sport)
    val label = when (b.field) {
        CompareField.TIME -> R.string.activities_time
        CompareField.DISTANCE -> R.string.activities_distance
        CompareField.SPEED -> if (pace) R.string.activities_live_pace else R.string.activities_live_speed
        CompareField.HEART -> R.string.workout_compare_heart
    }
    val value = when (b.field) {
        CompareField.TIME -> WorkoutText.duration(b.value.toInt(), recentWords())
        CompareField.DISTANCE -> Distance.text(b.value, miles, locale)
        CompareField.SPEED -> WorkoutText.speed(b.value, w.sport, miles, locale)
        CompareField.HEART -> "${b.value.toInt()} bpm"
    }
    val track = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    val tick = MaterialTheme.colorScheme.onSurface
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FigureLabel(FigureIcon.of(b.field), stringResource(label).replaceFirstChar { it.titlecase(locale) }, MaterialTheme.typography.bodyMedium,
                MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
            Text(value, style = SwType.value)
        }
        Spacer(Modifier.size(4.dp))
        // Longer is more (for pace: faster). The tick is the usual; the fill ends past it when this one is above the usual.
        Canvas(Modifier.fillMaxWidth().height(12.dp)) {
            val barH = 6.dp.toPx()
            val top = (size.height - barH) / 2
            val r = CornerRadius(barH / 2)
            drawRoundRect(track, Offset(0f, top), Size(size.width, barH), r)
            val max = b.max.coerceAtLeast(1e-9)
            drawRoundRect(color, Offset(0f, top), Size((size.width * (b.value / max).toFloat()).coerceIn(barH, size.width), barH), r)
            val x = (size.width * (b.usual / max).toFloat()).coerceIn(1.dp.toPx(), size.width - 1.dp.toPx())
            drawLine(tick, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
        }
    }
}

/**
 * Records per sport: per sport with enough workouts a small header (icon and name), then a row per record (farthest,
 * longest, fastest) with its value and date; a tap opens that workout. One line while no sport has enough.
 */
@Composable
internal fun WorkoutRecordsCard(workouts: List<WorkoutRow>, miles: Boolean, zone: java.time.ZoneId, onOpen: (WorkoutRow) -> Unit) {
    val records = WorkoutCompare.records(workouts)
    val locale = LocalConfiguration.current.locales[0]
    if (records.isEmpty()) {
        SwCard(Modifier.testTag(WORKOUT_RECORDS_TAG)) {
            SectionLabel(stringResource(R.string.workout_records_title))
            EmptyLine(pluralStringResource(R.plurals.workout_records_needs, WorkoutCompare.MIN_SAME, WorkoutCompare.MIN_SAME))
        }
        return
    }
    val date = DateText.pattern(locale, DateText.DAY_MONTH_YEAR)
    Column(Modifier.fillMaxWidth().testTag(WORKOUT_RECORDS_TAG), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.workout_records_title), Modifier.padding(top = 4.dp))
        records.forEach { r ->
            Row(Modifier.padding(start = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(sportIcon(r.sportName), contentDescription = null, tint = sportColor(r.sportName), modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text(LibraryNames.sport(r.sport, r.sportName), style = MaterialTheme.typography.titleSmall)
            }
            val rows = listOfNotNull(
                r.farthest?.let { it to (RecordKind.FARTHEST to Distance.text(it.distance!!, miles, locale)) },
                r.longest?.let { it to (RecordKind.LONGEST to WorkoutText.duration(it.totalSec, recentWords())) },
                r.fastest?.let { it to (RecordKind.FASTEST to WorkoutText.speed(WorkoutCompare.speed(it)!!, it.sport, miles, locale)) },
            )
            GroupCard(rows = rows.map { (w, kv) -> @Composable {
                SwListRow(recordWord(kv.first), icon = FigureIcon.of(kv.first).vector, iconTint = MaterialTheme.colorScheme.onSurfaceVariant, subtitle = date.format(java.time.Instant.ofEpochMilli(w.startMs).atZone(zone)), onClick = { onOpen(w) },
                    modifier = Modifier.testTag(WORKOUT_RECORDS_TAG + "-" + kv.first.name),
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(kv.second, style = SwType.value, maxLines = 1)
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    })
            } })
        }
    }
}
