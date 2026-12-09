package io.github.excusemi.pulsesquared.insights

import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.NightRow
import java.time.LocalDate
import java.time.LocalTime

/** Nights and days for the insight tests. */
object InsightTestData {
    /** Monday 30 November 2026. */
    val MONDAY: LocalDate = LocalDate.of(2026, 11, 30)

    /** The night that ends on [morning]: asleep at [bed] (the evening before, or after midnight), [total] min asleep. */
    fun night(
        morning: LocalDate, total: Int = 450, deep: Int? = 80, rem: Int? = 100, awake: Int? = 10, score: Int? = 80, hr: Int? = 55,
        bed: LocalTime = LocalTime.of(23, 0),
    ): NightRow {
        // Asleep after midnight: on the morning's own date.
        val start = if (bed.hour < 12) morning.atTime(bed) else morning.minusDays(1).atTime(bed)
        val end = start.plusMinutes((total + (awake ?: 0)).toLong())
        return NightRow(morning.minusDays(1).toString(), score = score, fellAsleep = start.toString(), wokeUp = end.toString(), totalMin = total,
            deepMin = deep, lightMin = deep?.let { total - it - (rem ?: 0) }, remMin = rem, awakeMin = awake, hr = hr)
    }

    /** [n] usual nights before [morning]. */
    fun before(morning: LocalDate, n: Int = 14, total: Int = 450, hr: Int? = 55): List<NightRow> =
        (1..n).map { night(morning.minusDays(it.toLong()), total = total, hr = hr) }

    fun day(date: LocalDate, steps: Int? = 8000, hrRest: Int? = 55, cardioRatio: Float? = null) =
        DayRow(date.toString(), steps = steps, hrRest = hrRest, cardioRatio = cardioRatio)
}
