package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.battery.BatteryScale
import io.github.excusemi.pulsesquared.ui.settings.HomeWidgetChoiceContent
import io.github.excusemi.pulsesquared.ui.settings.HomeWidgetContent
import io.github.excusemi.pulsesquared.ui.settings.HomeWidgetUi
import io.github.excusemi.pulsesquared.ui.settings.PlacedUi
import io.github.excusemi.pulsesquared.ui.settings.WidgetChoiceUi
import io.github.excusemi.pulsesquared.watch.WatchNames
import io.github.excusemi.pulsesquared.widget.HomeWidget
import io.github.excusemi.pulsesquared.widget.HomeWidgetValues
import io.github.excusemi.pulsesquared.widget.WidgetBattery
import io.github.excusemi.pulsesquared.widget.WidgetContent
import io.github.excusemi.pulsesquared.widget.WidgetHeart
import io.github.excusemi.pulsesquared.widget.WidgetStrain
import io.github.excusemi.pulsesquared.widget.WidgetValue
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** App settings > Home screen widget: with two placed widgets and two watches, and with none; and the page of one placed widget. */
class HomeWidgetPageScreenshotTest : ScreenshotTest() {
    private val black = WatchNames.Paired("gshock-a", "AA:BB:CC:00:00:01", "GBX-H5600")
    private val blue = WatchNames.Paired("gshock-b", "AA:BB:CC:00:00:02", "Blue")
    private val asked = listOf(WidgetValue.RECOVERY, WidgetValue.STRAIN, WidgetValue.SCORE, null)
    private val mixed = listOf(WidgetValue.STEPS, WidgetValue.READINESS, WidgetValue.RESTING, WidgetValue.HRV)
    private val none = HomeWidgetUi(canPin = true, watches = listOf(black, blue))
    private fun two(narrow: String, square: String) = HomeWidgetUi(canPin = true, placed = listOf(PlacedUi(4, narrow, asked), PlacedUi(6, square)), watches = listOf(black, blue), chosen = blue.id)
    private val english = two("Narrow widget", "Square widget")
    private val made = WidgetContent(WidgetBattery(BatteryScale.percent(4), true), ring = 11, recovery = 5, sleepMin = 452, heart = WidgetHeart(71, LocalTime.of(17, 4)), steps = 12420,
        score = 82, strain = WidgetStrain(42), readiness = 74, hrv = 48, resting = 54, link = true)
    private val narrow = WidgetChoiceUi("Narrow widget", HomeWidget.Placed(4, 78, 224), asked, made)
    private val square = WidgetChoiceUi("Square widget", HomeWidget.Placed(6, 172, 224), asked, made)

    @Test @Config(qualifiers = "w412dp-h1400dp-420dpi") fun twoPlacedLightAndDark() = snapBoth("homewidget_two") { HomeWidgetContent(english) }
    @Test @Config(qualifiers = "w412dp-h1000dp-420dpi") fun nonePlaced() = snapBoth("homewidget_none") { HomeWidgetContent(none) }
    @Test @Config(qualifiers = "de-w360dp-h1700dp-420dpi") fun twoPlacedGerman() = snapBoth("homewidget_two_de_360") { HomeWidgetContent(two("Schmales Widget", "Quadratisches Widget")) }
    @Test @Config(qualifiers = "de-w360dp-h2500dp-420dpi", fontScale = 1.5f) fun largeFontGerman() = snap("homewidget_two_de_360_font15", false) { HomeWidgetContent(two("Schmales Widget", "Quadratisches Widget")) }
    @Test @Config(qualifiers = "w412dp-h1000dp-420dpi") fun theNarrowOnesChoice() = snapBoth("homewidget_choice_narrow") { HomeWidgetChoiceContent(narrow) }
    @Test @Config(qualifiers = "w412dp-h1000dp-420dpi") fun theSquareOnesChoice() = snapBoth("homewidget_choice_square") { HomeWidgetChoiceContent(square) }
    @Test @Config(qualifiers = "w412dp-h1000dp-420dpi") fun theStandard() = snap("homewidget_choice_standard", false) { HomeWidgetChoiceContent(narrow.copy(spots = HomeWidgetValues.DEFAULT)) }
    @Test @Config(qualifiers = "nl-w360dp-h1200dp-420dpi") fun mixedDutch() = snapBoth("homewidget_choice_mixed_nl_360") {
        HomeWidgetChoiceContent(square.copy(name = "Vierkante widget", spots = mixed, values = made.copy(readiness = null), readinessOn = false))
    }
    @Test @Config(qualifiers = "de-w360dp-h1700dp-420dpi", fontScale = 1.5f) fun mixedGermanLargeFont() = snap("homewidget_choice_mixed_de_360_font15", false) {
        HomeWidgetChoiceContent(narrow.copy(name = "Schmales Widget 2", spots = mixed, values = made.copy(recovery = 3)))
    }
    @Test @Config(qualifiers = "w412dp-h1200dp-420dpi") fun whatASpotCanShow() = snapBoth("homewidget_pick", before = {
        composeRule.onNodeWithTag("setting:Spot 2").performClick()
        composeRule.waitForIdle()
    }) { HomeWidgetChoiceContent(narrow) }

