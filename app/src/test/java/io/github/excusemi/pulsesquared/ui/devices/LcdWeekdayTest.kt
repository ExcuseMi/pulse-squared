package io.github.excusemi.pulsesquared.ui.devices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** The drawn LCD writes the weekday in English, as every H5600 does, with letters the dot font has. */
class LcdWeekdayTest {
    @Test fun inEnglishInTheFontsLetters() {
        val days = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU").map { LcdTime.Sample.copy(weekday = it).weekday3 }
        assertEquals(listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"), days)
        days.forEach { d -> d.forEach { c -> assertNotNull("$d $c", LcdFont.BOLD[c]) } }
    }
}
