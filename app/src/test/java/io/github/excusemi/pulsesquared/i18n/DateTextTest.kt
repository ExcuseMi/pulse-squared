package io.github.excusemi.pulsesquared.i18n

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DateTextTest {
    private val day = LocalDate.of(2026, 12, 5)

    private fun f(locale: Locale, skeleton: String) = day.format(DateText.pattern(locale, skeleton))

    @Test fun theOrderIsTheLanguagesAndRegions() {
        assertEquals("5 Dec", f(Locale.UK, DateText.DAY_MONTH))
        assertEquals("Dec 5", f(Locale.US, DateText.DAY_MONTH))
        assertEquals("5 dec", f(Locale.forLanguageTag("nl"), DateText.DAY_MONTH).trimEnd('.'))
        assertEquals("Sat, 5 Dec", f(Locale.UK, DateText.WEEKDAY_DAY_MONTH))
        assertEquals("Sat, Dec 5", f(Locale.US, DateText.WEEKDAY_DAY_MONTH))
        assertEquals("za 5 dec", f(Locale.forLanguageTag("nl-NL"), DateText.WEEKDAY_DAY_MONTH).replace(".", ""))
        assertEquals("zaterdag 5 december", f(Locale.forLanguageTag("nl"), DateText.LONG_WEEKDAY_DAY_MONTH))
        assertEquals("5. Dez.", f(Locale.GERMANY, DateText.DAY_MONTH))
        assertEquals("Sa., 5. Dez.", f(Locale.GERMANY, DateText.WEEKDAY_DAY_MONTH))
        assertEquals("Sa, 5. Dez", DateText.noDots(f(Locale.GERMANY, DateText.WEEKDAY_DAY_MONTH)))
        assertEquals("za 5 dec", DateText.noDots("za 5 dec."))
        assertEquals("Samstag, 5. Dezember", f(Locale.GERMANY, DateText.LONG_WEEKDAY_DAY_MONTH))
        assertEquals("5 Dec 2026", f(Locale.UK, DateText.DAY_MONTH_YEAR))
    }

    @Test fun aTimeFollowsTheDate() {
        val at = LocalDateTime.of(2026, 12, 3, 22, 56)
        assertEquals("Thu, 3 Dec 22:56", at.format(DateText.withTime(Locale.UK, DateText.WEEKDAY_DAY_MONTH, true)))
        assertEquals("Thu, Dec 3 10:56 PM", at.format(DateText.withTime(Locale.US, DateText.WEEKDAY_DAY_MONTH, false)).replace(' ', ' '))
    }

    @Test fun theWeekStartsOnItsFirstDay() {
        assertEquals(DayOfWeek.entries, WeekDays.of(DayOfWeek.MONDAY))
        assertEquals(listOf(DayOfWeek.SUNDAY) + DayOfWeek.entries.take(6), WeekDays.of(DayOfWeek.SUNDAY))
        assertEquals(DayOfWeek.SATURDAY, WeekDays.of(DayOfWeek.SATURDAY).first())
        assertEquals(LocalDate.of(2026, 11, 30), WeekDays.startOf(day, DayOfWeek.MONDAY))
        assertEquals(LocalDate.of(2026, 11, 29), WeekDays.startOf(day, DayOfWeek.SUNDAY))
        assertEquals(day, WeekDays.startOf(day, DayOfWeek.SATURDAY))
    }
}
