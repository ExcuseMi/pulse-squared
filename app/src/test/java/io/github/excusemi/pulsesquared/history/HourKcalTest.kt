package io.github.excusemi.pulsesquared.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The steps and energy per hour: each read's part added to the stored hour, never more in all than the day's total. */
class HourKcalTest {
    private val d = "2026-12-08"

    private fun read(dayKcal: Int?, vararg hours: Pair<Int, Int>) =
        HistoryBatch(listOf(DayRow(d, kcal = dayKcal)), hours.map { (h, k) -> HourRow(d, h, kcal = k) }, emptyList())

    @Test fun aSecondReadOfTheSameHourIsAddedToIt() {
        val stored = listOf(HourRow(d, 14, steps = 300, kcal = 30))
        val out = HourKcal.added(read(1530, 14 to 40, 15 to 8), mapOf(d to stored), mapOf(d to DayRow(d, kcal = 1480)))
        assertEquals(70, out.hours.first { it.hour == 14 }.kcal)
        assertEquals(8, out.hours.first { it.hour == 15 }.kcal)
        // Laid over the stored row: the steps stay.
        assertEquals(300, out.hours.first { it.hour == 14 }.over(stored.first()).steps)
    }

    @Test fun theFirstReadOfADayIsTakenAsItIs() {
        val out = HourKcal.added(read(573, 0 to 95, 5 to 96), emptyMap(), mapOf(d to null))
        assertEquals(listOf(95, 96), out.hours.map { it.kcal })
    }

    /** The stored hours already hold the day's 1530 kcal; the read brings 70 again while the day grew by 5: 5 is added. */
    @Test fun aReadWhoseSlotsAreAlreadyInAddsOnlyWhatTheDayGrew() {
        val stored = listOf(HourRow(d, 13, kcal = 1460), HourRow(d, 14, kcal = 70))
        val out = HourKcal.added(read(1535, 14 to 70), mapOf(d to stored), mapOf(d to DayRow(d, kcal = 1530)))
        assertEquals(75, out.hours.single().kcal)
    }

    @Test fun aSmallReadOverIncompleteHoursCounts() {
        val out = HourKcal.added(read(1530, 14 to 45), mapOf(d to listOf(HourRow(d, 14, kcal = 30))), mapOf(d to DayRow(d, kcal = 1500)))
        assertEquals(75, out.hours.single().kcal)
    }

    /**
     * A stalled read stored the day row (1527) without hours; the next read brings the 52 kcal since the last full read
     * (hours stored up to 1500), the day is 1552 now. Before, 52 was more than the day grew since the stalled read (25 +
     * slack) and the read's energy was left out for good.
     */
    @Test fun aReadAfterAStalledReadIsAdded() {
        val stored = listOf(HourRow(d, 17, kcal = 1450), HourRow(d, 18, kcal = 50))
        val out = HourKcal.added(read(1552, 18 to 30, 19 to 22), mapOf(d to stored), mapOf(d to DayRow(d, kcal = 1527)))
        assertEquals(listOf(80, 22), out.hours.map { it.kcal })
    }

    /** The excess over the day comes off the read's earliest hours, never below what was stored. */
    @Test fun theExcessComesOffTheReadsEarliestHours() {
        assertEquals(mapOf(17 to 0, 18 to 40), HourKcal.kept(mapOf(16 to 500, 17 to 100), mapOf(17 to 30, 18 to 50), 640))
        assertEquals(mapOf(17 to 30, 18 to 50), HourKcal.kept(mapOf(17 to 100), mapOf(17 to 30, 18 to 50), null))
        assertEquals(mapOf(17 to 0, 18 to 0), HourKcal.kept(mapOf(17 to 100), mapOf(17 to 30, 18 to 50), 90))
    }

    @Test fun anHourWithoutStepsKeepsNone() {
        val out = HourKcal.added(read(100, 3 to 10), emptyMap(), mapOf(d to null))
        assertNull(out.hours.single().steps)
    }
}
