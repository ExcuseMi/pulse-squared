package io.github.excusemi.pulsesquared.screenshots

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.history.HrDayRange
import io.github.excusemi.pulsesquared.history.SleepVsUsual
import io.github.excusemi.pulsesquared.insights.InsightsDb
import io.github.excusemi.pulsesquared.insights.InsightsSettings
import io.github.excusemi.pulsesquared.ui.today.DayTimelineModel
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import io.github.excusemi.pulsesquared.ui.today.WidgetWindowContent
import io.github.excusemi.pulsesquared.widget.MadeUpDays
import io.github.excusemi.pulsesquared.widget.WidgetValue
import io.github.excusemi.pulsesquared.widget.WidgetWindowUi
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.model.HeartRateSlot
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.robolectric.annotation.Config

/** The home screen widget's small window on small, wide and large-print phones: its X and its arrow to the app are always in sight. */
class WidgetWindowScreenshotTest : ScreenshotTest() {
    private val now = MadeUpDays.now
    private val slots = MadeUpDays.slots(0).map { HeartRateSlot(now.toLocalDate().atStartOfDay().plusMinutes(it.minute.toLong()), it.bpm, it.reliability) }
    private val ranges = (0..6).associate { i -> now.toLocalDate().minusDays(i.toLong()).toString().let { it to HrDayRange(it, 48 + i % 3, 131 - i * 4, 72.0) } }
    private val made = WidgetWindowUi(TodayUi(steps = 6420, goal = 8000, distanceKm = 4.7f, kcal = 1840, activeMin = 52, hrNow = 71, hrNowAtMs = now.minusMinutes(4).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        hrRest = 54, hrMin = 48, hrMax = 131, slots = slots, lastNight = MadeUpDays.nights[0], lastNightVsUsual = SleepVsUsual.of(MadeUpDays.nights, MadeUpDays.nights[0]), days = MadeUpDays.days, nights = MadeUpDays.nights,
        hours = MadeUpDays.hours, hrRanges = ranges, dayline = DayTimelineModel.of(now.toLocalDate(), now, emptyList(), null, MadeUpDays.hours, slots, MadeUpDays.nights)), now, MadeUpDays.readiness)

    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val readinessBefore = InsightsSettings(app).readiness

    /** The readiness of last night itself comes from its store. */
    @Before fun readiness() {
        InsightsSettings(app).readiness = true
        runBlocking(Dispatchers.IO) { InsightsDb.get(app).dao().putReadiness(MadeUpDays.readiness[0]) }
    }
    @After fun end() {
        InsightsSettings(app).readiness = readinessBefore
        runBlocking(Dispatchers.IO) { InsightsDb.get(app).dao().deleteReadiness(MadeUpDays.readiness[0].date) }
    }

    @Composable private fun Window(value: WidgetValue, ui: WidgetWindowUi = made, home: Color = Color(0xFF2A3A44)) = Box(Modifier.fillMaxSize().background(home)) {
        WidgetWindowContent(listOf(value), { ui }, nightHeart = { MadeUpDays.slots(1) + MadeUpDays.slots(0) })
    }

