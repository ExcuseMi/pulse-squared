package io.github.excusemi.pulsesquared.ui.devices

import java.time.ZoneId
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** The watch drawing's clock follows the phone's zone after a change, not the zone of the app's start (review 12-18 slice 13 M3). */
class PhoneClockTest {
    private val before = TimeZone.getDefault()

    @After fun back() = TimeZone.setDefault(before)

    @Test fun theZoneFollowsAChange() {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Brussels"))
        val clock = PhoneClock
        assertEquals(ZoneId.of("Europe/Brussels"), clock.zone)
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Lisbon"))
        assertEquals(ZoneId.of("Europe/Lisbon"), clock.zone)
        // The LCD's hour is Lisbon's now.
        val lisbon = java.time.LocalDateTime.now(ZoneId.of("Europe/Lisbon"))
        val t = LcdTime.of(clock, twentyFour = true)
        if (lisbon.minute == java.time.LocalDateTime.now(clock).minute) assertEquals(lisbon.hour, t.hour)
    }
}
