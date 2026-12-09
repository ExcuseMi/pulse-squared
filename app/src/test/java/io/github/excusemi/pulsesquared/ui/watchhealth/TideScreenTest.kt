package io.github.excusemi.pulsesquared.ui.watchhealth

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.tide.PortMethod
import io.github.excusemi.pulsesquared.tide.TideMode
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTextInput
import io.github.excusemi.pulsesquared.tide.SentPort
import io.github.excusemi.pulsesquared.tide.TidePorts
import org.avmedia.gshockapi.io.TideSettingCodec
import org.avmedia.gshockapi.io.TideStations
import org.avmedia.gshockapi.io.TideUserPointCodec
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Tide on the watch: one card says what the watch shows and how it picks its port (one choice of four, values shown);
 * the own points only for that method; the height unit, Another port and an own port shown plainly; the short credit line; "Not set" for a factory point;
 * the height unit a choice.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class TideScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var feet: Boolean? = null
    private var chosen: PortMethod? = null
    private var mode: TideMode? = null
    private var shown: Int? = null
    private var picked: Pair<Int, String?>? = null
    private val oostende = TideStations.ALL.first { it.name == "Oostende" }
    private val points = listOf(TideUserPointCodec.Point(4, 20, 51.23, 2.93, 1f, false), TideUserPointCodec.FACTORY, null)
    private val names = listOf("Oostende pier", "", "")
    private val onPort = TideUi(
        setting = TideSettingCodec.Setting(4, 0, 1, false), points = points, names = names,
        sent = SentPort("Oostende", TidePorts.hash(oostende), 1, 1_795_599_900_000L, true), stations = TideStations.ALL,
    )
    private val onPoint = onPort.copy(setting = TideSettingCodec.Setting(1, 0, 1, false))

    private fun show(ui: TideUi) =
        rule.setContent { TideContent(ui, {}, TideActions(choose = { chosen = it }, feet = { feet = it }, mode = { mode = it }, showSlot = { shown = it }, pick = { n, st -> picked = n to st?.name })) }

    @Test fun oneCardSaysWhatTheWatchShowsAndSwitchesBetweenTwoModes() {
        show(onPort)
        rule.onNodeWithText("Oostende").assertIsDisplayed()
        rule.onNodeWithText("From this app, since", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Automatic").assertIsDisplayed().performClick()
        rule.onNodeWithText("Automatic (nearest four)").assertIsDisplayed()
        // The other sources are a row of their own, not in the mode switch.
        rule.onNodeWithText("Choose a port").assertDoesNotExist()
        rule.onNodeWithText("Fixed ports (up to four)").performClick()
        assertEquals(TideMode.FIXED, mode)
    }

    @Test fun theOtherSourcesAreARowOfTheirOwn() {
        show(onPort)
        rule.onNodeWithText("Another port").performScrollTo().performClick()
        listOf("Choose a port", "My place").forEach { rule.onNodeWithText(it).assertIsDisplayed() }
        rule.onNodeWithText("Watch preset").performClick()
        assertEquals(PortMethod.PRESET, chosen)
    }

    @Test fun ownPointsShowOnlyForThatMethod() {
        show(onPort)
        rule.onNodeWithText("Oostende pier").assertDoesNotExist()
        rule.onNodeWithText("Another port").performScrollTo().performClick()
        rule.onNodeWithText("My place").performClick()
        rule.onNodeWithText("Oostende pier").assertIsDisplayed()
        rule.onNodeWithText("It stores three", substring = true).assertIsDisplayed()
    }

    @Test fun enteringFixedPortsAsksBeforeReplacingThePersonsOwnPoints() {
        show(onPort.copy(foreign = listOf(1)))
        rule.onNodeWithText("Automatic").performClick()
        rule.onNodeWithText("Fixed ports (up to four)").performClick()
        rule.onNodeWithText("My place 1", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(null, mode)
        rule.onNodeWithText("Automatic").performClick()
        rule.onNodeWithText("Fixed ports (up to four)").performClick()
        rule.onNodeWithText("Replace").performClick()
        assertEquals(TideMode.FIXED, mode)
    }

    @Test fun fixedPortsListFourSlotsTheShownOneAndTheirAccuracy() {
        val a = TideStations.ALL.first { it.name != "Oostende" }
        val ui = onPort.copy(mode = TideMode.FIXED, picks = listOf(oostende, a, null, null), setting = TideSettingCodec.Setting(4, 0, 1, false),
            points = listOf(TideUserPointCodec.Point(7, 5, a.latitude, a.longitude, 1f, false), null, null))
        show(ui)
        rule.onNodeWithText("Fixed ports", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Port 1 (shown)").assertIsDisplayed()
        rule.onNodeWithText("Exact").assertIsDisplayed()
        rule.onNodeWithText("Estimate, high tide 7:05 AM").assertIsDisplayed()
        rule.onNodeWithText("Port 1 is exact", substring = true).performScrollTo().assertIsDisplayed()
        assertEquals(2, rule.onAllNodesWithText("Not set").fetchSemanticsNodes().size)
        // Show port 2 on the watch.
        rule.onNodeWithText(a.name).performClick()
        rule.onNodeWithText("Show on the watch").performClick()
        assertEquals(2, shown)
    }

    @Test fun theStationSearchFindsByNameAndPicks() {
        var got: String? = null
        rule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme { StationSearch(onPort) { got = it.name } } }
        rule.onNodeWithTag("fixed-result-Oostende").assertExists()
        rule.onNodeWithTag("fixed-search").performTextInput("dunk")
        rule.onNodeWithTag("fixed-result-Oostende").assertDoesNotExist()
        rule.onAllNodesWithText("Dunkerque", substring = true).onFirst().performClick()
        assertEquals("Dunkerque", got)
    }

    @Test fun theHeightUnitShowsPlainlyAndNoAdvanced() {
        show(onPort)
        rule.onNodeWithText("Height unit").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Advanced", ignoreCase = true).assertDoesNotExist()
        // The watch's raw values (which record, its form, the port ids) are no settings: not on the page.
        listOf("Data shown (raw)", "Record form", "Port ids").forEach { rule.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test fun theAttributionIsOneShortLineThatOpensTheFullCredit() {
        show(onPort)
        rule.onNodeWithText("Hart-Davis", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Tide data: TICON-4, CC BY 4.0").assertIsDisplayed().performClick()
        rule.onNodeWithText("Hart-Davis", substring = true).assertExists()
    }

    @Test fun aFactoryPointSaysNotSet() {
        show(onPoint)
        rule.onNodeWithText("35.60", substring = true).assertDoesNotExist()
        rule.onNodeWithText("09:00").assertDoesNotExist()
        rule.onNodeWithText("Point 2").assertIsDisplayed()
        rule.onNodeWithText("4:20 AM").assertIsDisplayed()
        assertEquals(2, rule.onAllNodesWithText("Not set").fetchSemanticsNodes().size)
    }

    @Test fun theHeightUnitIsAChoice() {
        show(onPort)
        rule.onNodeWithText("Heights in feet").assertDoesNotExist()
        rule.onNodeWithText("Height unit").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Metres").performScrollTo().performClick()
        rule.onNodeWithText("Feet").performClick()
        assertEquals(true, feet)
    }
}
