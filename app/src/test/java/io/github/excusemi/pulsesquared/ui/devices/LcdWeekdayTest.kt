package io.github.excusemi.pulsesquared.ui.devices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** The drawn LCD writes the weekday in the watch's weekday language, with letters the dot font has. */
class LcdWeekdayTest {
    private val sat = LcdTime.Sample

    @Test fun inTheWatchsLanguage() {
        assertEquals("SAT", sat.weekday3)
        assertEquals("SAB", sat.weekday3("spanish"))
        assertEquals("SAM", sat.copy(language = "French").weekday3)
        assertEquals("SAM", sat.weekday3("german"))
        // No Cyrillic letters: English.
        assertEquals("SAT", sat.weekday3("russian"))
        assertEquals("SAT", sat.weekday3(null))
    }

    @Test fun everyLetterIsInTheFont() {
        val days = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
        for (lang in listOf("english", "spanish", "french", "german", "italian")) for (d in days) {
            sat.copy(weekday = d).weekday3(lang).forEach { c -> assertNotNull("$lang $d $c", LcdFont.BOLD[c]) }
        }
    }
}
