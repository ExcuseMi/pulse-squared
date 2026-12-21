package io.github.excusemi.pulsesquared.ui.detail

import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.NightRow
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The periods and values of a measure's history. */
class DetailModelTest {
    private val today = LocalDate.of(2026, 11, 30)

    @Test fun aPeriodEndsOnItsDayAndStepsByItsLength() {
        val p = DetailPeriod.of(DetailRange.WEEK, today)
        assertEquals(LocalDate.of(2026, 11, 24), p.from)
        assertEquals(7, p.days)
        assertEquals(LocalDate.of(2026, 11, 23), p.step(-1).to)
        assertEquals(LocalDate.of(2026, 12, 7), p.step(1).to)
    }

    @Test fun aCustomPeriodPutsItsDatesInOrder() {
        val p = DetailPeriod.custom(today, today.minusDays(9))
        assertEquals(today.minusDays(9), p.from)
        assertEquals(10, p.days)
    }

    @Test fun aDayWithoutAValueStaysEmptyAndTheAverageSkipsIt() {
        val days = listOf(DayRow(today.toString(), steps = 1000), DayRow(today.minusDays(2).toString(), steps = 3000))
        val v = DetailModel.values(Measure.STEPS, days, emptyList(), DetailPeriod.of(DetailRange.WEEK, today))
        assertEquals(7, v.size)
        assertNull(v[5].value)
        assertEquals(2000f, DetailModel.average(v))
        assertEquals(today.minusDays(2), DetailModel.oldest(Measure.STEPS, days, emptyList()))
    }

    @Test fun restingHeartRateDaysFarBelowTheDaysBeforeShowAsNoData() {
        // A week of 78 to 79 before it: the days the dip is measured against.
        val rest = listOf(78, 79, 78, 79, 78, 79, 78) + listOf(78, 40, 40, 78, 77, 78, 77)
        val days = rest.mapIndexed { i, hr -> DayRow(today.minusDays(13L - i).toString(), steps = 5000, hrRest = hr) }
        val v = DetailModel.values(Measure.HEART, days, emptyList(), DetailPeriod.of(DetailRange.WEEK, today))
        assertEquals(listOf(78f, null, null, 78f, 77f, 78f, 77f), v.map { it.value })
        // The steps of those days stay.
        assertEquals(7, DetailModel.values(Measure.STEPS, days, emptyList(), DetailPeriod.of(DetailRange.WEEK, today)).count { it.value != null })
        // The first stored day is never left out (no days before it): the oldest day stays the stored one.
        assertEquals(today.minusDays(13), DetailModel.oldest(Measure.HEART, days, emptyList()))
    }

    @Test fun aNightCountsOnItsEvening() {
        val n = NightRow(today.toString(), fellAsleep = "${today.minusDays(1)}T23:00:00", wokeUp = "${today}T07:00:00", totalMin = 480)
        val v = DetailModel.values(Measure.SLEEP, emptyList(), listOf(n), DetailPeriod.of(DetailRange.WEEK, today))
        assertEquals(8f, v.first { it.date == today.minusDays(1) }.value)
    }

    @Test fun energyAndDistanceInThePickedUnits() {
        val d = DayRow(today.toString(), kcal = 2000, distanceM = 8047)
        val p = DetailPeriod.of(DetailRange.WEEK, today)
        fun last(m: Measure, u: DisplayUnits = DisplayUnits()) = DetailModel.values(m, listOf(d), emptyList(), p, u).last().value!!
        assertEquals(2000f, last(Measure.ENERGY))
        assertEquals(8368f, last(Measure.ENERGY, DisplayUnits(kj = true)), 0.5f)
        assertEquals(8.047f, last(Measure.DISTANCE), 0.001f)
        assertEquals(5.0f, last(Measure.DISTANCE, DisplayUnits(miles = true)), 0.01f)
        assertEquals("2.000 kJ", Measure.ENERGY.text(2000f, java.util.Locale.forLanguageTag("nl"), DisplayUnits(kj = true)))
    }

    @Test fun nightValuesOnTheEveningAndOutOfRangeLeftOut() {
        val n = NightRow(today.toString(), fellAsleep = "${today.minusDays(1)}T23:00:00", score = 77, hr = 55, breathing = 14.2f, ansCharge = 3.46f)
        val bad = NightRow(today.minusDays(2).toString(), score = 0, hr = 0, breathing = Float.NaN, ansCharge = -99f)
        val p = DetailPeriod.of(DetailRange.WEEK, today)
        fun on(m: Measure, e: LocalDate) = DetailModel.values(m, emptyList(), listOf(n, bad), p).first { it.date == e }.value
        val evening = today.minusDays(1)
        assertEquals(77f, on(Measure.SLEEP_SCORE, evening))
        assertEquals(55f, on(Measure.NIGHT_HEART, evening))
        assertEquals(14.2f, on(Measure.NIGHT_BREATHING, evening))
        assertEquals(3.4f, on(Measure.NIGHT_CHARGE, evening)!!, 0.001f)
        listOf(Measure.SLEEP_SCORE, Measure.NIGHT_HEART, Measure.NIGHT_BREATHING, Measure.NIGHT_CHARGE).forEach { assertNull(on(it, today.minusDays(3))) }
        assertEquals("+3.4", Measure.NIGHT_CHARGE.text(3.4f, java.util.Locale.US))
    }

    /** Sleep in hours in the app's language: "7,5 u" in Dutch, "7.5 h" in English; the per-hour chart's labels too. */
    @Test fun hoursInTheAppsLanguage() {
        assertEquals("7,5 u", Measure.SLEEP.text(7.5f, java.util.Locale.forLanguageTag("nl"), DisplayUnits(hours = "u")))
        assertEquals("7.5 h", Measure.SLEEP.text(7.5f, java.util.Locale.US))
        assertEquals(listOf("0u", "6u", "12u", "18u"), io.github.excusemi.pulsesquared.ui.health.history.ChartLabels.hours(unit = "u").filterNotNull())
    }

    @Test fun aMeasureByItsRouteName() {
        assertEquals(Measure.CARDIO, Measure.of("CARDIO"))
        assertNull(Measure.of("nothing"))
    }

    /** A custom period never runs into the future, also when both picked days are after today. */
    @Test fun aPickedPeriodEndsTodayAtTheLatest() {
        val ahead = DetailModel.picked(today.plusDays(3), today.plusDays(8), today)
        assertEquals(today, ahead.from)
        assertEquals(today, ahead.to)
        val across = DetailModel.picked(today.minusDays(4), today.plusDays(2), today)
        assertEquals(today.minusDays(4), across.from)
        assertEquals(today, across.to)
    }
}
