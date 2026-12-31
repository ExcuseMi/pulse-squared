package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.battery.TemperatureReading
import io.github.excusemi.pulsesquared.ui.battery.TEMPERATURE_NOTE_TAG
import io.github.excusemi.pulsesquared.ui.battery.TEMPERATURE_TAG
import io.github.excusemi.pulsesquared.ui.battery.TemperatureContent
import io.github.excusemi.pulsesquared.ui.battery.TemperaturePageUi
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** The Watch temperature page and its row on the Watch tab. Made-up readings. */
class TemperaturePageScreenshotTest : ScreenshotTest() {
    private val day = 24 * 60 * 60 * 1000L
    // 2026-11-27 12:00 UTC.
    private val now = 1_795_780_800_000L
    private fun page(ui: TemperaturePageUi): @androidx.compose.runtime.Composable () -> Unit = { TemperatureContent(ui, zone = ZoneOffset.UTC) }

    private fun pinchChart() {
        composeRule.onNodeWithTag(TEMPERATURE_TAG).performTouchInput {
            pinch(center - Offset(40f, 0f), center - Offset(width * 0.4f, 0f), center + Offset(40f, 0f), center + Offset(width * 0.4f, 0f), 400)
        }
        composeRule.waitForIdle()
    }

    /**
     * A month of the watch's temperature: about 31 to 34 °C on the wrist by day, 21 to 23 °C on the
     * nightstand, colder walks outdoors.
     */
    private fun temperatures(days: Int, from: Long = now - days * day) = (0 until ((now - from) / (day / 96)).toInt()).map { q ->
        val at = from + q * day / 96
        val hour = Instant.ofEpochMilli(at).atZone(ZoneOffset.UTC).hour
        val c = when {
            hour < 7 -> 21 + q % 3
            hour == 12 -> 17 + q % 2
            else -> 31 + (q / 3) % 4 + (at / day % 5).toInt() / 2
        }
        TemperatureReading(at, c)
    }
    private val warm = TemperaturePageUi(temperatures(30), now)
    /** Readings since this morning only (the watch got its first today). */
    private val sinceToday = TemperaturePageUi(temperatures(0, from = now - 9 * 60 * 60 * 1000L), now)
    private fun toTemperature() { composeRule.onNode(hasTestTag(TEMPERATURE_NOTE_TAG)).performScrollTo() }
    private fun daysChip(n: Int): () -> Unit = {
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        composeRule.onNodeWithText(res.getQuantityString(R.plurals.battery_range_days, n, n)).performClick()
        composeRule.waitForIdle()
        toTemperature()
    }

    @Test fun temperature() = snapBoth("watch_temperature", before = ::toTemperature, content = page(warm))
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun temperatureDutchNarrow() =
        snap("watch_temperature_nl_360", false, before = ::toTemperature, content = page(warm))
    @Test fun temperatureZoomedLight() = snap("watch_temperature_zoomed", false,
        before = { pinchChart(); toTemperature() }, content = page(warm))
    @Test fun temperatureFahrenheitLight() = snap("watch_temperature_f", false, before = ::toTemperature, content = page(warm.copy(fahrenheit = true)))
    @Test fun temperatureWeek() = snapBoth("watch_temperature_week", before = daysChip(7), content = page(warm))
    @Test fun temperatureMonth() = snapBoth("watch_temperature_month", before = daysChip(30), content = page(warm))
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun temperatureMonthDutchNarrow() =
        snap("watch_temperature_month_nl_360", false, before = daysChip(30), content = page(warm))
    @Test fun temperatureSinceToday() = snapBoth("watch_temperature_since_today", before = ::toTemperature, content = page(sinceToday))
    @Test fun temperatureSinceTodayWeekLight() = snap("watch_temperature_since_today_week", false, before = daysChip(7), content = page(sinceToday))
    @Test fun temperatureSinceTodayMonthLight() = snap("watch_temperature_since_today_month", false, before = daysChip(30), content = page(sinceToday))
    @Test @Config(qualifiers = "de-w360dp-h740dp-420dpi", fontScale = 1.3f) fun temperatureGermanLargeFont() =
        snap("watch_temperature_de_large", false, before = ::toTemperature, content = page(warm))
    @Test fun noReadings() = snap("watch_temperature_none", false, content = page(TemperaturePageUi(nowMs = now)))

    @Test fun theRowOnTheWatchTab() {
        var opened = 0
        snapBoth("watch_temperature_row") {
            DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true, caps = TabCaps()), DeviceLinks(temperature = { opened++ }), temperature = true)
        }
        composeRule.onNodeWithText(str(R.string.battery_temperature_title)).performClick()
        assertEquals(1, opened)
    }

    @Test fun aWatchWithoutTheValueHasNoRow() {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks()) } }
        composeRule.onNodeWithText(str(R.string.battery_temperature_title)).assertDoesNotExist()
    }
}
