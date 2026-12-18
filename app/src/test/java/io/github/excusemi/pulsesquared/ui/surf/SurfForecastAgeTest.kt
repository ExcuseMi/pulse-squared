package io.github.excusemi.pulsesquared.ui.surf

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Tide page kept open from Monday: on Wednesday the good windows come from a forecast read again. */
class SurfForecastAgeTest {
    @Test fun aKeptForecastIsReadAgainOnceOld() {
        val at = 1_000_000_000L
        assertTrue(SurfViewModel.fresh(at, at + 60_000))
        assertFalse(SurfViewModel.fresh(at, at + SurfViewModel.FORECAST_MS))
        assertFalse(SurfViewModel.fresh(at, at + 2 * 24 * 3_600_000L))
        // A clock set back: read again rather than trust it.
        assertFalse(SurfViewModel.fresh(at, at - 1))
    }
}
