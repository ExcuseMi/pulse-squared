package io.github.excusemi.pulsesquared.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Coordinates typed as a place's address are used as they are; anything else is an address. */
class PlaceLookupTest {
    @Test fun coordinates() {
        assertEquals(50.85 to 4.35, PlaceLookup.coordinates(" 50.85, 4.35 "))
        assertEquals(-33.0 to 151.2, PlaceLookup.coordinates("-33;151.2"))
        for (no in listOf("Main Street 12", "91, 4", "50.85", "12 34", "50.85, 200", "")) assertNull(no, PlaceLookup.coordinates(no))
    }
}
