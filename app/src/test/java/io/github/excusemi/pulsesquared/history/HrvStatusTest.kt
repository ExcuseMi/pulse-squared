package io.github.excusemi.pulsesquared.history

import io.github.excusemi.pulsesquared.history.HrvStatus.Ready
import io.github.excusemi.pulsesquared.history.HrvStatus.TooFew
import io.github.excusemi.pulsesquared.history.HrvStatus.Verdict
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** The last 7 nights against the normal range of the 21 evenings before them. */
class HrvStatusTest {
    private val end = LocalDate.of(2026, 12, 4)

    /** A night on the evening [back] days before [end], asleep at [at] (after midnight: the next day's date). */
    private fun night(back: Int, hrv: Int?, at: String = "23:00", min: Int = 420): NightRow {
        val evening = end.minusDays(back.toLong())
        val asleep = if (at < "12:00") evening.plusDays(1) else evening
        return NightRow(evening.plusDays(1).toString(), fellAsleep = "${asleep}T$at:00", wokeUp = "${evening.plusDays(1)}T07:00:00", totalMin = min, hrv = hrv)
    }

    /** 21 normal-range nights valued 40 to 60: 25th percentile 45, 75th 55. */
    private val base = (7..27).map { b -> night(b, 40 + (b - 7)) }

    private fun week(vararg v: Int) = v.mapIndexed { i, x -> night(i, x) }

    private fun status(nights: List<NightRow>) = HrvStatus.of(nights, end)

    @Test fun within() {
        val s = status(base + week(50, 49, 51, 50, 48, 52, 50)) as Ready
        assertEquals(Verdict.WITHIN, s.verdict)
        assertEquals(45f, s.low)
        assertEquals(55f, s.high)
        assertEquals(50f, s.week)
    }

    @Test fun belowAndAbove() {
        assertEquals(Verdict.BELOW, (status(base + week(38, 40, 42, 39, 41, 40, 40)) as Ready).verdict)
        assertEquals(Verdict.ABOVE, (status(base + week(60, 62, 58, 61, 59, 60, 60)) as Ready).verdict)
    }

    @Test fun boundsAreWithin() {
        assertEquals(Verdict.WITHIN, (status(base + week(45, 45, 45, 45, 45, 45, 45)) as Ready).verdict)
        assertEquals(Verdict.WITHIN, (status(base + week(55, 55, 55, 55, 55, 55, 55)) as Ready).verdict)
        // Just past a bound: 44.86 and 55.14.
        assertEquals(Verdict.BELOW, (status(base + week(45, 45, 45, 45, 45, 45, 44)) as Ready).verdict)
        assertEquals(Verdict.ABOVE, (status(base + week(55, 55, 55, 55, 55, 55, 56)) as Ready).verdict)
    }

    @Test fun theWeekDoesNotMoveItsOwnRange() {
        val s = status(base + week(20, 20, 20, 20, 20, 20, 20)) as Ready
        assertEquals(45f, s.low)
        assertEquals(Verdict.BELOW, s.verdict)
    }

    @Test fun noNightsNeedsThreeWeeks() = assertEquals(TooFew(21), status(emptyList()))

    @Test fun tenNightsNeedElevenMore() {
        // Evenings end-9 to end: in 11 nights the range has 10 old + 4 new, the week 7 new.
        assertEquals(TooFew(11), status((0..9).map { night(it, 45) }))
    }

    @Test fun minimumCountsExactly() {
        // 14 range nights and 4 week nights: enough.
        val enough = (7..20).map { night(it, 45) } + listOf(0, 2, 4, 6).map { night(it, 45) }
        assertEquals(Verdict.WITHIN, (status(enough) as Ready).verdict)
        // One night less in the range: tomorrow's night moves the last week's oldest into it.
        assertEquals(TooFew(1), status(enough.drop(1)))
    }

    @Test fun nightsWithoutAValueDoNotCount() {
        val nights = (7..20).map { night(it, if (it == 10) null else if (it == 11) 0 else 45) } + week(45, 45, 45, 45, 45, 45, 45)
        // 12 range nights with a value: two more evenings move week nights into the range.
        assertEquals(TooFew(2), status(nights))
    }

    @Test fun aShortWeekWaitsForEnoughNights() {
        // Only 3 nights, the oldest of the week: they stay 3 until the 4th new night.
        assertEquals(TooFew(4), status(base + listOf(6, 5, 4).map { night(it, 45) }))
    }

    @Test fun unevenDatesFollowTheEvening() {
        // Asleep at 01:30 is still the evening before; two nights on one evening: the longer counts.
        val week = (0..6).map { night(it, 50, at = "01:30") } + night(0, 20, min = 60)
        val s = status(base + week) as Ready
        assertEquals(50f, s.week)
    }

    @Test fun percentileInterpolates() {
        assertEquals(42.5f, HrvStatus.percentile(listOf(40f, 50f), 0.25))
        assertEquals(40f, HrvStatus.percentile(listOf(40f), 0.75))
    }
}
