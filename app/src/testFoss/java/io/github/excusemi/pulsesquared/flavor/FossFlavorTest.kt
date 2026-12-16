package io.github.excusemi.pulsesquared.flavor

import android.location.LocationManager
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.phoneevents.PlatformProviders
import io.github.excusemi.pulsesquared.phoneevents.PlatformSensing
import io.github.excusemi.pulsesquared.phoneevents.Sensing
import io.github.excusemi.pulsesquared.phoneevents.SensingSupport
import io.github.excusemi.pulsesquared.update.StoreUpdates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test fun itSensesPositionAndPlacesOnly() {
        assertSame(PlatformSensing, Flavor.sensing)
        assertEquals(setOf(Sensing.POSITION, Sensing.PLACES), Flavor.sensing.supported)
        assertEquals(setOf(PhoneSource.SLEEP), SensingSupport.missing(Flavor.sensing.supported))
        // Driving asks for no activity permission: Android Auto alone.
        assertEquals(emptyList<String>(), PhoneSource.DRIVING.permissions(34, Flavor.sensing.supported))
    }

    @Test fun thePositionComesFromTheRightProvider() {
        val all = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        assertEquals(LocationManager.GPS_PROVIDER, PlatformProviders.pick(true, all, 34))
        assertEquals(LocationManager.NETWORK_PROVIDER, PlatformProviders.pick(true, listOf(LocationManager.NETWORK_PROVIDER), 34))
        assertEquals(LocationManager.NETWORK_PROVIDER, PlatformProviders.pick(false, all, 34))
        assertEquals(LocationManager.FUSED_PROVIDER, PlatformProviders.pick(false, listOf(LocationManager.GPS_PROVIDER, LocationManager.FUSED_PROVIDER), 31))
        assertEquals(LocationManager.GPS_PROVIDER, PlatformProviders.pick(false, listOf(LocationManager.GPS_PROVIDER, LocationManager.FUSED_PROVIDER), 30))
        assertNull(PlatformProviders.pick(false, listOf(LocationManager.PASSIVE_PROVIDER), 34))
    }

    private val OfficialBranch = io.github.excusemi.pulsesquared.plugin.jsruntime.OfficialPlugins.STABLE_BRANCH
}
