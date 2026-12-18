package io.github.excusemi.pulsesquared.wakeup

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** Review 12-18 slice 02 L2: alarm times for the watch are ASCII digits whatever the phone's locale. */
class AsciiAlarmTimeTest {
    @Test fun aPersianPhoneStillWritesAsciiTimes() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("fa-IR"))
            assertEquals("07:05", WatchAlarmMapper.shown(true, 7 * 60 + 5))
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            assertEquals("23:59", WatchAlarmMapper.shown(true, 23 * 60 + 59))
        } finally {
            Locale.setDefault(before)
        }
    }
}
