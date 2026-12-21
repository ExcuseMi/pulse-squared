package io.github.excusemi.pulsesquared.ui.routine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 4 routines, "rain" searched, the match deleted: 3 left, the field stays while "rain" still filters, so it can be cleared. */
class RoutinesSearchTest {
    @Test fun theFieldStaysWhileAQueryFilters() {
        assertTrue(showSearch(4, ""))
        assertFalse(showSearch(3, ""))
        assertTrue(showSearch(3, "rain"))
        assertTrue(showSearch(0, "rain"))
    }
}
