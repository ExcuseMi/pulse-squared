package io.github.excusemi.pulsesquared.worldtime

import org.junit.Assert.assertEquals
import org.junit.Test

/** Review 12-18 06-I1: the page's now was fixed at the view model's first state; it follows the clock and the phone's zone. */
class WorldTimeNowTest {
    @Test fun atMovesNowAndTheHomeZone() {
        val opened = WorldTimeUi(nowMs = 1_000L, homeZone = "Europe/Brussels", slots = 2)
        val later = opened.at(13_000_000L, "Europe/Lisbon")
        assertEquals(13_000_000L, later.nowMs)
        assertEquals("Europe/Lisbon", later.homeZone)
        assertEquals(2, later.slots)
    }

    @Test fun tickWaitsToTheNextMinute() {
        assertEquals(60_000L, WorldTimeUi.toNextMinute(120_000L))
        assertEquals(1L, WorldTimeUi.toNextMinute(119_999L))
        assertEquals(30_000L, WorldTimeUi.toNextMinute(90_000L))
    }
}
