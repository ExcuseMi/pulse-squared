package io.github.excusemi.pulsesquared.ui.devices

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.excusemi.pulsesquared.catalog.FamilyProfiles
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

private val builtInText = File("src/main/assets/${FamilyProfiles.ASSET}").readText()

/** The second pairing step of the GBX-H5600 in the built-in definitions. */
internal val builtInPairingStep2: String = pairingSteps(FamilyProfiles.family(FamilyProfiles.parse(builtInText), "GBX-H5600")!!)[1]

/** The pairing steps come from the definitions, per family. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class PairingStepsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun theStepsRenderFromTheDefinitions() {
        val changed = FamilyProfiles.parse(builtInText.replace("Keep the watch next to the phone.", "Hold the watch close to this phone."))
        rule.setContent { PulseSquaredTheme { PairingHelp(watchName = "CASIO GBX-H5600", profiles = changed) } }
        rule.onNodeWithText("Hold the watch close to this phone.").assertIsDisplayed()
        rule.onNodeWithText("Keep the watch next to the phone.").assertDoesNotExist()
    }

    @Test fun aFamilyWithoutStepsShowsNoGuide() {
        val none = FamilyProfiles.parse(builtInText.replace("\"pairing\": [", "\"pairing_unused\": ["))
        rule.setContent { PulseSquaredTheme { PairingHelp(watchName = "CASIO GBX-H5600", profiles = none) } }
        rule.onNodeWithText(builtInPairingStep2).assertDoesNotExist()
    }

    @Test fun theStepsHaveDutchWithEnglishAsFallback() {
        val fam = FamilyProfiles.family(FamilyProfiles.parse(builtInText), "GBX-H5600")!!
        assertEquals(emptyList<String>(), fam.pairing.filter { it.lang["nl"].isNullOrBlank() }.map { it.text.orEmpty() })
        assertEquals("Leg het horloge naast de telefoon.", pairingSteps(fam, tags = listOf("nl-BE"))[0])
        assertEquals("Keep the watch next to the phone.", pairingSteps(fam, tags = listOf("fr"))[0])
        val empty = builtInText.replace("\"nl\": \"Leg het horloge naast de telefoon.\"", "\"nl\": \"\"")
        assertTrue(FamilyProfiles.problems(FamilyProfiles.parse(empty)).any { "an empty nl text" in it })
    }

    @Test fun theBuiltInStepsAreThereAndBadOnesAreProblems() {
        assertEquals(6, pairingSteps(FamilyProfiles.family(FamilyProfiles.parse(builtInText), "GBX-H5600")!!).size)
        val bad = builtInText.replace("{ \"do\": \"Keep the watch next to the phone.\",", "{ \"press\": \"E\" }, { \"do\": \"\",")
            .replace("\"module\": \"3586\"", "\"module\": \"35x6\"")
        val p = FamilyProfiles.problems(FamilyProfiles.parse(bad))
        assertTrue(p.toString(), p.any { "pairing: button E" in it })
        assertTrue(p.toString(), p.any { "pairing: an empty step" in it })
        assertTrue(p.toString(), p.any { "module 35x6 is not 4 digits" in it })
    }
}
