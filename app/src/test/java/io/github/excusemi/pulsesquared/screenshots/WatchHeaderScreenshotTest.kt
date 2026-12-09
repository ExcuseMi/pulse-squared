package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.text.TextLayoutResult
import io.github.excusemi.pulsesquared.battery.BatteryLife
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.session.SyncDay
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.device.LINK_STATUS_TAG
import io.github.excusemi.pulsesquared.ui.device.SYNCS_TAG
import io.github.excusemi.pulsesquared.ui.device.WATCH_HEADER_NAME_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The Watch tab's header card on a narrow phone in Dutch with the longest model name: the model never breaks inside its
 * number, and the words beside the drawing take at most three lines, also with larger text. The drawing wears the
 * picked version's colours.
 */
@Config(qualifiers = "nl-w360dp-h740dp-420dpi")
class WatchHeaderScreenshotTest : ScreenshotTest() {
    private val seen = 1_795_780_800_000L
    private val ui = DeviceUi(
        "CASIO GBX-H5600", 100, true, model = "GBX-H5600KI-5",
        batteryNow = BatteryNow("w", 100, seen, BatteryLife.Days(8)),
        syncs = SyncDay("2026-12-05", ok = 65, failed = 16),
        // The picked version's colours, as the Model row shows them.
        look = io.github.excusemi.pulsesquared.catalog.FamilyProfiles.parse(java.io.File("src/main/assets/definitions/watch-families.json").readText())
            .flatMap { it.variants }.single { it.code == "GBX-H5600KI-5" }.colors,
    )

    private fun lines(tag: String): Int? = runCatching {
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.onNode(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        layouts.single().lineCount
    }.getOrNull()

    private fun check() {
        assertEquals(1, lines(WATCH_HEADER_NAME_TAG))
        val name = composeRule.onNode(hasTestTag(WATCH_HEADER_NAME_TAG)).fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.Text].single().text
        assertTrue(name, name.startsWith("GBX-H5600"))
        val status = lines(LINK_STATUS_TAG)!!
        // The syncs beside the connection share its line.
        val syncs = lines(SYNCS_TAG)!!
        val beside = composeRule.onNode(hasTestTag(SYNCS_TAG), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top <
            composeRule.onNode(hasTestTag(LINK_STATUS_TAG), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom
        val total = 1 + status + if (beside) 0 else syncs
        assertTrue("$total lines", total <= 3)
    }

    @Test fun narrowDutch() = snap("watch_header_nl_360", false, before = ::check) { DeviceContent(ui, DeviceLinks()) }
    @Test fun narrowDutchDark() = snap("watch_header_nl_360", true, before = ::check) { DeviceContent(ui, DeviceLinks()) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi", fontScale = 1.15f) fun narrowDutchLargeText() =
        snap("watch_header_nl_360_font115", false, before = ::check) { DeviceContent(ui, DeviceLinks()) }
    @Test @Config(qualifiers = "w360dp-h740dp-420dpi", fontScale = 1.15f) fun narrowEnglishLargeText() =
        snap("watch_header_en_360_font115", false, before = ::check) { DeviceContent(ui, DeviceLinks()) }
}
