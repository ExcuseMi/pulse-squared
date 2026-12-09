package io.github.excusemi.pulsesquared.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The energy per hour: each read's part added to the stored hour, a read sent again left out. */
class HourKcalTest {
    private val d = "2026-12-08"

    private fun read(dayKcal: Int?, vararg hours: Pair<Int, Int>) =
        HistoryBatch(listOf(DayRow(d, kcal = dayKcal)), hours.map { (h, k) -> HourRow(d, h, kcal = k) }, emptyList())

    @Test fun aSecondReadOfTheSameHourIsAddedToIt() {
        val stored = listOf(HourRow(d, 14, steps = 300, kcal = 30))
        val out = HourKcal.added(read(1530, 14 to 40, 15 to 8), mapOf(d to stored), mapOf(d to 1480))
        assertEquals(70, out.hours.first { it.hour == 14 }.kcal)
        assertEquals(8, out.hours.first { it.hour == 15 }.kcal)
        // Laid over the stored row: the steps stay.
        assertEquals(300, out.hours.first { it.hour == 14 }.over(stored.first()).steps)
    }

    @Test fun theFirstReadOfADayIsTakenAsItIs() {
        val out = HourKcal.added(read(573, 0 to 95, 5 to 96), emptyMap(), mapOf(d to null))
        assertEquals(listOf(95, 96), out.hours.map { it.kcal })
    }

    @Test fun aReadWhoseSlotsAreAlreadyInKeepsTheStoredHours() {
        val stored = listOf(HourRow(d, 14, kcal = 70))
        // The day grew by 5 kcal, the read brings 70: the same slots again.
        val out = HourKcal.added(read(1535, 14 to 70), mapOf(d to stored), mapOf(d to 1530))
        assertNull(out.hours.single().kcal)
        assertEquals(70, out.hours.single().over(stored.single()).kcal)
    }

    @Test fun slotEdgesWithinTheSlackStillCount() {
        val out = HourKcal.added(read(1530, 14 to 45), mapOf(d to listOf(HourRow(d, 14, kcal = 30))), mapOf(d to 1500))
        assertEquals(75, out.hours.single().kcal)
    }
}
