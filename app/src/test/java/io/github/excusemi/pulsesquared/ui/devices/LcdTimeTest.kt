package io.github.excusemi.pulsesquared.ui.devices

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class LcdTimeTest {
    private fun at(h: Int, m: Int = 5, s: Int = 7) = LocalDateTime.of(2026, 12, 9, h, m, s)

    @Test fun twelveHourHasNoLeadingZero() {
        assertArrayEquals(intArrayOf(-1, 9, 0, 5), LcdTime.of(at(21), twentyFour = false).timeDigits())
        assertArrayEquals(intArrayOf(1, 2, 0, 5), LcdTime.of(at(0), twentyFour = false).timeDigits())
        assertArrayEquals(intArrayOf(1, 2, 0, 5), LcdTime.of(at(12), twentyFour = false).timeDigits())
        assertArrayEquals(intArrayOf(1, 1, 0, 5), LcdTime.of(at(23), twentyFour = false).timeDigits())
    }

    @Test fun twentyFourHour() {
        assertArrayEquals(intArrayOf(0, 9, 0, 5), LcdTime.of(at(9), twentyFour = true).timeDigits())
        assertArrayEquals(intArrayOf(2, 1, 0, 5), LcdTime.of(at(21), twentyFour = true).timeDigits())
        assertArrayEquals(intArrayOf(0, 7), LcdTime.of(at(21), twentyFour = true).secondDigits())
    }

    @Test fun weekdayAndDate() {
        val t = LcdTime.of(at(9), twentyFour = true)
        assertEquals("WE", t.weekday)
        assertArrayEquals(intArrayOf(9, -1, 1, 2), t.dateDigits())
        assertEquals(listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU"), (7..13).map { LcdTime.of(LocalDateTime.of(2026, 12, it, 8, 0), true).weekday })
    }

    @Test fun theSampleIsTheScreenshotsTime() {
        assertEquals(LcdTime("SA", 25, 2, 10, 58, 28, false), LcdTime.Sample)
        assertArrayEquals(intArrayOf(1, 0, 5, 8), LcdTime.Sample.timeDigits())
        assertArrayEquals(intArrayOf(2, 5, -1, 2), LcdTime.Sample.dateDigits())
    }
}
