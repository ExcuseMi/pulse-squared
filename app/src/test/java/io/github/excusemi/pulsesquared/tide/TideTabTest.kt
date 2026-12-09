package io.github.excusemi.pulsesquared.tide

import io.github.excusemi.pulsesquared.MainRoutes
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.mainTabs
import io.github.excusemi.pulsesquared.ui.tide.TideToday
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tide is no tab any more: a card on Today for a watch with tides, opening the tide page (a sub-page). */
class TideTabTest {
    private fun routes(watch: String) = mainTabs(TabCaps.of(watch)).map { it.route }

    @Test fun noWatchHasATideTab() {
        assertFalse(Capabilities.hasTide("CASIO DW-H5600"))
        assertTrue(Capabilities.hasTide("CASIO GBX-H5600"))
        for (w in listOf("CASIO DW-H5600", "CASIO GBX-H5600", "CASIO GW-B5600", "")) assertFalse(w, Screens.Tide.route in routes(w))
        assertTrue("the watch with tides knows it (the card)", TabCaps.of("CASIO GBX-H5600").tide)
        assertFalse(TabCaps.of("CASIO DW-H5600").tide)
    }

    @Test fun theTidePageIsASubPageOpenedInsideATab() {
        assertTrue(Screens.Tide in MainRoutes.subPages)
        assertFalse(Screens.Tide in MainRoutes.tabRoots)
    }

    /** Today's highs and lows in the place's own time: the day of the offset, not the phone's. */
    @Test fun todaysHighsAndLowsAreThoseOfThePlacesDay() {
        val day = java.time.LocalDate.of(2026, 12, 2)
        val start = day.atStartOfDay().toEpochSecond(java.time.ZoneOffset.ofHours(1))
        // A clean semi-diurnal curve over two days, hourly: highs and lows about every 6 h.
        val levels = (-24..48).map { h -> Level(start + h * 3600L, kotlin.math.cos(2 * Math.PI * h / 12.4)) }
        val today = TideToday.of(levels, 3600, day)
        assertTrue(today.size in 3..5)
        assertTrue(today.any { it.high } && today.any { !it.high })
        assertTrue(today.all { it.atSec in start until start + 86_400 })
    }
}
