package io.github.excusemi.pulsesquared.notifications

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The weekend of "Not on weekends": from [startDay] [startMinute] to [endDay] [endMinute] (minutes after midnight), by the
 * phone's wall clock, so a change of summer time moves nothing: Monday 07:00 stays Monday 07:00. An end before the start
 * wraps the week (the default, Friday 18:00 to Monday 07:00); an end equal to the start is an empty window. The start is
 * in, the end is out. Pure.
 */
data class WeekendWindow(
    val startDay: DayOfWeek = DayOfWeek.FRIDAY,
    val startMinute: Int = 18 * 60,
    val endDay: DayOfWeek = DayOfWeek.MONDAY,
    val endMinute: Int = 7 * 60,
) {
    private val start get() = place(startDay, startMinute)
    private val end get() = place(endDay, endMinute)

    /** True when [t] (the phone's local time) is inside the window. */
    fun contains(t: LocalDateTime): Boolean {
        val m = place(t.dayOfWeek, t.hour * 60 + t.minute)
        val s = start
        val e = end
        return when {
            s < e -> m in s until e
            s > e -> m >= s || m < e
            else -> false
        }
    }

    /** The minutes after midnight at which the window starts or ends on a [day]; none for an empty window. */
    fun edges(day: DayOfWeek): List<Int> =
        if (start == end) emptyList() else listOf(startDay to startMinute, endDay to endMinute).filter { it.first == day }.map { it.second }

    /** The date the window that holds [t] started on (it names the window: one per week); null when [t] is outside. */
    fun startDate(t: LocalDateTime): LocalDate? {
        if (!contains(t)) return null
        val since = Math.floorMod(place(t.dayOfWeek, t.hour * 60 + t.minute) - start, WEEK)
        return t.minusMinutes(since.toLong()).toLocalDate()
    }

    fun encode(): String = "${startDay.value},$startMinute,${endDay.value},$endMinute"

    companion object {
        private const val WEEK = 7 * 24 * 60
        private fun place(day: DayOfWeek, minute: Int) = (day.value - 1) * 24 * 60 + minute

        /** The window written by [encode]; the default one for anything else. */
        fun decode(text: String?): WeekendWindow {
            val p = text?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
            if (p == null || p.size != 4 || p[0] !in 1..7 || p[2] !in 1..7 || p[1] !in 0 until 24 * 60 || p[3] !in 0 until 24 * 60) return WeekendWindow()
            return WeekendWindow(DayOfWeek.of(p[0]), p[1], DayOfWeek.of(p[2]), p[3])
        }
    }
}
