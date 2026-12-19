package io.github.excusemi.pulsesquared.update

import androidx.work.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Test

/** Betas check and download on Wi-Fi only when nobody asks; the stable build on any network. */
class BetaWifiTest {
    @Test fun betasWaitForWifi() = assertEquals(NetworkType.UNMETERED, Updater.autoNetwork(wifiOnly = true))

    @Test fun theStableBuildTakesAnyNetwork() = assertEquals(NetworkType.CONNECTED, Updater.autoNetwork(wifiOnly = false))

    /** Shared by both updater builds (src/testUpdater): the beta waits for Wi-Fi, the GitHub stable build does not. */
    @Test fun eachBuildHasItsOwnNetwork() =
        assertEquals(io.github.excusemi.pulsesquared.BuildConfig.FLAVOR == "beta", UpdateSources.WIFI_ONLY)
}
