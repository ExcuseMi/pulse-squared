package io.github.excusemi.pulsesquared.i18n

import java.time.DayOfWeek
import java.time.LocalDate

/** The app's week: what the person picks days in, and the region's week the insights go by. Pure. */
object WeekDays {
    /** Chips, lists and calendars of days: Monday to Sunday in every language and region (owner). */
    val ALL: List<DayOfWeek> = DayOfWeek.entries

    /** The first day of the week [day] is in: [day] itself or the last [firstDay] before it. */
    fun startOf(day: LocalDate, firstDay: DayOfWeek): LocalDate =
        day.minusDays(((day.dayOfWeek.value - firstDay.value + 7) % 7).toLong())

    /** The region's first day of the week ([AppLocale.current]: Monday in most of Europe, Sunday in the US), for the weekly insights and the plugins. */
    val firstDay: DayOfWeek get() = AppLocale.current.firstDayOfWeek
}