    /** What is read after the first look is there, and the window at its top or scrolled to its end. */
    private fun ready(value: WidgetValue, end: Boolean = false): () -> Unit = {
        if (value == WidgetValue.READINESS) composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("widget-window-readiness-parts").fetchSemanticsNodes().isNotEmpty() }
        if (end) composeRule.onNodeWithTag("widget-window-scroll").performTouchInput { repeat(6) { swipeUp() } }
        composeRule.waitForIdle()
        waysOut()
    }

    /** [value] from its top and, where it is longer than the window, its end. */
    private fun long(name: String, value: WidgetValue, dark: Boolean) = snap(name, dark, ready(value), longWords) { Window(value) }
    private fun longEnd(name: String, value: WidgetValue, dark: Boolean) = snap(name + "_end", dark, ready(value, end = true), longWords) { Window(value) }

    @Test fun recoveryEnd() = longEnd("widgetwindow_recovery", WidgetValue.RECOVERY, true)
    @Test fun sleep() = snapBoth("widgetwindow_sleep", ready(WidgetValue.SLEEP)) { Window(WidgetValue.SLEEP) }
    @Test fun score() = long("widgetwindow_score", WidgetValue.SCORE, true)
    @Test fun hrv() = long("widgetwindow_hrv", WidgetValue.HRV, true)
    @Test fun readinessWindow() = long("widgetwindow_readiness", WidgetValue.READINESS, true)
    @Test fun heart() = long("widgetwindow_heart", WidgetValue.HEART, true)
    @Test fun resting() = long("widgetwindow_resting", WidgetValue.RESTING, true)
    @Test fun steps() = snapBoth("widgetwindow_steps", ready(WidgetValue.STEPS)) { Window(WidgetValue.STEPS) }
    @Test fun stepsEnd() = longEnd("widgetwindow_steps", WidgetValue.STEPS, true)
    @Test fun strain() = long("widgetwindow_strain", WidgetValue.STRAIN, true)
    @Test fun sleepOnBlack() = snap("widgetwindow_sleep_black", true, ready(WidgetValue.SLEEP)) { Window(WidgetValue.SLEEP, home = Color(0xFF050505)) }
    @Test fun stepsOnBlack() = snap("widgetwindow_steps_black", true, ready(WidgetValue.STEPS)) { Window(WidgetValue.STEPS, home = Color(0xFF050505)) }

    @Test @Config(qualifiers = SMALL, fontScale = 2f) fun smallRecoveryEnd() = longEnd("widgetwindow_recovery_de_320_font2", WidgetValue.RECOVERY, false)
    @Test @Config(qualifiers = SMALL, fontScale = 2f) fun smallSleep() = long("widgetwindow_sleep_de_320_font2", WidgetValue.SLEEP, true)
    @Test @Config(qualifiers = SMALL, fontScale = 2f) fun smallSleepEnd() = longEnd("widgetwindow_sleep_de_320_font2", WidgetValue.SLEEP, true)
    @Test @Config(qualifiers = SMALL, fontScale = 2f) fun smallSteps() = long("widgetwindow_steps_de_320_font2", WidgetValue.STEPS, true)
    @Test @Config(qualifiers = SMALL, fontScale = 2f) fun smallStepsEnd() = longEnd("widgetwindow_steps_de_320_font2", WidgetValue.STEPS, true)

    /** The whole of the largest print, in a window as tall as it needs. */
    @Test @Config(qualifiers = "de-w320dp-h2600dp-hdpi", fontScale = 2f) fun tallRecovery() = long("widgetwindow_tall_recovery", WidgetValue.RECOVERY, true)
    @Test @Config(qualifiers = "de-w320dp-h2600dp-hdpi", fontScale = 2f) fun tallSleep() = long("widgetwindow_tall_sleep", WidgetValue.SLEEP, true)
    @Test @Config(qualifiers = "de-w320dp-h2600dp-hdpi", fontScale = 2f) fun tallScore() = long("widgetwindow_tall_score", WidgetValue.SCORE, true)
    @Test @Config(qualifiers = "de-w320dp-h2600dp-hdpi", fontScale = 2f) fun tallReadiness() = long("widgetwindow_tall_readiness", WidgetValue.READINESS, true)
    @Test @Config(qualifiers = "de-w320dp-h2600dp-hdpi", fontScale = 2f) fun tallHeart() = long("widgetwindow_tall_heart", WidgetValue.HEART, true)
    @Test @Config(qualifiers = "de-w320dp-h2600dp-hdpi", fontScale = 2f) fun tallSteps() = long("widgetwindow_tall_steps", WidgetValue.STEPS, true)
    @Test @Config(qualifiers = "de-w320dp-h2600dp-hdpi", fontScale = 2f) fun tallStrain() = long("widgetwindow_tall_strain", WidgetValue.STRAIN, true)

    /** On a dimmed black home screen: the window's edge is what sets it apart. */
    @Test fun onABlackHomeScreen() = snap("widgetwindow_recovery_black", true, ::waysOut) { Box(Modifier.fillMaxSize().background(Color(0xFF050505))) { WidgetWindowContent(listOf(WidgetValue.RECOVERY), { made }) } }

    /** Words of the cards themselves that no line of so narrow a phone holds at twice the size: they go on on the next line. */
    private val longWords = setOf("Herzfrequenzvariabilität", "HERZFREQUENZ", "Der Herzfrequenzverlauf erscheint nach der nächsten Synchronisierung")

    private fun waysOut() = listOf("widget-window-close", "widget-window-open").forEach { composeRule.onNodeWithTag(it).assertIsDisplayed() }

    @Test fun recovery() = snapBoth("widgetwindow_recovery", ::waysOut) { Window(WidgetValue.RECOVERY) }
    @Test @Config(qualifiers = "w320dp-h640dp-420dpi") fun narrow() = snapBoth("widgetwindow_recovery_320", ::waysOut) { Window(WidgetValue.RECOVERY) }
    @Test @Config(qualifiers = "de-w412dp-h915dp-420dpi", fontScale = 1.5f) fun germanLargePrint() = snapBoth("widgetwindow_recovery_de_font15", ::waysOut, longWords) { Window(WidgetValue.RECOVERY) }
    @Test fun nothingStored() = snapBoth("widgetwindow_heart_none", ::waysOut) { Window(WidgetValue.HEART, WidgetWindowUi(TodayUi(), now)) }
    @Test @Config(qualifiers = SMALL, fontScale = 2f) fun smallPhoneLargestFont() = snap("widgetwindow_recovery_de_320_font2", false, ::waysOut, longWords) { Window(WidgetValue.RECOVERY) }
    @Test @Config(qualifiers = SMALL, fontScale = 2f) fun smallPhoneLargestFontHeart() = snap("widgetwindow_heart_de_320_font2", false, ::waysOut, longWords) { Window(WidgetValue.HEART) }
    @Test @Config(qualifiers = "nl-w740dp-h340dp-land-420dpi", fontScale = 1.3f) fun onItsSide() = snap("widgetwindow_recovery_nl_land", true, ::waysOut) { Window(WidgetValue.RECOVERY) }

    /** One of several: their signs under it, the chosen one marked. */
    @Composable private fun Several(at: WidgetValue, watch: String? = null, values: List<WidgetValue> = several) = Box(Modifier.fillMaxSize().background(Color(0xFF2A3A44))) {
        WidgetWindowContent(values, { made }, start = at, watch = watch, nightHeart = { MadeUpDays.slots(1) + MadeUpDays.slots(0) })
    }
    private val several = listOf(WidgetValue.RECOVERY, WidgetValue.SLEEP, WidgetValue.HEART, WidgetValue.STEPS)
    private fun signs() { waysOut(); composeRule.onNodeWithTag("widget-window-signs").assertIsDisplayed() }

    @Test fun severalSteps() = snapBoth("widgetwindow_several_steps", ::signs) { Several(WidgetValue.STEPS) }
    @Test fun severalTwo() = snapBoth("widgetwindow_several_two", ::signs) { Several(WidgetValue.RESTING, values = listOf(WidgetValue.STRAIN, WidgetValue.RESTING)) }
    /** A short one after a long one: the window is as tall as it needs. */
    @Test fun severalShortAfterLong() = snap("widgetwindow_several_short_after_long", true, {
        composeRule.onNodeWithTag("widget-window-sign:resting_heart_rate").performClick()
        composeRule.waitForIdle()
        signs()
    }) { Several(WidgetValue.STEPS, values = listOf(WidgetValue.RESTING, WidgetValue.STEPS)) }
    /** Halfway from one to the next. */
    @Test fun severalHalfway() = snap("widgetwindow_several_halfway", true, {
        composeRule.onNodeWithTag("widget-window-title").assertIsDisplayed()
        composeRule.onNodeWithTag("widget-window-pager").performTouchInput { down(Offset(width * 0.8f, height - 20f)); repeat(8) { moveBy(Offset(-width * 0.06f, 0f)) } }
    }) { Several(WidgetValue.RECOVERY) }
    @Test @Config(qualifiers = "nl-w412dp-h915dp-420dpi") fun severalDutch() = snap("widgetwindow_several_recovery_nl", true, ::signs) { Several(WidgetValue.RECOVERY, "GBX-H5600 zwart") }
    @Test @Config(qualifiers = SMALL, fontScale = 2f) fun severalSmall() = snap("widgetwindow_several_hrv_de_320_font2", false, ::signs, longWords + "HERZFREQUENZVARIABILITÄT PRO NACHT") {
        Several(WidgetValue.HRV, "GBX-H5600-2", listOf(WidgetValue.SLEEP, WidgetValue.HRV, WidgetValue.HEART, WidgetValue.STEPS))
    }
    @Test @Config(qualifiers = "nl-w740dp-h340dp-land-420dpi", fontScale = 1.3f) fun severalOnItsSide() = snap("widgetwindow_several_nl_land", true, ::signs) { Several(WidgetValue.SLEEP) }

    private companion object { const val SMALL = "de-w320dp-h533dp-hdpi" }
}
