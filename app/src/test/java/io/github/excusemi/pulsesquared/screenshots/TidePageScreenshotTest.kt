package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.MainBottomBar
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.mainTabs
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.tide.TidePageSamples
import io.github.excusemi.pulsesquared.ui.tide.TidePageActions
import io.github.excusemi.pulsesquared.ui.tide.TidePageContent
import io.github.excusemi.pulsesquared.ui.tide.TidePageUi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import org.junit.Test

/** The Tide page from recorded answers (Biarritz, Madrid inland): automatic, preset, offline, inland, no permission; the bar with the Tide tab. */
class TidePageScreenshotTest : ScreenshotTest() {
    private fun page(ui: TidePageUi) = @androidx.compose.runtime.Composable { TidePageContent(ui, TidePageSamples.NOW_MS, TidePageActions()) }

    @Test fun automatic() = snapBoth("tide_page_automatic", content = page(TidePageSamples.automatic))
    /** Pinched out on the curve: hourly times, "Show all" under it. */
    @Test fun zoomedLight() = snap("tide_page_zoomed", false, before = {
        composeRule.onNode(androidx.compose.ui.test.hasTestTag(io.github.excusemi.pulsesquared.ui.tide.TIDE_CHART_TAG))
            .performScrollTo().performTouchInput {
                pinch(center - Offset(30f, 0f), center - Offset(width * 0.45f, 0f), center + Offset(30f, 0f), center + Offset(width * 0.45f, 0f), 400)
            }
        composeRule.waitForIdle()
    }, content = page(TidePageSamples.automatic))
    @Test fun preset() = snapBoth("tide_page_preset", content = page(TidePageSamples.preset))
    @Test fun offline() = snapBoth("tide_page_offline", content = page(TidePageSamples.offline))
    @Test fun inland() = snapBoth("tide_page_inland", content = page(TidePageSamples.inland))
    @Test fun noPermissionLight() = snap("tide_page_no_permission", false, content = page(TidePageSamples.noPermission))
    // "On the watch" is at the end of the page: the offer to set the watch, and after it what was sent.
    @Test fun differs() = snapBoth("tide_page_set_watch", before = { toOnTheWatch(); composeRule.onNodeWithText(setWatch).assertIsDisplayed() }, content = page(TidePageSamples.differs))
    @Test fun sent() = snapBoth("tide_page_sent", before = {
        toOnTheWatch()
        composeRule.onNodeWithText(TidePageSamples.sent.watchMessage!!).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(setWatch).assertDoesNotExist()
    }, content = page(TidePageSamples.sent))
    private val setWatch get() = str(R.string.tide_set_watch_to, "Oostende")
    private fun toOnTheWatch() { composeRule.onNodeWithText(str(R.string.tide_on_watch_title)).performScrollTo() }
    @Test fun bar() = snapBoth("main_bottom_bar_tide") { MainBottomBar(mainTabs(TabCaps(tide = true)), Screens.Tide.route) {} }
}
