package io.github.excusemi.pulsesquared.utils

import io.github.excusemi.pulsesquared.battery.TemperatureUnits
import io.github.excusemi.pulsesquared.utils.AppTemperature.Choice
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The temperature unit, the distance default by region, energy in kcal or kJ, and whole distances. */
class UnitChoicesTest {
    @Test fun temperatureFollowsThePhonesPreferenceThenItsRegion() {
        assertTrue(AppTemperature.fahrenheit(Choice.AUTO, "", "US"))
        assertFalse(AppTemperature.fahrenheit(Choice.AUTO, "", "BE"))
        assertFalse(AppTemperature.fahrenheit(Choice.AUTO, null, null))
        // Android 14's own preference wins over the region.
        assertTrue(AppTemperature.fahrenheit(Choice.AUTO, "fahrenhe", "BE"))
        assertFalse(AppTemperature.fahrenheit(Choice.AUTO, "celsius", "US"))
    }

    @Test fun anAppChoiceWinsOverThePhone() {
        assertFalse(AppTemperature.fahrenheit(Choice.CELSIUS, "fahrenhe", "US"))
        assertTrue(AppTemperature.fahrenheit(Choice.FAHRENHEIT, "celsius", "BE"))
    }

    @Test fun temperatureTexts() {
        assertEquals("5 °C", TemperatureUnits.text(5, false))
        assertEquals("41 °F", TemperatureUnits.text(5, true))
    }

    @Test fun milesByRegionUntilChosen() {
        assertTrue(AppUnits.milesOf(null, "US"))
        assertTrue(AppUnits.milesOf(null, "GB"))
        assertFalse(AppUnits.milesOf(null, "NL"))
        assertFalse(AppUnits.milesOf(null, null))
        // A choice the person made stays.
        assertFalse(AppUnits.milesOf("false", "US"))
        assertTrue(AppUnits.milesOf("true", "NL"))
    }

    @Test fun energyInTheWatchsUnit() {
        assertEquals("1,234 kcal", Energy.text(1234, false, Locale.US))
        assertEquals("5.163 kJ", Energy.text(1234, true, Locale.forLanguageTag("nl")))
    }

    @Test fun wholeDistances() {
        assertEquals("12 km", Distance.whole(12, false))
        assertEquals("31 mi", Distance.whole(50, true))
    }
}
