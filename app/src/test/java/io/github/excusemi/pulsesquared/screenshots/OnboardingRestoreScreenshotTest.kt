package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.ui.devices.DeviceItem
import io.github.excusemi.pulsesquared.ui.devices.DevicesActions
import io.github.excusemi.pulsesquared.ui.devices.DevicesContent
import io.github.excusemi.pulsesquared.ui.devices.DevicesUi
import io.github.excusemi.pulsesquared.ui.devices.RESTORED_NOTE_TAG
import io.github.excusemi.pulsesquared.ui.devices.RESTORE_FIRST_TAG
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** The first start: Restore from a backup under Add your watch; after a restore, the backup's watch waits for its pairing. */
class OnboardingRestoreScreenshotTest : ScreenshotTest() {
    private val actions = DevicesActions(restore = {})
    private val restoredCard = DeviceItem("Desk", "AA:BB:CC:DD:06:3D", isLastUsed = true, isAlwaysConnected = true, modelName = "CASIO GBX-H5600")
    private val restored = DevicesUi(devices = listOf(restoredCard), restored = setOf(restoredCard.address))

    @Composable private fun Page(ui: DevicesUi) = DevicesContent(ui, actions)

    private fun first(name: String, dark: Boolean) =
        snap(name, dark, before = { composeRule.onNodeWithTag(RESTORE_FIRST_TAG).performScrollTo() }) { Page(DevicesUi()) }
    private fun after(name: String, dark: Boolean) =
        snap(name, dark, before = { composeRule.onNodeWithTag(RESTORED_NOTE_TAG).performScrollTo() }) { Page(restored) }

    @Test fun firstLight() = first("devices_restore_first", false)
    @Test fun firstDark() = first("devices_restore_first", true)
    @Test @Config(qualifiers = "+nl") fun firstNl() = first("devices_restore_first_nl", false)
    @Test fun restoredLight() = after("devices_restored_waiting", false)
    @Test @Config(qualifiers = "+nl") fun restoredNl() = after("devices_restored_waiting_nl", false)

    /** With a linked watch there is no restore row: it is offered before the first watch only. */
    @Test fun notOfferedOnceAWatchIsLinked() {
        composeRule.setContent { Page(DevicesUi(devices = listOf(restoredCard))) }
        assertEquals(0, composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag(RESTORE_FIRST_TAG)).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("add").assertIsDisplayed()
    }
}
