package io.github.excusemi.pulsesquared.i18n

import java.time.DayOfWeek
import java.time.LocalDate

/** The week as the phone's region starts it ([AppLocale.current]'s first day: Monday in most of Europe, Sunday in the US). Pure. */
object WeekDays {
    /** The seven days from [firstDay]: chips and lists of days in this order. */
    fun of(firstDay: DayOfWeek): List<DayOfWeek> = (0L until 7L).map { firstDay.plus(it) }

    /** The first day of the week [day] is in: [day] itself or the last [firstDay] before it. */
    fun startOf(day: LocalDate, firstDay: DayOfWeek): LocalDate =
        day.minusDays(((day.dayOfWeek.value - firstDay.value + 7) % 7).toLong())

    /** The region's first day of the week. */
    val firstDay: DayOfWeek get() = AppLocale.current.firstDayOfWeek
}
