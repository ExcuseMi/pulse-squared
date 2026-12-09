package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.material3.Text
import androidx.compose.ui.test.onNodeWithTag
import io.github.excusemi.pulsesquared.MainTabsHost
import io.github.excusemi.pulsesquared.NAV_RAIL_TAG
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.mainTabs
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * A phone in landscape: the tabs on a rail at the side and a one-line top bar, so a page keeps most of its height
 * (the large title and the bottom bar left about 320 px). Portrait keeps the bottom bar and the large title.
 */
class LandscapeScreenshotTest : ScreenshotTest() {
    private val tabs = mainTabs(TabCaps(tide = true))

    private val host = @androidx.compose.runtime.Composable {
        MainTabsHost(tabs) { _, _ ->
            SwScreen("Routines") {
                SwCard { Text("Nu actief") }
                io.github.excusemi.pulsesquared.ui.design.GroupCard(rows = (1..6).map { i -> @androidx.compose.runtime.Composable { SwListRow("Routine $i", subtitle = "Horlogelicht aan") } })
            }
        }
    }

    private fun railShown(shown: Boolean) {
        composeRule.waitForIdle()
        if (shown) composeRule.onNodeWithTag(NAV_RAIL_TAG).assertExists() else composeRule.onNodeWithTag(NAV_RAIL_TAG).assertDoesNotExist()
    }

    /** The page's content starts high: the title shares the action row. */
    private fun titleOnTheActionRow() {
        val top = composeRule.onNodeWithTag("top_bar_title").fetchSemanticsNode().boundsInRoot.top
        assertTrue("title top $top", top < 60 * 2.8f)
    }

    @Test @Config(qualifiers = "nl-w800dp-h360dp-450dpi") fun landscapeDutch() = snap("landscape_rail_nl", false, before = { railShown(true); titleOnTheActionRow() }, content = host)
    @Test @Config(qualifiers = "nl-w800dp-h360dp-450dpi") fun landscapeDutchDark() = snap("landscape_rail_nl", true, before = { railShown(true) }, content = host)
    @Test @Config(qualifiers = "w800dp-h360dp-450dpi") fun landscapeEnglish() = snap("landscape_rail", false, before = { railShown(true) }, content = host)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-450dpi") fun portraitDutch() = snap("portrait_bar_nl", false, before = { railShown(false) }, content = host)
}
