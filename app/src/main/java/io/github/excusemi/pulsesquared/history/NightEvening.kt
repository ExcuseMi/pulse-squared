package io.github.excusemi.pulsesquared.history

import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The day a night is named by and placed on: its evening, the date 12 h before falling asleep, so a night from
 * 23:10 Friday or from 03:22 Saturday is Friday's night. Without a time of falling asleep, the day before the stored
 * date (the watch dates a night by its morning). The stored date stays the night's key; this is only how it is shown
 * and grouped per day.
 */
object NightEvening {
    fun of(n: NightRow): LocalDate? =
        n.fellAsleep?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }?.minusHours(12)?.toLocalDate()
            ?: runCatching { LocalDate.parse(n.date).minusDays(1) }.getOrNull()

    /** The nights by their evening; when two share one, the longer asleep. */
    fun byEvening(nights: Collection<NightRow>): Map<LocalDate, NightRow> =
        nights.mapNotNull { n -> of(n)?.let { it to n } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, list) -> list.maxBy { it.totalMin ?: -1 } }

    /**
     * The last evening a day axis of nights ends on: yesterday (tonight has not happened yet), today only when a night
     * already began after noon today.
     */
    fun last(nights: Collection<NightRow>, today: LocalDate): LocalDate =
        if (nights.any { of(it) == today }) today else today.minusDays(1)
    /** The nights newest first, as the Sleep screen lists them: by evening, then by stored date. */
    fun newestFirst(nights: Collection<NightRow>): List<NightRow> =
        nights.sortedWith(compareByDescending<NightRow> { of(it) }.thenByDescending { it.date })

    /**
     * The evening of the newest stored night when that night is not last night: its morning (the stored date, the
     * day it ended on the phone's clock) lies before [today]. Null when the newest night ended today, or there is none.
     */
    fun noNightSince(nights: Collection<NightRow>, today: LocalDate): LocalDate? {
        val newest = newestFirst(nights).firstOrNull() ?: return null
        val morning = runCatching { LocalDate.parse(newest.date) }.getOrNull() ?: of(newest)?.plusDays(1) ?: return null
        return if (morning.isBefore(today)) of(newest) else null
    }
}
