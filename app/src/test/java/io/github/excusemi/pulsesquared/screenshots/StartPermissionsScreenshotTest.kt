package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.utils.START_PERMISSIONS_TAG
import io.github.excusemi.pulsesquared.utils.StartPermissionPhase
import io.github.excusemi.pulsesquared.utils.StartPermissionsContent
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** The first start's explanation behind Android's dialogs, and the screen when Bluetooth was denied; NL. */
class StartPermissionsScreenshotTest : ScreenshotTest() {
    private var allowed = false
    private var settings = false

    @Test @Config(qualifiers = "+nl") fun askingDutch() {
        snap("start_permissions_asking_nl", false) { StartPermissionsContent(StartPermissionPhase.ASKING, str(R.string.perm_bluetooth), {}, {}) }
        composeRule.onNodeWithTag(START_PERMISSIONS_TAG).assertExists()
    }

    @Test @Config(qualifiers = "+nl") fun deniedDutch() {
        snap("start_permissions_denied_nl", false) { StartPermissionsContent(StartPermissionPhase.DENIED, str(R.string.perm_bluetooth), { allowed = true }, {}) }
        composeRule.onNodeWithTag("start-perm-allow").performClick()
        assertTrue(allowed)
    }

    @Test @Config(qualifiers = "+nl") fun deniedForGoodDutch() {
        snap("start_permissions_settings_nl", false) { StartPermissionsContent(StartPermissionPhase.DENIED_FOR_GOOD, str(R.string.perm_bluetooth), {}, { settings = true }) }
        composeRule.onNodeWithTag("start-perm-settings").performClick()
        assertTrue(settings)
    }

    @Test fun askingEnglish() = snap("start_permissions_asking", false) {
        StartPermissionsContent(StartPermissionPhase.ASKING, str(R.string.perm_bluetooth), {}, {})
    }

    @Test fun deniedEnglish() = snap("start_permissions_denied", false) {
        StartPermissionsContent(StartPermissionPhase.DENIED, str(R.string.perm_bluetooth), {}, {})
    }
}
