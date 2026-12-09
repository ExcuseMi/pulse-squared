package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.MainBottomBar
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.mainTabs
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.tide.TidePageSamples
import io.github.excusemi.pulsesquared.ui.tide.TidePageActions
import io.github.excusemi.pulsesquared.ui.tide.TidePageContent
import io.github.excusemi.pulsesquared.ui.tide.TidePageUi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import org.junit.Test

/** The Tide page from recorded answers (Biarritz, Madrid inland): automatic, preset, offline, inland, no permission; the bar with the Tide tab. */
class TidePageScreenshotTest : ScreenshotTest() {
    private fun page(ui: TidePageUi) = @androidx.compose.runtime.Composable { TidePageContent(ui, TidePageSamples.NOW_MS, TidePageActions()) }

    @Test fun automaticLight() = snap("tide_page_automatic", false, content = page(TidePageSamples.automatic))
    @Test fun automaticDark() = snap("tide_page_automatic", true, content = page(TidePageSamples.automatic))
    /** Pinched out on the curve: hourly times, "Show all" under it. */
    @Test fun zoomedLight() = snap("tide_page_zoomed", false, before = {
        composeRule.onNode(androidx.compose.ui.test.hasTestTag(io.github.excusemi.pulsesquared.ui.tide.TIDE_CHART_TAG))
            .performScrollTo().performTouchInput {
                pinch(center - Offset(30f, 0f), center - Offset(width * 0.45f, 0f), center + Offset(30f, 0f), center + Offset(width * 0.45f, 0f), 400)
            }
        composeRule.waitForIdle()
    }, content = page(TidePageSamples.automatic))
    @Test fun presetLight() = snap("tide_page_preset", false, content = page(TidePageSamples.preset))
    @Test fun presetDark() = snap("tide_page_preset", true, content = page(TidePageSamples.preset))
    @Test fun offlineLight() = snap("tide_page_offline", false, content = page(TidePageSamples.offline))
    @Test fun offlineDark() = snap("tide_page_offline", true, content = page(TidePageSamples.offline))
    @Test fun inlandLight() = snap("tide_page_inland", false, content = page(TidePageSamples.inland))
    @Test fun inlandDark() = snap("tide_page_inland", true, content = page(TidePageSamples.inland))
    @Test fun noPermissionLight() = snap("tide_page_no_permission", false, content = page(TidePageSamples.noPermission))
    @Test fun differsLight() = snap("tide_page_set_watch", false, content = page(TidePageSamples.differs))
    @Test fun differsDark() = snap("tide_page_set_watch", true, content = page(TidePageSamples.differs))
    @Test fun sentLight() = snap("tide_page_sent", false, content = page(TidePageSamples.sent))
    @Test fun sentDark() = snap("tide_page_sent", true, content = page(TidePageSamples.sent))
    @Test fun barLight() = snap("main_bottom_bar_tide", false) { MainBottomBar(mainTabs(TabCaps(tide = true)), Screens.Tide.route) {} }
    @Test fun barDark() = snap("main_bottom_bar_tide", true) { MainBottomBar(mainTabs(TabCaps(tide = true)), Screens.Tide.route) {} }
}
