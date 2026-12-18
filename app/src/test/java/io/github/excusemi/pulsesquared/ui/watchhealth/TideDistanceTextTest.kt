package io.github.excusemi.pulsesquared.ui.watchhealth

import org.junit.Assert.assertEquals
import org.junit.Test

/** The tide port lists give the distance in the person's unit, rounded (review 12-18 slice 13 M5). */
class TideDistanceTextTest {
    @Test fun kmRoundedNotCut() = assertEquals("Oostende, 5 km", stationWithDistance("Oostende", 4.9, miles = false))

    @Test fun milesForAMilesUser() = assertEquals("Dover, 10 mi", stationWithDistance("Dover", 16.0, miles = true))

    @Test fun noPlaceNoDistance() = assertEquals("Dover", stationWithDistance("Dover", null, miles = true))
}

/** An automatic tide update that found the watch busy leaves no empty note (review 12-18 slice 13 L2). */
class TideAfterRunTest {
    @Test fun blankIsNoNote() {
        assertEquals(null, TideViewModel.afterRun(""))
        assertEquals(null, TideViewModel.afterRun(" "))
        assertEquals("Sent.", TideViewModel.afterRun("Sent."))
    }
}

/** A station closer than half a unit is "<1 km", never "0 km"; rounded, in the person's unit (review fix). */
class TideNearDistanceTest {
    @Test fun underHalfAUnit() {
        assertEquals("<1 km", io.github.excusemi.pulsesquared.utils.Distance.near(0.3, miles = false))
        assertEquals("<1 mi", io.github.excusemi.pulsesquared.utils.Distance.near(0.7, miles = true))
        assertEquals("Oostende, <1 km", stationWithDistance("Oostende", 0.2, miles = false))
    }

    @Test fun roundedAboveIt() {
        assertEquals("1 km", io.github.excusemi.pulsesquared.utils.Distance.near(0.6, miles = false))
        assertEquals("5 km", io.github.excusemi.pulsesquared.utils.Distance.near(4.9, miles = false))
    }
}
