package io.github.excusemi.pulsesquared.ui.devices

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import java.util.Locale
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The way to the watch's manual: under the pairing steps and on Device > About this watch. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class ManualLinkUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val opened = mutableListOf<String>()
    private lateinit var locale: Locale

    @Before fun keepLocale() { locale = Locale.getDefault(); Locale.setDefault(Locale.GERMANY) }
    @After fun restoreLocale() = Locale.setDefault(locale)

    @Test
    fun withoutAKnownWatchTheFamilysStepsShowAndTheManualNeedsFourDigits() {
        rule.setContent { PulseSquaredTheme { PairingHelp(openUrl = { opened += it }) } }
        // The app works with one family: its steps show at once, no module number asked first.
        rule.onNodeWithText(rule.activity.getString(io.github.excusemi.pulsesquared.R.string.device_pairing_need_module)).assertDoesNotExist()
        rule.onNodeWithText(builtInPairingStep2).assertIsDisplayed()
        rule.onNodeWithTag("manual_module").assertTextContains("3586")
        rule.onNodeWithTag("manual_module").performTextClearance()
        rule.onNodeWithText("Open the manual").assertIsNotEnabled()
        rule.onNodeWithTag("manual_module").performTextInput("35a8")
        rule.onNodeWithText("Open the manual").assertIsNotEnabled()
        rule.onNodeWithTag("manual_module").performTextInput("6 99")
        rule.onNodeWithTag("manual_module").assertTextContains("3586")
        rule.onNodeWithText("Open the manual").assertIsEnabled().performClick()
        assertEquals(listOf("https://support.casio.com/global/de/wat/manual/3586_de/"), opened)
    }

    @Test
    fun aKnownFamilyPrefillsTheFieldAndShowsTheGuide() {
        rule.setContent { PulseSquaredTheme { PairingHelp(watchName = "CASIO GBX-H5600", openUrl = { opened += it }) } }
        rule.onNodeWithTag("manual_module").assertTextContains("3586")
        rule.onNodeWithText(builtInPairingStep2).assertIsDisplayed()
        rule.onNodeWithText("Open the manual").performClick()
        assertEquals(listOf("https://support.casio.com/global/de/wat/manual/3586_de/"), opened)
    }

    @Test
    fun deviceAboutShowsTheKnownModule() {
        rule.setContent { PulseSquaredTheme { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks(openUrl = { opened += it })) } }
        rule.onNodeWithText("Manual (module 3586)").performScrollTo().performClick()
        assertEquals(listOf("https://support.casio.com/global/de/wat/manual/3586_de/"), opened)
    }

    @Test
    fun deviceAboutOfAnUnknownWatchHasTheField() {
        rule.setContent { PulseSquaredTheme { DeviceContent(DeviceUi("CASIO OCW-S7000", 83, true), DeviceLinks(openUrl = { opened += it })) } }
        rule.onNodeWithTag("manual_module").performScrollTo().performTextInput("5633")
        rule.onNodeWithText("Open the manual").performScrollTo().performClick()
        assertEquals(listOf("https://support.casio.com/global/de/wat/manual/5633_de/"), opened)
    }
}
