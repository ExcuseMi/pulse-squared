package io.github.excusemi.pulsesquared.surf

import io.github.excusemi.pulsesquared.tide.MemStore
import io.github.excusemi.pulsesquared.tide.Place
import io.github.excusemi.pulsesquared.tide.TideFixtures
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurfStoreTest {
    private val kv = MemStore()
    private val store = SurfStore(kv)
    private val spot = TideFixtures.BIARRITZ

    @Test fun offByDefaultWithTheDefaultSettings() {
        assertFalse(store.alert().on)
        assertEquals(SurfPrefs(), store.prefs(spot))
        assertEquals(7 * 60, store.prefs(spot).fromMin)
        assertEquals(20 * 60, store.prefs(spot).toMin)
    }

    @Test fun settingsArePerSpot() {
        val p = SurfPrefs(setOf(TidePhase.LOW, TidePhase.MID), TideDirection.RISING, 1.5, 6 * 60, 21 * 60, NotifyAt.MORNING)
        store.setPrefs(spot, p)
        assertEquals(p, store.prefs(spot))
        // The same spot a few hundred metres off is the same spot; another place has its own.
        assertEquals(p, store.prefs(Place("Biarritz beach", 43.481, -1.561)))
        assertEquals(SurfPrefs(), store.prefs(Place("Oostende", 51.22, 2.91)))
    }

    @Test fun theAlertPatternIsKeptPerSpotAndNormalByDefault() {
        assertEquals("normal", store.prefs(spot).pattern)
        store.setPrefs(spot, SurfPrefs(pattern = "own:ab12"))
        assertEquals("own:ab12", store.prefs(spot).pattern)
    }

    @Test fun alertKeepsItsSpotAndLastDay() {
        store.setAlert(SurfAlertState(true, spot, LocalDate.of(2026, 6, 2)))
        assertEquals(SurfAlertState(true, spot, LocalDate.of(2026, 6, 2)), SurfStore(kv).alert())
    }
}
