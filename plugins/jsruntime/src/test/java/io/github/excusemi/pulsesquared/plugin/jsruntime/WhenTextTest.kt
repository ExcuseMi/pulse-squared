package io.github.excusemi.pulsesquared.plugin.jsruntime

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/** "Updated today 01:07": the day in words when it is today or yesterday, the time in the phone's 12 or 24 hour clock. */
class WhenTextTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(day: Int, hour: Int, minute: Int) = LocalDateTime.of(2026, 11, day, hour, minute).atZone(zone).toInstant().toEpochMilli()
    private val now = at(27, 9, 30)

    @Test fun todayAndYesterdayAreSaidInWordsAnOlderDayIsADate() {
        assertEquals(WhenText.Day.TODAY, WhenText.day(at(27, 1, 7), now, zone))
        assertEquals(WhenText.Day.TODAY, WhenText.day(at(27, 0, 0), now, zone))
        assertEquals(WhenText.Day.YESTERDAY, WhenText.day(at(26, 23, 59), now, zone))
        assertEquals(WhenText.Day.OTHER, WhenText.day(at(25, 12, 0), now, zone))
        // The day is the phone's own: 23:30 UTC is already tomorrow in Brussels.
        assertEquals(WhenText.Day.YESTERDAY, WhenText.day(at(26, 0, 30), now, zone))
        assertEquals(WhenText.Day.OTHER, WhenText.day(at(26, 0, 30), now, ZoneId.of("UTC")))
    }

    @Test fun theTimeFollowsThePhonesClock() {
        assertEquals("01:07", WhenText.time(at(27, 1, 7), zone, Locale.forLanguageTag("nl-BE"), is24h = true))
        assertEquals("1:07 AM", WhenText.time(at(27, 1, 7), zone, Locale.US, is24h = false).replace(' ', ' '))
        assertEquals("13:40", WhenText.time(at(27, 13, 40), zone, Locale.US, is24h = true))
    }

    @Test fun anOlderDayIsTheLocalesShortDate() {
        assertEquals("25/11/2026", WhenText.date(at(25, 12, 0), zone, Locale.forLanguageTag("nl-BE")))
    }
}
