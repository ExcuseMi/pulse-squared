package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithText
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.ui.catalog.CategoryContent
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.design.SaveState
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Device > Watch faces in English and Dutch: the Custom face with its item while the read-back still checks, and a
 * face the watch did not keep, with the library's own sentence worded in the app's language.
 */
class FacesPageScreenshotTest : ScreenshotTest() {
    private val h5600 = TestCaps.GBX_H5600
    private val values = mapOf("watch_face" to "custom", "custom_slot" to "highest_lowest_heart_rate")

    private val checking = CategoryUi(SettingsCatalog.FACES, SaverState(shown = values, confirmed = values, checking = setOf("watch_face", "custom_slot"), save = SaveState.Saved), h5600, connected = true)
    private val notKept = CategoryUi(SettingsCatalog.FACES,
        SaverState(shown = mapOf("watch_face" to "time_only", "custom_slot" to "heart_rate"), errors = mapOf("watch_face" to SettingReasons.LIB_NOT_KEPT),
            save = SaveState.Failed(SettingReasons.LIB_NOT_KEPT)),
        h5600, connected = true)

    // The header's one indicator ends a long setting name with "…" by design (at most 180 dp).
    private val headerCut = setOf("Onderdeel van de Custom-wijzerplaat opslaan…")

    @Test fun checkingLight() = snap("faces_checking", false) { CategoryContent(checking) }
    @Test fun checkingDark() = snap("faces_checking", true) { CategoryContent(checking) }
    @Test fun notKeptLight() = snap("faces_not_kept", false) { CategoryContent(notKept) }
    @Test fun notKeptDark() = snap("faces_not_kept", true) { CategoryContent(notKept) }
    @Test @Config(qualifiers = "+nl") fun checkingDutchLight() = snap("faces_checking_nl", false, allowCut = headerCut) { CategoryContent(checking) }
    @Test @Config(qualifiers = "+nl") fun checkingDutchDark() = snap("faces_checking_nl", true, allowCut = headerCut) { CategoryContent(checking) }
    @Test @Config(qualifiers = "+nl") fun notKeptDutchLight() = snap("faces_not_kept_nl", false) { CategoryContent(notKept) }
    @Test @Config(qualifiers = "+nl") fun notKeptDutchDark() = snap("faces_not_kept_nl", true) { CategoryContent(notKept) }

    /** The library's sentence reaches the row in Dutch, and the Custom face keeps the watch's own name. */
    @Test @Config(qualifiers = "+nl")
    fun theRowSpeaksDutchAndTheCustomFaceKeepsItsName() {
        composeRule.setContent { CategoryContent(notKept) }
        composeRule.onNodeWithText(SettingReasons.LIB_NOT_KEPT).assertDoesNotExist()
        composeRule.onNodeWithText("Het horloge heeft de wijziging niet bewaard. Kijk de instelling na op het horloge.").assertExists()
        composeRule.onNodeWithText("Staat op de Custom-wijzerplaat; kies die eerst").assertExists()
    }
}
