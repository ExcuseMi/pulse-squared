package io.github.excusemi.pulsesquared.history

import java.time.LocalDate

/** Picks values for the charts. A day without a record is null: a gap in the chart, never 0. */
object HistorySeries {
    /** [count] values for the days ending on [end] (oldest first); null where there is no record or the column is empty. */
    fun days(rows: List<DayRow>, end: LocalDate, count: Int, pick: (DayRow) -> Int?): List<Float?> {
        val byDate = rows.associateBy { it.date }
        return (count - 1 downTo 0).map { back -> byDate[end.minusDays(back.toLong()).toString()]?.let(pick)?.toFloat() }
    }

    /** [count] values for the evenings ending on [end] (oldest first): each night on its evening ([NightEvening]). */
    fun nights(rows: List<NightRow>, end: LocalDate, count: Int, pick: (NightRow) -> Int?): List<Float?> {
        val byEvening = NightEvening.byEvening(rows)
        return (count - 1 downTo 0).map { back -> byEvening[end.minusDays(back.toLong())]?.let(pick)?.toFloat() }
    }
}
