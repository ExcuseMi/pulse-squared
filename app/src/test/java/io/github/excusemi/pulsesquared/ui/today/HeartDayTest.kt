package io.github.excusemi.pulsesquared.ui.today

import org.avmedia.gshockapi.model.HeartRateSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Today's fine heart rate chart from the 2-minute slots. Made-up data. */
class HeartDayTest {
    private val day = LocalDate.of(2026, 11, 24)
    private val now = day.atTime(18, 0)
    private fun slot(h: Int, m: Int, bpm: Int, reliability: Int? = null, d: LocalDate = day) = HeartRateSlot(d.atTime(h, m), bpm, reliability)

    @Test fun everySlotIsAPointAndTheScaleStartsJustUnderTheLow() {
        val d = HeartDay.of((0 until 30).map { slot(9, it * 2, 61 + it) }, day, now)!!
        assertEquals(30, d.points.size)
        assertEquals(1, d.runs.size)
        assertTrue("floor ${d.low}", d.low in 45..60)
        assertTrue("top ${d.high}", d.high >= 90)
    }

    @Test fun aTimeWithoutMeasurementsStaysEmpty() {
        val d = HeartDay.of(listOf(slot(7, 0, 60), slot(7, 2, 62), slot(7, 10, 63), slot(17, 0, 120), slot(17, 2, 125)), day, now)!!
        assertEquals(listOf(3, 2), d.runs.map { it.size })
        assertEquals(62, d.near(7 * 60 + 3)!!.bpm)
        assertNull(d.near(12 * 60))
    }

    @Test fun anUntrustedValueShowsDimmedAndOnlyInAnHourWithoutATrustedOne() {
        val d = HeartDay.of(listOf(slot(7, 0, 60, 90), slot(7, 2, 140, 10), slot(8, 0, 88, 10)), day, now)!!
        assertEquals(listOf(60 to false, 88 to true), d.points.map { it.bpm to it.dim })
    }

    @Test fun anotherDayTheFutureAndImpossibleValuesAreLeftOut() {
        val d = HeartDay.of(listOf(slot(23, 50, 50, d = day.minusDays(1)), slot(8, 0, 70), slot(8, 2, 0), slot(8, 4, 250), slot(19, 0, 90)), day, now)!!
        assertEquals(listOf(70), d.points.map { it.bpm })
        assertNull(HeartDay.of(listOf(slot(23, 50, 50, d = day.minusDays(1))), day, now))
        assertNull(HeartDay.of(emptyList(), day, now))
    }

    @Test fun theHourThatComesTwiceIsOneHour() {
        val d = HeartDay.of(listOf(slot(2, 0, 50), slot(2, 2, 51), slot(2, 0, 52), slot(2, 2, 53), slot(3, 0, 54)), day, now)!!
        assertEquals(listOf(120, 122, 180), d.points.map { it.minute })
    }

    @Test fun aMostlyEmptyDaySaysWhy() {
        assertEquals(HrGap.ACTIVITIES, TodayModel.hrDayGap("activities", emptyList(), now))
        assertEquals(HrGap.OFF, TodayModel.hrDayGap("off", emptyList(), now))
        // Only a workout in the evening: the day before it is empty.
        assertEquals(HrGap.ACTIVITIES, TodayModel.hrDayGap("activities", listOf(slot(17, 30, 120), slot(17, 58, 130)), now))
        assertNull(TodayModel.hrDayGap("always", emptyList(), now))
        assertNull(TodayModel.hrDayGap(null, emptyList(), now))
    }
}
