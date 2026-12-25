package io.github.excusemi.pulsesquared.utils

import io.github.excusemi.pulsesquared.ui.today.TodayModel
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** Steps and distances use the grouping and decimal mark of the app's language (Dutch once read "6,420" and "5.25 km"). */
class NumbersInLanguageTest {
    private val nl = Locale.forLanguageTag("nl-NL")

    @Test fun dutchNumbers() {
        assertEquals("6.420", TodayModel.steps(6420, nl))
        assertEquals("5,25 km", Distance.text(5.25, false, nl))
        assertEquals("12,5 km/u", Distance.speed(12.5, false, nl))
        assertEquals("12,5 km/h", Distance.speed(12.5, false, java.util.Locale.GERMANY))
    }

    @Test fun englishNumbers() {
        assertEquals("6,420", TodayModel.steps(6420, Locale.UK))
        assertEquals("5.25 km", Distance.text(5.25, false, Locale.UK))
    }
}
