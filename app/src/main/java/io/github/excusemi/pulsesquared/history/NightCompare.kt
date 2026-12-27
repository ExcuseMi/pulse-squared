package io.github.excusemi.pulsesquared.history

import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * One night as a bar of its stage totals: [minutes] per stage in [NightCompareModel.ORDER] ("asleep" alone when the
 * night has a total but no stage totals), [fellAsleep] and [wokeUp] when known.
 */
data class CompareRow(
    val date: String,
    /** The day the night is named by ([NightEvening]); [date] stays its key. */
    val evening: LocalDate?,
    val minutes: List<Pair<String, Int>>,
    val totalMin: Int?,
    val score: Int?,
    val fellAsleep: LocalDateTime?,
    val wokeUp: LocalDateTime?,
) {
    val barMin: Int get() = minutes.sumOf { it.second }
    fun of(stage: String): Int? = minutes.firstOrNull { it.first == stage }?.second
}

/** Nights to compare, newest first; [scaleMin] is the longest bar, the full width of a row. */
data class NightCompare(val rows: List<CompareRow>, val scaleMin: Int)

/**
 * How one night differs from the average of the other shown nights: the stage whose minutes differ most ([stage],
 * its [minutes] and [difference], positive = more), null when no stage differs by [NightCompareModel.STAGE_MIN] or more;
 * and how much later (positive) or earlier it fell asleep, null when that is less than [NightCompareModel.BEDTIME_MIN].
 */
data class NightInsight(val stage: String?, val minutes: Int, val difference: Int, val bedtimeDifference: Int?)

/** Lays out recent nights as bars of their stage totals and compares one with the others. Pure. */
object NightCompareModel {
    /** The order of the stages in a bar: the sleep first, the time awake last. */
    val ORDER = listOf("deep", "light", "rem", "awake")

    /** A stage that differs by less than this many minutes from the average is not worth a line. */
    const val STAGE_MIN = 10

    /** A bedtime that differs by less than this many minutes from the average is not mentioned. */
    const val BEDTIME_MIN = 45

    /**
     * The nights of the [days] evenings up to the last one ([NightEvening.last] of [today]) that have totals (stage
     * minutes or a total), newest first.
     */
    fun of(nights: List<NightRow>, today: LocalDate, days: Int): NightCompare? {
        val end = NightEvening.last(nights, today)
        val from = end.minusDays(days.toLong() - 1)
        val rows = nights.filter { n -> NightEvening.of(n)?.let { it in from..end } == true }
            .sortedWith(compareByDescending<NightRow> { NightEvening.of(it) }.thenByDescending { it.date })
            .mapNotNull { row(it) }
        if (rows.isEmpty()) return null
        return NightCompare(rows, rows.maxOf { it.barMin })
    }

    private fun row(n: NightRow): CompareRow? {
        val stages = ORDER.mapNotNull { s -> stage(n, s)?.takeIf { it > 0 }?.let { s to it } }
        val minutes = if (stages.any { it.first != "awake" }) stages
        else n.totalMin?.takeIf { it > 0 }?.let { listOf("asleep" to it) + stages } ?: return null
        val a = time(n.fellAsleep)
        // Waking up after falling asleep as time passed: on an autumn night the wall time can go back an hour.
        val b = time(n.wokeUp)?.takeIf { a != null && n.bedInstants() != null }
        return CompareRow(n.date, NightEvening.of(n), minutes, n.totalMin, n.score, a, b)
    }

    /**
     * [date]'s night against the average of the other rows, when at least two others have stage totals; null otherwise.
     */
    fun insight(c: NightCompare, date: String): NightInsight? {
        val me = c.rows.firstOrNull { it.date == date } ?: return null
        val others = c.rows.filter { it.date != date && it.minutes.any { m -> m.first in ORDER } }
        if (others.size < 2 || me.minutes.none { it.first in ORDER }) return null
        val diffs = ORDER.mapNotNull { s ->
            val mine = me.of(s) ?: 0
            (mine - others.map { it.of(s) ?: 0 }.average()).roundToInt().let { Triple(s, mine, it) }
        }
        val most = diffs.maxBy { abs(it.third) }.takeIf { abs(it.third) >= STAGE_MIN }
        val bed = me.fellAsleep?.let { clock(it) }?.let { mine ->
            val times = others.mapNotNull { o -> o.fellAsleep?.let { clock(it) } }
            if (times.size < 2) null else (mine - times.average()).roundToInt().takeIf { abs(it) >= BEDTIME_MIN }
        }
        return NightInsight(most?.first, most?.second ?: 0, most?.third ?: 0, bed)
    }

    /** Minutes after noon (a night is read from noon to noon, so 23:00 lies before 03:00). */
    fun clock(t: LocalDateTime): Int = ((t.hour + 12) % 24) * 60 + t.minute

    /** Where a stage starts and how wide it is in a row [width] wide: the scale is [NightCompare.scaleMin] minutes. */
    fun spans(r: CompareRow, scaleMin: Int, width: Float): List<Triple<String, Float, Float>> {
        var x = 0f
        return r.minutes.map { (s, m) ->
            val w = m / scaleMin.coerceAtLeast(1).toFloat() * width
            Triple(s, x, w).also { x += w }
        }
    }

    private fun stage(n: NightRow, s: String): Int? = when (s) {
        "deep" -> n.deepMin
        "light" -> n.lightMin
        "rem" -> n.remMin
        "awake" -> n.awakeAllMin()
        else -> null
    }

    private fun time(iso: String?) = iso?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
}
