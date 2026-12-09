package io.github.excusemi.pulsesquared.history

import java.time.LocalDate

/**
 * A night against your usual: its time asleep and score next to the middle values of up to [NIGHTS] nights in the
 * [DAYS] days before it. [usualScore] is null when too few of those nights have a score. Pure.
 */
data class SleepVsUsual(val minutes: Int, val usualMinutes: Int, val score: Int? = null, val usualScore: Int? = null) {
    enum class Way { BETTER, WORSE, MIXED, USUAL }

    val sleepDifference: Int get() = minutes - usualMinutes
    val scoreDifference: Int? get() = if (score != null && usualScore != null) score - usualScore else null

    /** -1, 0 or 1: less, about the same (within [SLEEP_CLOSE] minutes) or more sleep. */
    val sleepSign: Int get() = sign(sleepDifference, SLEEP_CLOSE)

    /** -1, 0 or 1: a lower, about the same (within [SCORE_CLOSE]) or higher score; 0 without one. */
    val scoreSign: Int get() = scoreDifference?.let { sign(it, SCORE_CLOSE) } ?: 0

    /** More sleep and a higher score count as better; one up and one down is mixed. */
    val way: Way get() = when {
        sleepSign == 0 && scoreSign == 0 -> Way.USUAL
        sleepSign >= 0 && scoreSign >= 0 -> Way.BETTER
        sleepSign <= 0 && scoreSign <= 0 -> Way.WORSE
        else -> Way.MIXED
    }

    companion object {
        const val NIGHTS = 14
        const val DAYS = 28L
        /** With fewer nights before it there is no usual yet: nothing is said. */
        const val MIN_NIGHTS = 5
        const val SLEEP_CLOSE = 20
        const val SCORE_CLOSE = 5

        private fun sign(d: Int, close: Int) = if (d >= close) 1 else if (d <= -close) -1 else 0

        /** [night] against the nights of [nights] before it; null without its time asleep or with too few nights before. */
        fun of(nights: List<NightRow>, night: NightRow): SleepVsUsual? {
            val minutes = night.totalMin?.takeIf { it > 0 } ?: return null
            val day = runCatching { LocalDate.parse(night.date) }.getOrNull() ?: return null
            val before = nights.filter { n ->
                val d = runCatching { LocalDate.parse(n.date) }.getOrNull()
                d != null && d < day && d >= day.minusDays(DAYS) && (n.totalMin ?: 0) > 0
            }.sortedByDescending { it.date }.take(NIGHTS)
            if (before.size < MIN_NIGHTS) return null
            val scores = before.mapNotNull { it.score }
            return SleepVsUsual(minutes, median(before.map { it.totalMin!! }), night.score,
                if (night.score != null && scores.size >= MIN_NIGHTS) median(scores) else null)
        }

        private fun median(v: List<Int>): Int = v.sorted().let { s -> if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2] + 1) / 2 }
    }
}
