package io.github.excusemi.pulsesquared.ui.battery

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
        rule.setContent { PulseSquaredTheme { BatteryContent(ui, onNotify = onNotify, zone = ZoneOffset.UTC) } }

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
            days = io.github.excusemi.pulsesquared.battery.BatteryRollup.build(rs, ZoneOffset.UTC).days)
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
            "Battery level over time, now Low. The band at Low is marked No Bluetooth: there the watch disconnects from the phone.")
        rule.onNodeWithText("It shows no drain or days left", substring = true).performScrollTo().assertExists()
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

    @Test fun aSolarAndCableWatchSteadyInTheLightSaysSo() {
        val rs = listOf(r(13.0, 83), r(5.0, 83), r(3.0, 67), r(2.0, 83), r(0.2, 83))
        val charging = io.github.excusemi.pulsesquared.battery.WatchCharging.of("CASIO GBX-H5600")
        page(BatteryPageUi(BatteryNow("w", 83, rs.last().atMs, null, charging = charging, steps = true), rs, now,
            days = io.github.excusemi.pulsesquared.battery.BatteryRollup.build(rs, ZoneOffset.UTC).days))
        rule.onNodeWithTag("battery-level").assertTextEquals("4 bars")
        rule.onNodeWithTag(BATTERY_STATUS_TAG).assertTextEquals("Kept charged by light")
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
}
