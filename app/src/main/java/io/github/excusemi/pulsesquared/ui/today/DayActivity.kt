package io.github.excusemi.pulsesquared.ui.today

import java.time.LocalDate
import io.github.excusemi.pulsesquared.history.DayRow
import org.avmedia.gshockapi.model.ActivitySeconds

/**
 * The activity categories the watch classifies a day's active time into: walking, running, cycling and other. They
 * add up to its active time. (The watch also has sitting, which it adds to the active time; it is 0 on the watches
 * seen so far and is counted as other here. A seventh value of the same group has no known meaning and is not shown.)
 */
enum class DayPart { WALK, RUN, CYCLE, OTHER }

/** One day's active time by category, in seconds. Pure. */
data class DayActivity(val seconds: Map<DayPart, Int>) {
    val activeSeconds: Int get() = seconds.values.sum()

    /** The slices of the donut: the categories largest first; categories of 0 left out. */
    val slices: List<Pair<DayPart, Int>>
        get() = seconds.filter { it.value > 0 }.toList().sortedByDescending { it.second }

    /** The slices worth a line on the card: a category under [MIN_SHOWN] seconds is the watch's noise, left out. */
    val shownSlices: List<Pair<DayPart, Int>>
        get() = slices.filter { it.second >= MIN_SHOWN }

    fun valueOf(part: DayPart): Int = seconds[part] ?: 0

    companion object {
        /** Two minutes: less of a category is a rounding error of the watch, not an activity. */
        const val MIN_SHOWN = 120

        /**
         * The day from the watch's values. Where neither [cycle] nor [other] is known (a day stored before they were
         * kept), other is what [active] has beyond walking and running. Null when nothing was measured.
         */
        fun of(walk: Int?, run: Int?, cycle: Int?, other: Int?, active: Int?): DayActivity? {
            if (walk == null && run == null && cycle == null && other == null && active == null) return null
            val split = cycle != null || other != null
            val rest = if (split) other ?: 0 else (active ?: 0) - (walk ?: 0) - (run ?: 0)
            val parts = linkedMapOf(DayPart.WALK to (walk ?: 0), DayPart.RUN to (run ?: 0), DayPart.CYCLE to (if (split) cycle ?: 0 else 0), DayPart.OTHER to rest)
            return DayActivity(parts.mapValues { it.value.coerceAtLeast(0) })
        }

        /**
         * The watch's own breakdown of today: running, walking, cycling and other add up to its active time; sitting is
         * not part of it (the library's ActivitySeconds; these watches send 0 for it). A day read back from the store without cycling and
         * other has 0 for both and more active time than walking and running: that rest is other.
         */
        fun of(a: ActivitySeconds): DayActivity? {
            val unsplit = a.cycleSeconds == 0 && a.otherSeconds == 0
            return of(a.walkSeconds, a.runSeconds, a.cycleSeconds.takeIf { !unsplit }, a.otherSeconds.takeIf { !unsplit }, a.activeSeconds)
        }

        /** A stored day. Active time is kept in minutes there, so a day without cycling and other is off by under a minute. */
        fun of(d: DayRow): DayActivity? = of(d.walkSec, d.runSec, d.cycleSec, d.otherSec, d.activeMin?.times(60))

        /** Whole hours and minutes of [seconds], cut as the steps card's active minutes are: (1, 30) for 5443 s. */
        fun hoursMinutes(seconds: Int): Pair<Int, Int> {
            val min = seconds.coerceAtLeast(0) / 60
            return min / 60 to min % 60
        }
    }
}

/** The days of a comparison, oldest first, ending with today; the averages of the days before today. Pure. */
data class DayCompare(
    val dates: List<LocalDate>,
    /** One per date; null for a day without data. */
    val days: List<DayActivity?>,
    /** The days before today that have data. */
    val earlierDays: Int,
    /** Each part's average over the days before today, in seconds; empty without earlier days. */
    val averages: Map<DayPart, Int>,
) {
    companion object {
        /** The last [n] days up to [today]; today from [todayActivity] (the live read) where given, else from its stored row. */
        fun of(rows: List<DayRow>, today: LocalDate, n: Int, todayActivity: DayActivity?): DayCompare {
            val byDate = rows.associateBy { it.date }
            val dates = (n - 1 downTo 0).map { today.minusDays(it.toLong()) }
            val days = dates.map { d -> if (d == today) todayActivity ?: byDate[d.toString()]?.let(DayActivity::of) else byDate[d.toString()]?.let(DayActivity::of) }
            val earlier = days.dropLast(1).filterNotNull()
            val averages = if (earlier.isEmpty()) emptyMap() else DayPart.entries.associateWith { p -> Math.round(earlier.map { it.valueOf(p) }.average()).toInt() }
            return DayCompare(dates, days, earlier.size, averages)
        }
    }
}
