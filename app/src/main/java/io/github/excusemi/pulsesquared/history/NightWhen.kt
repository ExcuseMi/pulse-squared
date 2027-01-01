package io.github.excusemi.pulsesquared.history

import java.time.LocalDate

/**
 * One evening of the "When" view: its night from falling asleep ([from]) to waking up ([to]), minutes after the
 * evening's noon by the clock (23:00 is 660, 07:00 the next morning 1140); both null for an evening without a night
 * with both times. [date] is the night's key, null without a night.
 */
data class WhenRow(val evening: LocalDate, val date: String?, val from: Int?, val to: Int?)

/**
 * The evenings to show, newest first, on one clock axis from [axisFrom] to [axisTo] (minutes after noon, whole hours);
 * [usualFrom] and [usualTo]: the median falling asleep and waking up of the shown nights to 5 minutes, null under [NightWhenModel.USUAL_MIN] nights.
 */
data class NightWhen(val rows: List<WhenRow>, val axisFrom: Int, val axisTo: Int, val usualFrom: Int?, val usualTo: Int?)

/**
 * When the nights were: per evening one span from falling asleep to waking up on a shared clock axis, so a late or an
 * early night stands out by where its bar lies. Every evening of the period has a row; one without a stored night is
 * empty, never a night of no length. By the clock as the night's times are shown, so a night across a clock change
 * lies where its times say. Pure.
 */
object NightWhenModel {
    /** The usual times are marked from this many nights on. */
    const val USUAL_MIN = 3
    private const val DAY = 24 * 60

    /** The [days] evenings up to the last one ([NightEvening.last] of [today]); null when none of them has a night with both times. */
    fun of(nights: List<NightRow>, today: LocalDate, days: Int): NightWhen? {
        val c = NightCompareModel.of(nights, today, days)
        val end = NightEvening.last(nights, today)
        val byEvening = c?.rows.orEmpty().filter { it.evening != null }.groupBy { it.evening!! }
        val rows = (0 until days).map { end.minusDays(it.toLong()) }.map { evening ->
            // Newest first in the compare rows: one night per evening, the main one first.
            val r = byEvening[evening]?.firstOrNull { it.fellAsleep != null && it.wokeUp != null }
            val from = r?.fellAsleep?.let(NightCompareModel::clock)
            val to = r?.wokeUp?.let(NightCompareModel::clock)?.let { if (from != null && it <= from) it + DAY else it }
            if (from == null || to == null) WhenRow(evening, byEvening[evening]?.firstOrNull()?.date, null, null) else WhenRow(evening, r.date, from, to)
        }
        val have = rows.filter { it.from != null && it.to != null }
        if (have.isEmpty()) return null
        val axisFrom = Math.floorDiv(have.minOf { it.from!! }, 60) * 60
        val axisTo = maxOf(axisFrom + 60, -Math.floorDiv(-have.maxOf { it.to!! }, 60) * 60)
        val usual = have.size >= USUAL_MIN
        return NightWhen(rows, axisFrom, axisTo, if (usual) median(have.map { it.from!! }) else null, if (usual) median(have.map { it.to!! }) else null)
    }

    /** The median, to 5 minutes. */
    private fun median(xs: List<Int>): Int = xs.sorted().let { if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2] + 1) / 2 }.let { (it + 2) / 5 * 5 }

    /** Minutes after noon as the hour and minute of the clock. */
    fun time(afterNoon: Int): Pair<Int, Int> = (((afterNoon + 12 * 60) % DAY + DAY) % DAY).let { it / 60 to it % 60 }

    /** Where [afterNoon] lies on the axis of [w], 0 to 1. */
    fun at(w: NightWhen, afterNoon: Int): Float = ((afterNoon - w.axisFrom).toFloat() / (w.axisTo - w.axisFrom)).coerceIn(0f, 1f)
}
