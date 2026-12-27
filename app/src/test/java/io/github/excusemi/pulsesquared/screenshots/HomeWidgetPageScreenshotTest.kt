package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.ui.settings.HomeWidgetContent
import io.github.excusemi.pulsesquared.ui.settings.HomeWidgetUi
import io.github.excusemi.pulsesquared.watch.WatchNames
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** App settings > Home screen widget: with two watches and a launcher that takes a widget, and with neither. */
class HomeWidgetPageScreenshotTest : ScreenshotTest() {
    private val black = WatchNames.Paired("gshock-a", "AA:BB:CC:00:00:01", "GBX-H5600")
    private val blue = WatchNames.Paired("gshock-b", "AA:BB:CC:00:00:02", "Blue")
    private val two = HomeWidgetUi(canPin = true, watches = listOf(black, blue), chosen = blue.id)
    private val one = HomeWidgetUi(watches = listOf(black))

    @Test @Config(qualifiers = "w412dp-h1100dp-420dpi") fun twoWatchesLightAndDark() = snapBoth("homewidget_two") { HomeWidgetContent(two) }
    @Test fun oneWatchLight() = snap("homewidget_one", false) { HomeWidgetContent(one, onWatchWidgets = null) }
    @Test @Config(qualifiers = "de-w360dp-h1300dp-420dpi") fun twoWatchesGerman() = snapBoth("homewidget_two_de_360") { HomeWidgetContent(two) }
    @Test @Config(qualifiers = "w360dp-h1700dp-420dpi", fontScale = 1.5f) fun largeFont() = snap("homewidget_two_360_font15", false) { HomeWidgetContent(two) }
    @Test @Config(qualifiers = "de-w360dp-h1900dp-420dpi", fontScale = 1.5f) fun largeFontGerman() = snap("homewidget_two_de_360_font15", false) { HomeWidgetContent(two) }

    @Test fun aPickIsGivenOn() {
        val picked = mutableListOf<String?>()
        val added = mutableListOf<Boolean>()
        composeRule.setContent { ThemedFrame(false) { HomeWidgetContent(two, onWatch = { picked += it }, onAdd = { added += it }) } }
        composeRule.onNode(isSelectable() and hasAnyAncestor(hasTestTag("homewidget-watch:gshock-b")), useUnmergedTree = true).assertIsSelected()
        composeRule.onNodeWithTag("homewidget-watch:open").performClick()
        composeRule.onNodeWithTag("homewidget-watch:gshock-a").performClick()
        assertEquals(listOf(null, black.id), picked)
        composeRule.onNodeWithTag("homewidget-add:square").performScrollTo().performClick()
        assertEquals(listOf(true), added)
    }
}
