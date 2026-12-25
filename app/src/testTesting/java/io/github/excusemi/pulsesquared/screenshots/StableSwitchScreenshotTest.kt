package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.search.SearchContext
import io.github.excusemi.pulsesquared.search.SearchIndex
import io.github.excusemi.pulsesquared.search.SearchRegistry
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.settings.AboutContent
import io.github.excusemi.pulsesquared.update.STABLE_PROGRESS_TAG
import io.github.excusemi.pulsesquared.update.STABLE_ROW_KEY
import io.github.excusemi.pulsesquared.update.STABLE_ROW_TAG
import io.github.excusemi.pulsesquared.update.StableDialog
import io.github.excusemi.pulsesquared.update.StableRow
import io.github.excusemi.pulsesquared.update.StableState
import io.github.excusemi.pulsesquared.update.UpdateInfo
import io.github.excusemi.pulsesquared.update.updateRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** "Switch to stable" with the update rows of About, and what its dialog says (made-up versions). */
class StableSwitchScreenshotTest : ScreenshotTest() {
    private val offer = StableState.Offer(UpdateInfo(510, "0.1.510", "https://example.com/a.apk", "0".repeat(64), ""), mobileData = false)

    private val about = @androidx.compose.runtime.Composable {
        AboutContent("0.1.500", "1.4.2", updates = {
            updateRows("https://example.com/releases", "Up to date (12:04)", ready = false, onSetChannel = {}, onCheckNow = {}, onInstall = {}, more = listOf { StableRow {} })
        })
    }

    private fun show(state: StableState, dark: Boolean = false, onTake: (StableState.Offer) -> Unit = {}, onClose: () -> Unit = {}, onHide: () -> Unit = {}) =
        composeRule.setContent { PulseSquaredTheme(darkTheme = dark) { androidx.compose.material3.Surface { about(); StableDialog(state, "0.1.500", onTake, onClose, onHide) } } }

    private fun shot(name: String) { composeRule.waitForIdle(); com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/$name.png") }

    @Test fun rowLight() = snap("stable_row", false, content = about)
    @Test fun rowDark() = snap("stable_row", true, content = about)
    @Test @Config(qualifiers = "+de") fun rowGerman() = snap("stable_row_de", false, content = about)

    @Test fun theOfferSaysWhatStaysAndWhatGoes() {
        var taken: StableState.Offer? = null
        show(offer, onTake = { taken = it })
        shot("stable_offer")
        for (t in listOf(R.string.stable_offer_keeps, R.string.stable_offer_after, R.string.stable_offer_confirm)) composeRule.onNodeWithText(str(t)).assertExists()
        composeRule.onNodeWithText(str(R.string.stable_offer_mobile)).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.stable_take)).performClick()
        assertEquals(offer, taken)
    }

    @Test @Config(qualifiers = "+nl") fun offerOnMobileDataDutch() {
        show(offer.copy(mobileData = true), dark = true)
        shot("stable_offer_mobile_nl")
        composeRule.onNodeWithText(str(R.string.stable_offer_mobile)).assertExists()
    }

    @Test fun anOlderStableNamesBothVersions() {
        var hidden = 0
        show(StableState.Older("0.1.480"), onHide = { hidden++ })
        shot("stable_older")
        composeRule.onNodeWithText(str(R.string.stable_older, "0.1.480", "0.1.500")).assertExists()
        composeRule.onNodeWithText(str(R.string.ok)).performClick()
        assertEquals(1, hidden)
    }

    @Test fun theDownloadShowsHowFarAndCanBeCancelled() {
        var closed = 0
        show(StableState.Downloading("0.1.510", 42), onClose = { closed++ })
        shot("stable_downloading")
        composeRule.onNodeWithTag(STABLE_PROGRESS_TAG).assertExists()
        composeRule.onNodeWithText(str(R.string.stable_downloading, "0.1.510", 42)).assertExists()
        composeRule.onNodeWithText(str(R.string.cancel)).performClick()
        assertEquals(1, closed)
    }

    @Test fun theBuildHasTheRowAndSearchFindsIt() {
        composeRule.setContent { PulseSquaredTheme { androidx.compose.foundation.layout.Column { io.github.excusemi.pulsesquared.update.UpdateSources.moreRows().forEach { it() } } } }
        composeRule.onNodeWithTag(STABLE_ROW_TAG).assertExists()
        val e = SearchRegistry.build(SearchContext(ApplicationProvider.getApplicationContext())).first { it.key == STABLE_ROW_KEY }
        assertEquals(io.github.excusemi.pulsesquared.Screens.About.route, e.route)
        for (q in listOf("stable", "leave testing", "stabiel", "testversie verlaten", "stabil", "Testversion verlassen")) assertTrue(q, SearchIndex.score(e, q) > 0)
    }
}
