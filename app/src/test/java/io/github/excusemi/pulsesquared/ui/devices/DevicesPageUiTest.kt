package io.github.excusemi.pulsesquared.ui.devices

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The landing page: first start is the welcome with "Add a watch"; with known watches their cards, a tap opens one. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class DevicesPageUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val gbx = DeviceItem("GBX-H5600", "AA:BB:CC:DD:EE:01", isLastUsed = true, isAlwaysConnected = true, modelName = "CASIO GBX-H5600")

    @Test
    fun firstStartShowsTheWelcomeAndTheAddButton() {
        var adds = 0
        rule.setContent { PulseSquaredTheme { DevicesContent(DevicesUi(), DevicesActions(add = { adds++ })) } }
        rule.onNodeWithTag("welcome").assertIsDisplayed()
        rule.onNodeWithText(rule.activity.getString(io.github.excusemi.pulsesquared.R.string.device_pairing_how)).assertIsDisplayed()
        // The steps and the manual live in the "?" sheet, not on the page.
        rule.onNodeWithText(builtInPairingStep2).assertDoesNotExist()
        rule.onNodeWithTag("manual_module").assertDoesNotExist()
        rule.onNodeWithText("Add a watch", useUnmergedTree = true).performClick()
        assertEquals(1, adds)
    }

    /** Adding is only Android's chooser: no scan of our own, no found list, no second way in. */
    @Test
    fun noScanUiRemains() {
        rule.setContent { PulseSquaredTheme { DevicesContent(DevicesUi(listOf(gbx)), DevicesActions()) } }
        listOf("Scan", "Scan again", "Scan for watches", "Scan for more", "System list", "Looking for watches nearby", "Add").forEach {
            assertEquals(it, 0, rule.onAllNodesWithText(it).fetchSemanticsNodes().size)
        }
        rule.onNodeWithTag("scan").assertDoesNotExist()
        rule.onNodeWithText("Add a watch", useUnmergedTree = true).assertIsDisplayed()
    }

    /** "?" opens the help: with a known GBX-H5600 the guide and the prefilled module. */
    @Test
    fun theQuestionMarkOpensTheHelpWithTheKnownModule() {
        rule.setContent { PulseSquaredTheme { DevicesContent(DevicesUi(listOf(gbx)), DevicesActions()) } }
        rule.onNodeWithTag("pairing-how").performClick()
        rule.onNodeWithTag("pairing_help").assertIsDisplayed()
        rule.onNodeWithTag("manual_module").assertTextContains("3586")
        rule.onNodeWithText(builtInPairingStep2).assertExists()
    }

    @Test
    fun aKnownWatchShowsItsCardNoWelcomeAndATapOpensIt() {
        var opened: DeviceItem? = null
        rule.setContent {
            PulseSquaredTheme {
                DevicesContent(DevicesUi(listOf(gbx), mapOf(gbx.address to WatchSummary(battery = 83, stepsToday = 6420))), DevicesActions(open = { opened = it }))
            }
        }
        rule.onNodeWithTag("welcome").assertDoesNotExist()
        rule.onNodeWithText("6,420").assertIsDisplayed()
        rule.onNodeWithText("GBX-H5600").performClick()
        assertEquals(gbx, opened)
    }

    /** After the first connection the card reads by itself and says so until the values are in. */
    @Test
    fun aCardBeingReadSaysReading() {
        var reading by androidx.compose.runtime.mutableStateOf(setOf(gbx.address.uppercase()))
        rule.setContent { PulseSquaredTheme { DevicesContent(DevicesUi(listOf(gbx), reading = reading), DevicesActions()) } }
        rule.onNodeWithText("Syncing...").assertIsDisplayed()
        reading = emptySet()
        rule.waitForIdle()
        rule.onNodeWithText("Syncing...").assertDoesNotExist()
    }
}
