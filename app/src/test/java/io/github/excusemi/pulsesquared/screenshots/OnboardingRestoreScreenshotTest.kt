package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.devices.DeviceItem
import io.github.excusemi.pulsesquared.ui.devices.DevicesActions
import io.github.excusemi.pulsesquared.ui.devices.DevicesContent
import io.github.excusemi.pulsesquared.ui.devices.DevicesUi
import io.github.excusemi.pulsesquared.ui.devices.RESTORED_NOTE_TAG
import io.github.excusemi.pulsesquared.ui.devices.RESTORE_FIRST_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** The first start: Restore from a backup above Add your watch; after a restore, the backup's watch waits for its pairing. */
class OnboardingRestoreScreenshotTest : ScreenshotTest() {
    private val actions = DevicesActions(restore = {})
    private val restoredCard = DeviceItem("Desk", "AA:BB:CC:DD:06:3D", isLastUsed = true, isAlwaysConnected = true, modelName = "CASIO GBX-H5600")
    private val restored = DevicesUi(devices = listOf(restoredCard), restored = setOf(restoredCard.address))

    @Composable private fun Page(ui: DevicesUi) = DevicesContent(ui, actions)

    private fun first(name: String, dark: Boolean) =
        snap(name, dark, before = { composeRule.onNodeWithTag(RESTORE_FIRST_TAG).performScrollTo() }) { Page(DevicesUi()) }
    private fun after(name: String, dark: Boolean, allowCut: Set<String> = emptySet()) =
        snap(name, dark, allowCut = allowCut, before = { composeRule.onNodeWithTag(RESTORED_NOTE_TAG).performScrollTo() }) { Page(restored) }

    @Test fun firstLight() = first("devices_restore_first", false)
    @Test fun firstDark() = first("devices_restore_first", true)
    @Test @Config(qualifiers = "+nl") fun firstNl() = first("devices_restore_first_nl", false)
    @Test @Config(qualifiers = "+de", fontScale = 1.5f) fun firstGermanLargeText() = first("devices_restore_first_de_font150", false)
    @Test @Config(qualifiers = "+de", fontScale = 1.5f) fun firstGermanLargeTextDark() = first("devices_restore_first_de_font150", true)
    @Test fun restoredDark() = after("devices_restored_waiting", true)
    @Test @Config(qualifiers = "+de", fontScale = 1.5f) fun restoredGermanLargeText() = 
        // The card's "Synced" label is cut at this size, as on any watch's card.
        after("devices_restored_waiting_de_font150", false, allowCut = setOf("SYNCHRONISIERT"))

    // The texts about where passwords are kept.
    @Composable private fun Notes() = androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(16.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp)) {
        listOf(R.string.ntfy_secrets_note, R.string.email_secrets_note, R.string.msg_page_note).forEach {
            io.github.excusemi.pulsesquared.ui.design.InfoNote(androidx.compose.ui.res.stringResource(it))
        }
    }
    @Test fun notesLight() = snap("secrets_notes", false) { Notes() }
    @Test fun notesDark() = snap("secrets_notes", true) { Notes() }
    @Test @Config(qualifiers = "+de", fontScale = 1.5f) fun notesGermanLargeText() = snap("secrets_notes_de_font150", false) { Notes() }

    /** New and empty: the offer is on the screen at once, above Add your watch, and a tap starts the restore. */
    @Test fun aNewInstallSeesTheRestoreAtOnce() {
        var taps = 0
        composeRule.setContent { DevicesContent(DevicesUi(), DevicesActions(restore = { taps++ })) }
        composeRule.onNodeWithText(str(R.string.device_restore_first)).assertIsDisplayed().performClick()
        assertEquals(1, taps)
        composeRule.onNodeWithTag("add").assertIsDisplayed()
        assertTrue(top(RESTORE_FIRST_TAG) < top("add"))
    }

    /** Not empty any more (a removed watch's data is here): the offer waits under the add card. */
    @Test fun withDataHereTheRestoreIsUnderTheAddCard() {
        composeRule.setContent { Page(DevicesUi(removed = listOf(io.github.excusemi.pulsesquared.watch.RemovedWatchData.Entry("gshock-aabbccddee02", "Running watch", "AA:BB:CC:DD:EE:02", null, null)))) }
        assertTrue(top(RESTORE_FIRST_TAG) > top("add"))
    }

    private fun top(tag: String) = composeRule.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y

    @Test fun restoredLight() = after("devices_restored_waiting", false)
    @Test @Config(qualifiers = "+nl") fun restoredNl() = after("devices_restored_waiting_nl", false)

    /** With a linked watch there is no restore row: it is offered before the first watch only. */
    @Test fun notOfferedOnceAWatchIsLinked() {
        composeRule.setContent { Page(DevicesUi(devices = listOf(restoredCard))) }
        assertEquals(0, composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag(RESTORE_FIRST_TAG)).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("add").assertIsDisplayed()
    }
}
