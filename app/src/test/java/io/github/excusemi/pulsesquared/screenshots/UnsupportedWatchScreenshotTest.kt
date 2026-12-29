package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.devices.DeviceItem
import io.github.excusemi.pulsesquared.ui.devices.DeviceOptions
import io.github.excusemi.pulsesquared.ui.devices.DevicesActions
import io.github.excusemi.pulsesquared.ui.devices.DevicesContent
import io.github.excusemi.pulsesquared.ui.devices.DevicesUi
import io.github.excusemi.pulsesquared.ui.devices.ALREADY_TAG
import io.github.excusemi.pulsesquared.ui.devices.REFUSED_TAG
import io.github.excusemi.pulsesquared.ui.devices.UNSUPPORTED_TAG
import io.github.excusemi.pulsesquared.ui.devices.WatchSummary
import io.github.excusemi.pulsesquared.ui.settings.WatchesGroup
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Only the H5600 family (DW-H5600, GBX-H5600, GM-H5600; the DW-GH5600 waits for a test on a real watch): a paired watch of another model on the Watches
 * page ("Not supported", the line, a tap opens its options with only Rename and Remove), the line after a refused pairing, and About > Watches.
 */
class UnsupportedWatchScreenshotTest : ScreenshotTest() {
    private val now = 1_795_551_600_000L
    private val gbx = DeviceItem("GBX-H5600", "AA:BB:CC:DD:EE:01", isLastUsed = true, isAlwaysConnected = true, keepConnected = true, modelName = "CASIO GBX-H5600")
    private val gmw = DeviceItem("GMW-B5000", "AA:BB:CC:DD:EE:09", isLastUsed = false, modelName = "CASIO GMW-B5000", supported = false)
    private val ui = DevicesUi(devices = listOf(gbx, gmw), summaries = mapOf(gbx.address to WatchSummary(battery = 83, lastSyncMs = now - 4 * 60_000, stepsToday = 6420)), nowMs = now)
    private val onlyOther = DevicesUi(devices = listOf(gmw), nowMs = now)
    private val refused = DevicesUi(devices = listOf(gbx), nowMs = now, refused = "DW-B5600")

    private fun page(name: String, dark: Boolean, u: DevicesUi = ui) = snap(name, dark) { DevicesContent(u, DevicesActions()) }
    private fun refusal(name: String, dark: Boolean) =
        snap(name, dark, before = { composeRule.onNodeWithTag(REFUSED_TAG).performScrollTo() }) { DevicesContent(refused, DevicesActions()) }

    @Test fun pageLight() = page("devices_unsupported", false)
    @Test fun pageDark() = page("devices_unsupported", true)
    // Narrow: the GBX card without today's steps (its unit does not fit beside the other two at 360 in Dutch, as before).
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun pageNl360() =
        page("devices_unsupported_nl_360", false, ui.copy(summaries = mapOf(gbx.address to WatchSummary(battery = 83, lastSyncMs = now - 4 * 60_000))))
    @Test fun onlyOtherLight() = page("devices_unsupported_only", false, onlyOther)
    /** "Add a watch" with a watch the app has already: said, not nothing. */
    @Test fun alreadyInTheApp() = snap("devices_pairing_already", false, before = { composeRule.onNodeWithTag(ALREADY_TAG).performScrollTo() }) {
        DevicesContent(DevicesUi(devices = listOf(gbx), nowMs = now, already = "GBX-H5600-1"), DevicesActions())
    }

    @Test fun refusedLight() = refusal("devices_pairing_refused", false)
    @Test fun refusedDark() = refusal("devices_pairing_refused", true)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun refusedNl360() = refusal("devices_pairing_refused_nl_360", false)
    @Test fun optionsLightAndDark() = snapBoth("devices_unsupported_options") { DeviceOptions(gmw, {}, {}, {}) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun optionsNl360() = snap("devices_unsupported_options_nl_360", false) { DeviceOptions(gmw, {}, {}, {}) }
    @Test fun about() = snapBoth("about_watches") { WatchesGroup() }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun aboutNl360() = snap("about_watches_nl_360", false) { WatchesGroup() }

    /** The unsupported card says so and opens its options, never its screens; the supported card opens. */
    @Test fun anUnsupportedCardOpensItsOptions() {
        val opened = mutableListOf<String>()
        val options = mutableListOf<String>()
        composeRule.setContent { DevicesContent(ui, DevicesActions(open = { opened += it.address }, options = { options += it.address })) }
        composeRule.onNodeWithText(str(R.string.device_not_supported)).assertExists()
        composeRule.onNodeWithText(str(R.string.watches_only)).assertExists()
        composeRule.onNodeWithTag(UNSUPPORTED_TAG).performClick()
        assertEquals(emptyList<String>(), opened)
        assertEquals(listOf(gmw.address), options)
        composeRule.onNodeWithText(gbx.name).performClick()
        assertEquals(listOf(gbx.address), opened)
    }

    @Test fun aRefusedPairingShowsTheLine() {
        composeRule.setContent { DevicesContent(refused, DevicesActions()) }
        composeRule.onNodeWithTag(REFUSED_TAG).assertExists()
    }

    @Test fun noRefusalLineWithoutARefusedPairing() {
        composeRule.setContent { DevicesContent(ui, DevicesActions()) }
        composeRule.onNodeWithTag(REFUSED_TAG).assertDoesNotExist()
    }

    /** Another model's options: Rename and Remove only (no Keep connected, no plugins). */
    @Test fun unsupportedOptionsHaveRenameAndRemoveOnly() {
        composeRule.setContent { DeviceOptions(gmw, {}, {}, {}, plugins = { androidx.compose.material3.Text("plugins-here") }) }
        composeRule.onNodeWithText(str(R.string.device_rename)).assertExists()
        composeRule.onNodeWithText(str(R.string.device_remove_watch)).assertExists()
        composeRule.onNodeWithText(str(R.string.device_keep_connected)).assertDoesNotExist()
        composeRule.onNodeWithText("plugins-here").assertDoesNotExist()
    }
}
