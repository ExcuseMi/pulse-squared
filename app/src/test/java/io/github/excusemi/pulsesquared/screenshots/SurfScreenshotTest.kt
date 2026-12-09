package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.surf.NotifyAt
import io.github.excusemi.pulsesquared.surf.SurfAlertState
import io.github.excusemi.pulsesquared.surf.SurfFixtures
import io.github.excusemi.pulsesquared.surf.SurfPrefs
import io.github.excusemi.pulsesquared.surf.SurfWindows
import io.github.excusemi.pulsesquared.surf.TideDirection
import io.github.excusemi.pulsesquared.surf.TidePhase
import io.github.excusemi.pulsesquared.tide.TideFixtures
import io.github.excusemi.pulsesquared.ui.surf.SurfActions
import io.github.excusemi.pulsesquared.ui.surf.SurfSectionContent
import io.github.excusemi.pulsesquared.ui.surf.SurfUi
import org.junit.Test

/** The Tide tab's Surf card, off and set up (recorded Biarritz hours). */
class SurfScreenshotTest : ScreenshotTest() {
    private val h = SurfFixtures.biarritz

    private val spot = TideFixtures.BIARRITZ
    private val prefs = SurfPrefs(setOf(TidePhase.MID), TideDirection.RISING, 1.0, notify = NotifyAt.EVENING)
    private val windows = SurfWindows.find(h, prefs, SurfFixtures.at(1, 0), SurfFixtures.at(3, 23))
    private val off = SurfUi(spot = spot, next = null, offsetSeconds = 3600)
    private val on = SurfUi(spot = spot, prefs = prefs, alert = SurfAlertState(true, spot), next = windows, offsetSeconds = 3600)

    private fun card(ui: SurfUi) = @androidx.compose.runtime.Composable {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { SurfSectionContent(ui, SurfActions()) }
    }

    @Test fun cardOffLight() = snap("surf_tide_card_off", false, content = card(off))
    @Test fun cardOffDark() = snap("surf_tide_card_off", true, content = card(off))
    @Test fun cardOnLight() = snap("surf_tide_card_on", false, content = card(on))
    @Test fun cardOnDark() = snap("surf_tide_card_on", true, content = card(on))
}
