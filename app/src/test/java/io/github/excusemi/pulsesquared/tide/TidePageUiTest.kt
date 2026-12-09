package io.github.excusemi.pulsesquared.tide

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import io.github.excusemi.pulsesquared.ui.tide.TidePageActions
import io.github.excusemi.pulsesquared.ui.tide.TidePageContent
import io.github.excusemi.pulsesquared.ui.tide.TidePageUi
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The page says which location is used, shows kept data with its age when offline, names an inland sea point's distance. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class TidePageUiTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var setWatch = 0
    private fun show(ui: TidePageUi) = rule.setContent { TidePageContent(ui, TidePageSamples.NOW_MS, TidePageActions(setWatch = { setWatch++ })) }

    @Test fun theNearestStationIsNamedWithItsDistance() {
        show(TidePageSamples.differs)
        rule.onNodeWithText("Nearest: Oostende, 1 km. ", substring = true).assertIsDisplayed()
    }

    @Test fun aDifferingPortOffersTheNearest() {
        show(TidePageSamples.differs)
        rule.onNodeWithText("Zeebrugge").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("From this app, since", substring = true).assertExists()
        rule.onNodeWithText("Set watch to Oostende").performScrollTo().performClick()
        assertEquals(1, setWatch)
    }

    @Test fun theSendResultIsShownAndTheOfferGoes() {
        show(TidePageSamples.sent)
        rule.onNodeWithText("Oostende sent to the watch and selected.").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("From this app, since", substring = true).assertExists()
        rule.onNodeWithText("Set watch to Oostende").assertDoesNotExist()
    }

    @Test fun farFromEveryStationTheSeaPointIsNamed() {
        show(TidePageSamples.preset.copy(near = TidePorts.nearest(43.48, -1.56, org.avmedia.gshockapi.io.TideStations.ALL)))
        rule.onNodeWithText("No tide station within 50 km. Estimate for open sea", substring = true).assertIsDisplayed()
    }

    @Test fun offlineShowsTheKeptDataAndItsAge() {
        show(TidePageSamples.offline)
        rule.onNodeWithText("No network. Showing data from 2 h ago.").assertIsDisplayed()
        rule.onNodeWithText("Rising").assertIsDisplayed()
        rule.onNodeWithText("Updated", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun automaticAndPresetSayWhichIsUsed() {
        show(TidePageSamples.automatic)
        rule.onNodeWithText("Automatic").assertIsDisplayed()
        rule.onNodeWithText("Phone location", substring = true).assertIsDisplayed()
    }

    @Test fun aPresetShowsItsName() {
        show(TidePageSamples.preset)
        rule.onNodeWithText(TideFixtures.BIARRITZ.name).assertIsDisplayed()
        rule.onNodeWithText("Chosen place", substring = true).assertIsDisplayed()
    }

    @Test fun inlandNamesTheNearestSeaPointAndItsDistance() {
        show(TidePageSamples.inland)
        rule.onNodeWithText("Inland: estimate for the nearest sea", substring = true).assertIsDisplayed()
    }

    @Test fun noPermissionOffersBothWaysOut() {
        show(TidePageSamples.noPermission)
        rule.onNodeWithText("Location permission is off. Allow it, or choose a place.").assertIsDisplayed()
        rule.onNodeWithText("Allow location").assertIsDisplayed()
        rule.onNodeWithText("Choose a place").assertIsDisplayed()
    }
}
