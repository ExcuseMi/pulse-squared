package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import io.github.excusemi.pulsesquared.ui.today.WidgetWindowContent
import io.github.excusemi.pulsesquared.widget.WidgetValue
import io.github.excusemi.pulsesquared.widget.WidgetWindowUi
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Test
import org.robolectric.annotation.Config

/** The home screen widget's small window on small, wide and large-print phones: its X and its arrow to the app are always in sight. */
class WidgetWindowScreenshotTest : ScreenshotTest() {
    private val now = LocalDateTime.of(2026, 3, 10, 12, 0)
    private val night = NightRow("2026-03-10", score = 82, rechargeStatus = 5, rechargeLevel = 40, totalMin = 452, hrv = 48, hrvBaseline = 45, ansCharge = 2.4f, ansFeedback = 4)
    private val day = DayRow("2026-03-10", steps = 6420, hrRest = 54, hrMin = 50, hrMax = 121)
    private val made = WidgetWindowUi(TodayUi(steps = 6420, goal = 8000, hrNow = 71, hrNowAtMs = now.minusHours(3).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        hrRest = 54, hrMin = 50, hrMax = 121, lastNight = night, days = listOf(day), nights = listOf(night)), now)

    @Composable private fun Window(value: WidgetValue, ui: WidgetWindowUi = made) =
        Box(Modifier.fillMaxSize().background(Color(0xFF2A3A44))) { WidgetWindowContent(value, ui, "Pulse Squared") }

    /** On a dimmed black home screen: the window's edge is what sets it apart. */
    @Test fun onABlackHomeScreen() = snap("widgetwindow_recovery_black", true, ::waysOut) { Box(Modifier.fillMaxSize().background(Color(0xFF050505))) { WidgetWindowContent(WidgetValue.RECOVERY, made, "Pulse Squared") } }

    /** Words of the cards themselves that no line of so narrow a phone holds at twice the size: they go on on the next line. */
    private val longWords = setOf("Herzfrequenzvariabilität", "HERZFREQUENZ", "Der Herzfrequenzverlauf erscheint nach der nächsten Synchronisierung")

    private fun waysOut() = listOf("widget-window-close", "widget-window-open").forEach { composeRule.onNodeWithTag(it).assertIsDisplayed() }

    @Test fun recovery() = snapBoth("widgetwindow_recovery", ::waysOut) { Window(WidgetValue.RECOVERY) }
    @Test @Config(qualifiers = "w320dp-h640dp-420dpi") fun narrow() = snapBoth("widgetwindow_recovery_320", ::waysOut) { Window(WidgetValue.RECOVERY) }
    @Test @Config(qualifiers = "de-w412dp-h915dp-420dpi", fontScale = 1.5f) fun germanLargePrint() = snapBoth("widgetwindow_recovery_de_font15", ::waysOut, longWords) { Window(WidgetValue.RECOVERY) }
    @Test fun nothingStored() = snapBoth("widgetwindow_heart_none", ::waysOut) { Window(WidgetValue.HEART, WidgetWindowUi(TodayUi(), now)) }
    @Test @Config(qualifiers = "de-w320dp-h533dp-hdpi", fontScale = 2f) fun smallPhoneLargestFont() = snap("widgetwindow_recovery_de_320_font2", false, ::waysOut, longWords) { Window(WidgetValue.RECOVERY) }
    @Test @Config(qualifiers = "de-w320dp-h533dp-hdpi", fontScale = 2f) fun smallPhoneLargestFontHeart() = snap("widgetwindow_heart_de_320_font2", false, ::waysOut, longWords) { Window(WidgetValue.HEART) }
    @Test @Config(qualifiers = "nl-w740dp-h340dp-land-420dpi", fontScale = 1.3f) fun onItsSide() = snap("widgetwindow_recovery_nl_land", true, ::waysOut) { Window(WidgetValue.RECOVERY) }
}
