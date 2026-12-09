package io.github.excusemi.pulsesquared.history

import java.time.LocalDate

/** The heart rate variability of the last nights against the person's own normal range, from stored nights only. */
sealed interface HrvStatus {
    /** The average of the last nights ([week], ms) and the normal range ([low] to [high], ms) and where the average falls ([verdict]). */
    data class Ready(val week: Float, val low: Float, val high: Float, val verdict: Verdict) : HrvStatus

    /** Too few nights with a value: [more] further nights (one a night from now on) before there is a status. */
    data class TooFew(val more: Int) : HrvStatus

    enum class Verdict { BELOW, WITHIN, ABOVE }

    companion object {
        /** The nights averaged for the status. */
        const val WEEK = 7
        /** Of them at least this many with a value. */
        const val MIN_WEEK = 4
        /** The evenings before the [WEEK] that make the normal range. */
        const val BASE = 21
        /** Of them at least this many with a value. */
        const val MIN_BASE = 14

        /**
         * Normal range: 25th to 75th percentile of the nightly values of the [BASE] evenings before the last [WEEK] (at least
         * [MIN_BASE] nights), so a recent change does not move its own yardstick; status: the mean of the last [WEEK] evenings
         * up to [end] (at least [MIN_WEEK] nights) below, within (bounds included) or above it.
         */
        fun of(nights: Collection<NightRow>, end: LocalDate): HrvStatus {
            val byEvening = NightEvening.byEvening(nights).mapNotNull { (d, n) -> n.hrv?.takeIf { it > 0 }?.let { d to it.toFloat() } }.toMap()
            ready(byEvening, end)?.let { return it }
            // The nights still needed: one with a value every evening from tomorrow on, until both counts are met.
            val more = (1..WEEK + BASE).first { k -> counts(byEvening.keys + (1..k).map { end.plusDays(it.toLong()) }, end.plusDays(k.toLong())).met() }
            return TooFew(more)
        }

        private fun counts(evenings: Set<LocalDate>, end: LocalDate): Pair<Int, Int> {
            val weekFrom = end.minusDays(WEEK - 1L)
            val baseFrom = weekFrom.minusDays(BASE.toLong())
            return evenings.count { it in weekFrom..end } to evenings.count { it >= baseFrom && it < weekFrom }
        }

        private fun Pair<Int, Int>.met() = first >= MIN_WEEK && second >= MIN_BASE

        private fun ready(values: Map<LocalDate, Float>, end: LocalDate): Ready? {
            if (!counts(values.keys, end).met()) return null
            val weekFrom = end.minusDays(WEEK - 1L)
            val baseFrom = weekFrom.minusDays(BASE.toLong())
            val week = values.filterKeys { it in weekFrom..end }.values.average().toFloat()
            val base = values.filterKeys { it >= baseFrom && it < weekFrom }.values.sorted()
            val low = percentile(base, 0.25)
            val high = percentile(base, 0.75)
            val verdict = when { week < low -> Verdict.BELOW; week > high -> Verdict.ABOVE; else -> Verdict.WITHIN }
            return Ready(week, low, high, verdict)
        }

        /** The [p] percentile of [sorted] values, linear between the two nearest. */
        internal fun percentile(sorted: List<Float>, p: Double): Float {
            val at = p * (sorted.size - 1)
            val i = at.toInt()
            val f = (at - i).toFloat()
            return if (i + 1 < sorted.size) sorted[i] + (sorted[i + 1] - sorted[i]) * f else sorted[i]
        }
    }
}
