package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.filterToOne
import io.github.excusemi.pulsesquared.MainTopActions
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.session.SyncDay
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.ui.design.LocalHostedBack
import io.github.excusemi.pulsesquared.ui.design.LocalTopStatus
import io.github.excusemi.pulsesquared.ui.device.BATTERY_TAG
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.device.LINK_STATUS_TAG
import io.github.excusemi.pulsesquared.ui.device.WATCH_HEADER_NAME_TAG
import io.github.excusemi.pulsesquared.ui.devices.WatchChip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * The Watch tab of an H5600 with its bars, English and Dutch: the top bar's battery glyph on one row with the
 * connection dot and word, and the card's glyph at the end of the model row, centred on it, with no caption.
 */
@Config(qualifiers = "w412dp-h915dp-420dpi")
class WatchTopBarCardScreenshotTest : ScreenshotTest() {
    private val battery = BatteryNow("w", 100, 0, steps = true)
    private val ui = DeviceUi("CASIO GBX-H5600", 100, true, model = "GBX-H5600KI-5", batteryNow = battery, syncs = SyncDay("2026-12-05", ok = 52, failed = 0))

    @Composable private fun Tab() =
        CompositionLocalProvider(LocalHostedBack provides true, LocalTopStatus provides { WatchChip(WatchStatus.WAITING, onClick = {}, battery = battery) }) {
            DeviceContent(ui, DeviceLinks(), actions = { MainTopActions {} })
        }

    private fun bounds(tag: String) = composeRule.onNode(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun check() {
        // The chip: glyph and status word on one row, their centres level.
        val glyph = bounds("watch_battery")
        val word = bounds("watch_status_text")
        assertTrue("glyph before the word", glyph.right <= word.left)
        assertTrue("chip glyph centred on the word", abs(glyph.center.y - word.center.y) <= 2f)
        // The card: the glyph centred on the model name, at its end, no caption under it.
        val name = bounds(WATCH_HEADER_NAME_TAG)
        val card = bounds(BATTERY_TAG)
        assertTrue("card glyph centred on the name", abs(name.center.y - card.center.y) <= 2f)
        assertTrue("card glyph after the name", card.left >= name.right - 1f)
        assertTrue("status under the name", bounds(LINK_STATUS_TAG).top >= name.bottom - 1f)
        val caption = str(io.github.excusemi.pulsesquared.R.string.today_battery).lowercase()
        assertEquals(0, composeRule.onAllNodes(hasText(caption, ignoreCase = true), useUnmergedTree = true).fetchSemanticsNodes().size)
        // A screen reader still gets the level of the card's glyph.
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        val spoken = str(io.github.excusemi.pulsesquared.R.string.battery_watch_line, io.github.excusemi.pulsesquared.battery.BatteryScale.text(res, 100, true))
        composeRule.onNode(hasTestTag(BATTERY_TAG), useUnmergedTree = true).onChildren().filterToOne(androidx.compose.ui.test.hasContentDescription(spoken)).assertExists()
    }

    @Test fun english() = snap("watch_topbar_card_en", false, before = ::check) { Tab() }
    @Test @Config(qualifiers = "nl-w412dp-h915dp-420dpi") fun dutch() = snap("watch_topbar_card_nl", false, before = ::check) { Tab() }
    @Test @Config(qualifiers = "nl-w412dp-h915dp-420dpi") fun dutchDark() = snap("watch_topbar_card_nl", true, before = ::check) { Tab() }
}
