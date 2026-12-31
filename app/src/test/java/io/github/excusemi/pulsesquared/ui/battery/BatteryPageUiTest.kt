package io.github.excusemi.pulsesquared.ui.battery

import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.battery.BatteryEstimate
import io.github.excusemi.pulsesquared.battery.BatteryHistoryStore
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.battery.BatteryReading
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.device.BATTERY_TAG
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.settings.SettingsContent
import io.github.excusemi.pulsesquared.ui.settings.SettingsUi
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import java.io.File
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Battery page's states, its one switch, and the ways to it (the Device card's battery, App settings). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class BatteryPageUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val day = BatteryHistoryStore.DAY_MS
    // 2026-11-27 12:00 UTC.
    private val now = 1_795_780_800_000L
    private fun r(daysAgo: Double, p: Int) = BatteryReading(now - (daysAgo * day).toLong(), p)
    private fun ui(rs: List<BatteryReading>, notify: Boolean = true) =
        BatteryPageUi(rs.lastOrNull()?.let { BatteryNow("w", it.percent, it.atMs, BatteryEstimate.life(rs, now)) }, rs, now, notify)

    private val steps = listOf(r(13.5, 83), r(12.0, 67), r(9.0, 50), r(7.5, 100), r(6.0, 83), r(3.0, 67), r(0.2, 67))

    private fun page(ui: BatteryPageUi, onNotify: (Boolean) -> Unit = {}) =
        rule.setContent { PulseSquaredTheme { BatteryContent(ui, onNotify = onNotify, zone = ZoneOffset.UTC, work = kotlinx.coroutines.Dispatchers.Unconfined) } }

    @Test fun aDrainShowsTheLevelTheChartTheDateItIsEmptyAndTheBasis() {
        page(ui(steps))
        rule.onNodeWithTag("battery-level").assertTextEquals("67%")
        rule.onNodeWithTag("battery-life").assertTextEquals("about 12 days left")
        rule.onNodeWithTag(BATTERY_CHART_TAG).assertExists()
        rule.onNodeWithTag(BATTERY_EMPTY_TAG).assertDoesNotExist()
        rule.onNodeWithText("empty around Wed, Dec 9").assertExists()
        rule.onNodeWithTag(BATTERY_BASIS_TAG).assertTextEquals("Based on the last 14 days, without the days it was charging")
    }

    @Test fun chargingShowsTheChartWithoutADateOrABasis() {
        page(ui(listOf(r(9.0, 67), r(6.0, 50), r(3.0, 33), r(0.1, 67))))
        rule.onNodeWithTag("battery-life").assertTextEquals("charging")
        rule.onNodeWithTag(BATTERY_CHART_TAG).assertExists()
        rule.onNodeWithTag(BATTERY_PROJECTION_TAG).assertDoesNotExist()
        rule.onNodeWithTag(BATTERY_BASIS_TAG).assertDoesNotExist()
    }

    @Test fun tooFewReadingsSayTheChartFillsAsTheWatchSyncs() {
        page(ui(listOf(r(0.1, 83))))
        rule.onNodeWithTag("battery-level").assertTextEquals("83%")
        rule.onNodeWithText("Not enough readings yet. The chart fills as the watch syncs.").assertExists()
        rule.onNodeWithTag(BATTERY_CHART_TAG).assertDoesNotExist()
        rule.onNodeWithTag(BATTERY_PROJECTION_TAG).assertDoesNotExist()
    }

    @Test fun aWatchNeverReadHasNoLevelAndNoChart() {
        page(ui(emptyList()))
        rule.onNodeWithTag("battery-level").assertTextEquals("--")
        rule.onNodeWithTag("battery-life").assertDoesNotExist()
        rule.onNodeWithTag(BATTERY_EMPTY_TAG).assertExists()
    }

    @Test fun aWeekOfTheChartHasNoRoomForMoreReadingsThanItHolds() {
        // Two readings in the last 14 days, one in the last 7: the week has no chart.
        page(ui(listOf(r(10.0, 100), r(2.0, 83))))
        rule.onNodeWithTag(BATTERY_CHART_TAG).assertExists()
        rule.onNodeWithText("30 days").performClick()
        rule.onNodeWithTag(BATTERY_CHART_TAG).assertExists()
    }

    @Test fun theSwitchIsTheNotificationWhenAlmostEmpty() {
        val set = mutableListOf<Boolean>()
        page(ui(steps, notify = false)) { set += it }
        rule.onNodeWithText("Notify when almost empty").performScrollTo().assertExists()
        rule.onNode(isToggleable()).assertIsOff().performClick()
        assertEquals(listOf(true), set)
    }

    @Test fun theSwitchShowsOn() {
        page(ui(steps))
        rule.onNode(isToggleable()).assertIsOn()
    }

    @Test fun theBatteryOnTheDeviceCardOpensThePage() {
        var opened = 0
        rule.setContent { PulseSquaredTheme { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks(battery = { opened++ })) } }
        rule.onNodeWithTag(BATTERY_TAG).performClick()
        assertEquals(1, opened)
    }

    /** One place for the switch: the Battery page; App settings has neither the switch nor a link to it. */
    @Test fun theBatteryPageHasTheOnlySwitch() {
        rule.setContent { PulseSquaredTheme { SettingsContent(SettingsUi()) } }
        rule.onNodeWithTag("settings-battery").assertDoesNotExist()
        rule.onNodeWithText("Notify when almost empty").assertDoesNotExist()
        val users = File("src/main/java").walkTopDown().filter { it.extension == "kt" && "R.string.battery_soon_title" in it.readText() }.map { it.name }.toList()
        assertEquals(listOf("BatteryPage.kt"), users)
    }
    private fun solar(name: String, rs: List<BatteryReading>, family: io.github.excusemi.pulsesquared.catalog.FamilyBattery? = null): BatteryPageUi {
        val charging = io.github.excusemi.pulsesquared.battery.WatchCharging.of(name, family)
        return BatteryPageUi(BatteryNow("w", rs.last().percent, rs.last().atMs, null, family, charging), rs, now,
            days = io.github.excusemi.pulsesquared.battery.BatteryRollup.run { shown(build(rs, ZoneOffset.UTC, steps = io.github.excusemi.pulsesquared.battery.BatteryScale.isH5600(name)), ZoneOffset.UTC) })
    }

    @Test fun aSolarWatchShowsItsLevelAndStatusAndNoDrain() {
        page(solar("CASIO GMW-B5000", listOf(r(13.0, 90), r(9.0, 88), r(5.0, 92), r(0.2, 90))))
        rule.onNodeWithTag(BATTERY_STATUS_TAG).assertTextEquals("Kept charged by light")
        rule.onNodeWithTag("battery-life").assertDoesNotExist()
        rule.onNodeWithTag(BATTERY_LEVEL_CHART_TAG).assertExists()
        rule.onNodeWithTag(BATTERY_NO_BLUETOOTH_TAG).assertDoesNotExist()
        rule.onNodeWithText("Drain per day").assertDoesNotExist()
        rule.onNodeWithTag(BATTERY_DRAIN_TAG).assertDoesNotExist()
        rule.onNodeWithTag(BATTERY_PROJECTION_TAG).assertDoesNotExist()
        rule.onNodeWithText("Notify when almost empty").assertDoesNotExist()
        rule.onNodeWithText("90 days").performClick()
        rule.onNodeWithTag(BATTERY_LEVEL_CHART_TAG).assertExists()
    }

    @Test fun aSolarWatchGoingDownAsksForLight() {
        page(solar("CASIO GMW-B5000", listOf(r(13.0, 80), r(12.0, 80), r(8.0, 72), r(4.0, 66), r(0.1, 62))))
        rule.onNodeWithTag(BATTERY_STATUS_TAG).assertTextEquals("Lower than usual: give it some light")
    }

    /** The H5600 family (solar and cable): its own scale, how the level stands, no days left and no cable guess. */
    @Test fun aSolarAndCableWatchShowsItsLevelOnItsOwnScaleAndNoDaysLeft() {
        val h = io.github.excusemi.pulsesquared.catalog.FamilyBattery(listOf("usb", "solar"), 17)
        val rs = listOf(r(13.0, 83), r(10.0, 33), r(9.95, 100), r(3.0, 83), r(0.2, 17))
        val ui = solar("CASIO DW-H5600", rs, h)
        page(ui.copy(now = ui.now!!.copy(steps = true)))
        rule.onNodeWithTag("battery-level").assertTextEquals("Low")
        rule.onNodeWithTag(BATTERY_STATUS_TAG).assertTextEquals("Charge your watch")
        rule.onNodeWithTag("battery-life").assertDoesNotExist()
        rule.onNodeWithText("charged by cable", substring = true, ignoreCase = true).assertDoesNotExist()
        rule.onNodeWithTag(BATTERY_LEVEL_CHART_TAG).assertExists()
        rule.onNodeWithTag(BATTERY_NO_BLUETOOTH_TAG).performScrollTo().assertTextEquals("At Low the watch disconnects from the phone: no notifications and no sync until it is charged.")
        rule.onNodeWithTag(BATTERY_LEVEL_CHART_TAG).assertContentDescriptionEquals(
            "Battery level over time, now Low. The band at Low is marked No Bluetooth: there the watch disconnects from the phone. The level went up on 1 of these days.")
        rule.onNodeWithText("so this page shows no days left", substring = true).performScrollTo().assertExists()
        rule.onNodeWithText("Once per charge, at 1 bar or lower").performScrollTo().assertExists()
        rule.onNodeWithTag(BATTERY_DRAIN_TAG).assertDoesNotExist()
    }

    /** High is the cable's doing: light alone never gets the watch there. */
    @Test fun atHighThePageNamesTheLevelAndNoLight() {
        val ui = solar("CASIO GBX-H5600", listOf(r(9.0, 83), r(6.0, 100), r(0.2, 100)))
        page(ui.copy(now = ui.now!!.copy(steps = true)))
        rule.onNodeWithTag("battery-level").assertTextEquals("High")
        rule.onNodeWithTag(BATTERY_STATUS_TAG).assertDoesNotExist()
    }

    /** Steady for a week: by light or by cable is not known, so nothing says it. */
    @Test fun aSolarAndCableWatchThatStaysTheSameNamesNoSource() {
        val rs = listOf(r(13.0, 83), r(5.0, 83), r(3.0, 67), r(2.0, 83), r(0.2, 83))
        val charging = io.github.excusemi.pulsesquared.battery.WatchCharging.of("CASIO GBX-H5600")
        page(BatteryPageUi(BatteryNow("w", 83, rs.last().atMs, null, charging = charging, steps = true), rs, now,
            days = io.github.excusemi.pulsesquared.battery.BatteryRollup.run { shown(build(rs, ZoneOffset.UTC, steps = true), ZoneOffset.UTC) }))
        rule.onNodeWithTag("battery-level").assertTextEquals("4 bars")
        rule.onNodeWithTag(BATTERY_STATUS_TAG).assertDoesNotExist()
        rule.onNodeWithText("by light", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("battery-life").assertDoesNotExist()
        // Never near Low: said all the same.
        rule.onNodeWithTag(BATTERY_NO_BLUETOOTH_TAG).assertExists()
    }

    @Test fun atOneBarThePageAsksToChargeIt() {
        val rs = listOf(r(3.0, 67), r(2.0, 50), r(0.2, 33))
        val ui = solar("CASIO GBX-H5600", rs, io.github.excusemi.pulsesquared.catalog.FamilyBattery(listOf("usb", "solar"), 17))
        page(ui.copy(now = ui.now!!.copy(steps = true)))
        rule.onNodeWithTag(BATTERY_STATUS_TAG).assertTextEquals("Charge your watch")
        rule.onNodeWithTag("battery-level").assertTextEquals("1 bar")
    }

    @Test fun aWatchWithACellKeepsTheDrain() {
        val charging = io.github.excusemi.pulsesquared.battery.WatchCharging.of("CASIO DW-B5600")
        page(ui(steps).let { it.copy(now = it.now!!.copy(charging = charging), days = io.github.excusemi.pulsesquared.battery.BatteryRollup.build(steps, ZoneOffset.UTC).days) })
        rule.onNodeWithTag("battery-life").assertTextEquals("about 12 days left")
        rule.onNodeWithTag(BATTERY_STATUS_TAG).assertDoesNotExist()
        rule.onNodeWithTag(BATTERY_CHART_TAG).assertExists()
        rule.onNodeWithTag(BATTERY_DRAIN_TAG).performScrollTo().assertExists()
    }

    /** Days left above and "No drain measured yet" below said opposite things: no drain measured, no Drain section. */
    @Test fun noDrainMeasuredHasNoDrainSection() {
        val charging = io.github.excusemi.pulsesquared.battery.WatchCharging.of("CASIO DW-B5600")
        page(ui(steps).let { it.copy(now = it.now!!.copy(charging = charging), days = emptyList()) })
        rule.onNodeWithTag("battery-life").assertTextEquals("about 12 days left")
        rule.onNodeWithText("Drain per day").assertDoesNotExist()
        rule.onNodeWithTag(BATTERY_DRAIN_TAG).assertDoesNotExist()
        rule.onNodeWithText("Notify when almost empty").performScrollTo().assertExists()
    }

    /** [rs] as the app reads: every six hours the level of the last one. */
    private fun read(rs: List<BatteryReading>) = rs.zipWithNext().flatMap { (a, b) -> (a.atMs until b.atMs step day / 4).map { BatteryReading(it, a.percent) } } + rs.last()

    /** An H5600 with a week of a step a day and what those days asked of it. */
    private fun h5600(): BatteryPageUi {
        val rs = read(listOf(r(6.0, 100), r(5.0, 83), r(4.0, 67), r(3.0, 50), r(2.0, 33), r(1.9, 100), r(1.0, 83), r(0.1, 67)))
        val today = java.time.Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate()
        val use = io.github.excusemi.pulsesquared.battery.DayUse(
            (0L..5L).map { io.github.excusemi.pulsesquared.battery.UseDay(today.minusDays(it).toString(), connected = 900, buzzes = 40, hrKnown = 1440, hrAlways = if (it < 3) 1440 else 0, lightKnown = 1440, lightOn = 1440) },
            sinceMs = now - 6 * BatteryHistoryStore.DAY_MS)
        val ui = solar("CASIO GBX-H5600", rs, io.github.excusemi.pulsesquared.catalog.FamilyBattery(listOf("usb", "solar"), 17))
        return ui.copy(now = ui.now!!.copy(steps = true), use = use, workouts = mapOf(today to io.github.excusemi.pulsesquared.battery.WorkoutUse(1, 45), today.minusDays(4) to io.github.excusemi.pulsesquared.battery.WorkoutUse(1, 30)))
    }

    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE) fun aTapOnTheGraphShowsThatDay() {
        page(h5600())
        // Drawn once: the graph knows its slots from then on.
        rule.onRoot().captureToImage()
        rule.onNodeWithText("Tap or slide on the graph to see a day").performScrollTo().assertExists()
        rule.onNodeWithTag(BATTERY_LEVEL_CHART_TAG).performScrollTo().performTouchInput { click(androidx.compose.ui.geometry.Offset(width - 4f, height / 2f)) }
        rule.onNodeWithText("Tap or slide on the graph to see a day").assertDoesNotExist()
        rule.onNodeWithText("1 · 45 min").performScrollTo().assertExists()
        // The arrows do the same, for whoever cannot use the graph.
        rule.onNodeWithTag(BATTERY_DAY_FORWARD_TAG).assertIsNotEnabled()
        rule.onNodeWithTag(BATTERY_DAY_BACK_TAG).performScrollTo().performClick()
        rule.onNodeWithText("1 · 45 min").assertDoesNotExist()
        rule.onNodeWithTag(BATTERY_DAY_FORWARD_TAG).assertIsEnabled()
    }

    @Test fun aDayWithNothingMeasuredSaysSoAndHasNoZero() {
        page(h5600().let { u -> u.copy(days = u.days.map { it.copy(drain = 0.0, drainMs = 0, charged = false) }) }.copy(use = io.github.excusemi.pulsesquared.battery.DayUse(), workouts = emptyMap()))
        rule.onNodeWithTag(BATTERY_DAY_BACK_TAG).performScrollTo().performClick()
        rule.onNodeWithText("Use not known: after a charge, or too few readings").assertExists()
        rule.onNodeWithText("Buzzes sent to the watch").assertDoesNotExist()
        rule.onNodeWithTag(BATTERY_SUMMARY_TAG).assertDoesNotExist()
        rule.onNodeWithTag(BATTERY_SHARE_TAG).assertDoesNotExist()
    }

    @Test fun heartsHaveALegendAndASpokenMeaningWhereDaysAreWide() {
        page(h5600())
        rule.onNodeWithTag(BATTERY_HEARTS_TAG).performScrollTo().assertExists()
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Heart rate sensor always on for 3 days of these.", substring = true)).assertExists()
        rule.onNodeWithText("90 days").performClick()
        rule.onNodeWithTag(BATTERY_HEARTS_TAG).assertDoesNotExist()
    }

    /** The charge of two days ago: a bolt with its legend, and at its day between which readings, said once. */
    @Test fun aDayTheLevelWentUpSaysWhen() {
        page(h5600())
        rule.onNodeWithTag(BATTERY_RISES_TAG).performScrollTo().assertExists()
        rule.onNode(androidx.compose.ui.test.hasContentDescription("The level went up on 1 of these days.", substring = true)).assertExists()
        repeat(3) { rule.onNodeWithTag(BATTERY_DAY_BACK_TAG).performScrollTo().performClick() }
        rule.onNodeWithText("From 1 bar to High").performScrollTo().assertExists()
        rule.onNodeWithText("Between 12:00\u00A0PM and 2:24\u00A0PM").assertExists()
        rule.onNodeWithText("Charged that day", substring = true).assertDoesNotExist()
        rule.onNodeWithTag(BATTERY_DAY_FORWARD_TAG).performScrollTo().performClick()
        rule.onNodeWithText("From 1 bar to High").assertDoesNotExist()
        rule.onNodeWithText("90 days").performScrollTo().performClick()
        rule.onNodeWithTag(BATTERY_RISES_TAG).assertDoesNotExist()
    }

    @Test fun aRiseFromAnotherDayHasItsDate() {
        page(solar("CASIO GBX-H5600", listOf(r(3.0, 50), r(1.4, 50), r(0.1, 83)), io.github.excusemi.pulsesquared.catalog.FamilyBattery(listOf("usb", "solar"), 17)))
        rule.onNodeWithTag(BATTERY_DAY_BACK_TAG).performScrollTo().performClick()
        rule.onNodeWithTag(BATTERY_DAY_FORWARD_TAG).performScrollTo()
        rule.onNodeWithText("Between Nov\u00A026\u00A02:24\u00A0AM and 9:36\u00A0AM").assertExists()
    }

    /** 30 days on a narrow screen: no heart fits, so nothing says what a heart means. */
    @Test @Config(qualifiers = "w320dp-h700dp-420dpi", fontScale = 2f) fun noLegendWhereNoHeartIsDrawn() {
        rule.setContent { PulseSquaredTheme { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.width(230.dp)) {
            BatteryContent(h5600(), zone = ZoneOffset.UTC, work = kotlinx.coroutines.Dispatchers.Unconfined) } } }
        rule.onNodeWithTag(BATTERY_LEVEL_CHART_TAG).assertExists()
        rule.onNodeWithTag(BATTERY_HEARTS_TAG).assertDoesNotExist()
        rule.onNodeWithTag(BATTERY_RISES_TAG).assertDoesNotExist()
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Heart rate sensor always on for", substring = true)).assertDoesNotExist()
        // The same days in a week: they fit.
        rule.onNodeWithText("7 days").performScrollTo().performClick()
        rule.onNodeWithTag(BATTERY_HEARTS_TAG).assertExists()
        rule.onNodeWithTag(BATTERY_RISES_TAG).assertExists()
    }

    /** A step over several days: each of them says it is the average of them, with their dates. */
    @Test fun aDaysUseSaysWhichDaysItIsTheAverageOf() {
        page(solar("CASIO GBX-H5600", read(listOf(r(9.0, 50), r(8.0, 100), r(5.0, 83), r(2.0, 67), r(0.1, 67))), io.github.excusemi.pulsesquared.catalog.FamilyBattery(listOf("usb", "solar"), 17)))
        repeat(5) { rule.onNodeWithTag(BATTERY_DAY_BACK_TAG).performScrollTo().performClick() }
        rule.onNodeWithTag(BATTERY_DAY_USED_TAG, useUnmergedTree = true).assertTextEquals("About 5% used. Average of Nov\u00A022 to Nov\u00A025")
        repeat(4) { rule.onNodeWithTag(BATTERY_DAY_FORWARD_TAG).performScrollTo().performClick() }
        rule.onNodeWithTag(BATTERY_DAY_USED_TAG, useUnmergedTree = true).assertTextEquals("Use not known: no full step down")
    }

    @Test fun theSummaryFollowsTheRangeAndNeverSaysDaysLeft() {
        page(h5600())
        rule.onNodeWithTag(BATTERY_SUMMARY_TAG).performScrollTo().assertExists()
        rule.onNodeWithText("LAST 30 DAYS").assertExists()
        rule.onNodeWithText("2 of 5 days").assertExists()
        rule.onNodeWithText("about 40 per day").assertExists()
        rule.onNodeWithText("7 days").performScrollTo().performClick()
        rule.onNodeWithText("LAST 7 DAYS").assertExists()
        rule.onNodeWithText("days left", substring = true).assertTextContains("no days left", substring = true)
        rule.onNodeWithText("full charge", substring = true).assertDoesNotExist()
    }

    /** Share opens Android's sheet with the text; nothing goes anywhere by itself. */
    @Test fun shareOpensTheShareSheetWithTheSummary() {
        page(h5600())
        rule.onNodeWithTag(BATTERY_SHARE_TAG).performScrollTo().performClick()
        val app = org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication())
        val chooser = app.nextStartedActivity
        assertEquals(android.content.Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION") val send = chooser.getParcelableExtra<android.content.Intent>(android.content.Intent.EXTRA_INTENT)!!
        assertEquals("text/plain", send.type)
        assertTrue(send.getStringExtra(android.content.Intent.EXTRA_TEXT)!!.startsWith("GBX-H5600 · Last 30 days, "))
    }
}
