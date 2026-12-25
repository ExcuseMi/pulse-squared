package io.github.excusemi.pulsesquared.flavor

import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.phoneevents.PlatformSensing
import io.github.excusemi.pulsesquared.phoneevents.Sensing
import io.github.excusemi.pulsesquared.phoneevents.SensingSupport
import io.github.excusemi.pulsesquared.update.StoreUpdates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * The foss build: no support tools, no updater, Android's own location. Driving is Android Auto alone and Sleep is not
 * in this version; home and areas work.
 */
class FossFlavorTest {
    @Test fun theBuildHasNoSupportToolsAndNoUpdater() {
        assertEquals("foss", Flavor.NAME)
        assertSame(NoSupport, Flavor.support)
        assertSame(StoreUpdates, Flavor.updates)
        assertEquals(OfficialBranch, Flavor.pluginBranch)
    }

    @Test fun itSensesPlacesOnly() {
        assertSame(PlatformSensing, Flavor.sensing)
        assertEquals(setOf(Sensing.PLACES), Flavor.sensing.supported)
        assertEquals(setOf(PhoneSource.SLEEP), SensingSupport.missing(Flavor.sensing.supported))
        // Driving asks for no activity permission: Android Auto alone.
        assertEquals(emptyList<String>(), PhoneSource.DRIVING.permissions(34, Flavor.sensing.supported))
    }

    private val OfficialBranch = io.github.excusemi.pulsesquared.plugin.jsruntime.OfficialPlugins.STABLE_BRANCH
}