    /** A pick swaps, the way back is only there when there is something to undo. */
    @Test fun theSpots() {
        var spots by mutableStateOf(HomeWidgetValues.DEFAULT)
        composeRule.setContent { ThemedFrame(false) { HomeWidgetChoiceContent(narrow.copy(spots = spots), onSpots = { spots = it }) } }
        val nothing = WidgetValue.entries.size
        fun open(spot: Int) = composeRule.onNodeWithTag("setting:Spot $spot").performScrollTo().performClick()
        fun pick(spot: Int, option: Int) {
            open(spot)
            composeRule.onNodeWithTag("picker-pick:$option").performScrollTo().performClick()
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithTag("homewidget-reset").assertDoesNotExist()
        pick(1, WidgetValue.STEPS.ordinal)
        assertEquals(listOf(WidgetValue.STEPS, WidgetValue.SLEEP, WidgetValue.HEART, WidgetValue.RECOVERY), spots)
        for (spot in 2..4) pick(spot, nothing)
        assertEquals(listOf(WidgetValue.STEPS, null, null, null), spots)
        open(1)
        composeRule.onNodeWithTag("picker-pick:$nothing").assertDoesNotExist()
        composeRule.onNodeWithTag("picker-pick:${WidgetValue.STRAIN.ordinal}").performScrollTo().performClick()
        assertEquals(listOf(WidgetValue.STRAIN, null, null, null), spots)
        composeRule.onNodeWithTag("homewidget-reset").performScrollTo().performClick()
        assertEquals(HomeWidgetValues.DEFAULT, spots)
    }

    /** No choice of what a tap opens: one line says it. */
    @Test fun whatATapDoesIsSaid() {
        composeRule.setContent { ThemedFrame(false) { HomeWidgetChoiceContent(narrow) } }
        composeRule.onNodeWithTag("setting:Tapping a value opens").assertDoesNotExist()
        composeRule.onNodeWithText("Tapping a value shows it in a small window, the rest opens Today.").assertExists()
    }

    @Test fun aPickIsGivenOn() {
        val picked = mutableListOf<String?>()
        val added = mutableListOf<Boolean>()
        val opened = mutableListOf<Int>()
        composeRule.setContent { ThemedFrame(false) { HomeWidgetContent(english, onWatch = { picked += it }, onAdd = { added += it }, onOpen = { opened += it }) } }
        composeRule.onNodeWithTag("homewidget-placed:6").performClick()
        assertEquals(listOf(6), opened)
        composeRule.onNode(isSelectable() and hasAnyAncestor(hasTestTag("homewidget-watch:gshock-b")), useUnmergedTree = true).assertIsSelected()
        composeRule.onNodeWithTag("homewidget-watch:open").performScrollTo().performClick()
        composeRule.onNodeWithTag("homewidget-watch:gshock-a").performScrollTo().performClick()
        assertEquals(listOf(null, black.id), picked)
        composeRule.onNodeWithTag("homewidget-add:square").performScrollTo().performClick()
        assertEquals(listOf(true), added)
    }

    /** Nothing placed: only how to add one, and the buttons that do. */
    @Test fun withoutAPlacedOneThereIsNothingToChoose() {
        composeRule.setContent { ThemedFrame(false) { HomeWidgetContent(none, onWatchWidgets = null) } }
        composeRule.onNodeWithTag("homewidget-watch:open").assertDoesNotExist()
        composeRule.onNodeWithText("What it shows", ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithTag("homewidget-add:narrow").assertExists()
    }
}
