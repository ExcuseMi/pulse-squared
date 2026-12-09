package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.ui.today.DayHeartChart
import io.github.excusemi.pulsesquared.ui.today.DayStepsChart
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.today.DayTimelineModel
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import java.time.LocalDate
import org.avmedia.gshockapi.model.HeartRateSlot
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The day per hour on Today, the steps chart and the heart rate sparkline each in a card: a night to 07:10, a walk at
 * noon, a run at 17:00, step reminders at 10:50, 15:30 and 16:40, now 19:40; with the cursor on an hour; on Today.
 */
class DayChartsScreenshotTest : ScreenshotTest() {
    private val day = LocalDate.of(2026, 11, 29)
    private val now = day.atTime(19, 40)
    private val steps = listOf(0, 0, 0, 0, 0, 0, 0, 380, 920, 640, 410, 520, 1840, 1210, 450, 380, 610, 2380, 860, 540)
    private val hours = steps.mapIndexed { h, s -> HourRow(day.toString(), h, steps = s) }
    private val slots = (0 until (19 * 60 + 38) / 2).mapNotNull { i ->
        val t = day.atStartOfDay().plusMinutes(2L * i)
        val h = t.hour
        if (h in 9..10 && t.minute < 40) return@mapNotNull null
        val base = when {
            h < 7 -> 54 + (i * 7) % 6
            h == 12 -> 92 + (i * 5) % 14
            h == 17 -> 118 + (i * 11) % 30
            else -> 70 + (i * 13) % 16
        }
        HeartRateSlot(t, base)
    }
    private val night = NightRow(
        day.toString(), score = 78, fellAsleep = "2026-11-28T23:20:00", wokeUp = "2026-11-29T07:10:00", totalMin = 450,
        stages = listOf("2026-11-28T23:20:00,light", "2026-11-29T01:00:00,deep", "2026-11-29T02:10:00,light", "2026-11-29T04:05:00,awake",
            "2026-11-29T04:25:00,rem", "2026-11-29T05:30:00,light").joinToString("\n"),
    )
    private val nap = NightRow(day.plusDays(1).toString(), fellAsleep = "2026-11-29T14:20:00", wokeUp = "2026-11-29T14:55:00")
    private val reminders = listOf(java.time.LocalTime.of(10, 50), java.time.LocalTime.of(15, 30), java.time.LocalTime.of(16, 40))
    private val t = DayTimelineModel.of(day, now, emptyList(), null, hours, slots, listOf(night, nap), reminders)
    private val ui = TodayUi(steps = steps.sum(), goal = 10000, distanceKm = 8.1f, kcal = 402, activeMin = 74, hrNow = 78, hrRest = 54, hrMin = 51, hrMax = 146,
        slots = slots, lastNight = night, dayline = t)

    private val usual = List(24) { h -> if (h in 7..22) (300 + (h * 137) % 700).toFloat() else null }
    private fun card(usual: List<Float?>? = null) = @androidx.compose.runtime.Composable {
        Column(Modifier.padding(16.dp)) {
            SwCard { DayStepsChart(t!!, usual, true, {}) }
            androidx.compose.foundation.layout.Spacer(Modifier.padding(6.dp))
            SwCard { DayHeartChart(t!!, true) }
        }
    }
    // The cursor on the hour of 12 in both charts.
    private val cursor = {
        listOf("today-steps-chart", "today-heart-chart").forEach { tag ->
            composeRule.onNodeWithTag(tag).performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.5f, centerY)) }
        }
        Unit
    }
    private val toCard = { composeRule.onNodeWithTag("today-steps-day").performScrollTo(); Unit }

    @Test fun light() = snap("today_dayline", false, content = card(usual))
    @Test fun dark() = snap("today_dayline", true, content = card(usual))
    @Test fun noUsualLight() = snap("today_dayline_no_usual", false, content = card())
    @Test fun cursorLight() = snap("today_dayline_cursor", false, before = cursor, content = card(usual))
    @Test fun cursorDark() = snap("today_dayline_cursor", true, before = cursor, content = card(usual))
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun dutchNarrow() = snap("today_dayline_nl_360", false, before = cursor, content = card(usual))
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun dutchNarrowDark() = snap("today_dayline_nl_360", true, content = card(usual))
    @Test @Config(qualifiers = "w360dp-h740dp-420dpi", fontScale = 1.3f) fun large() = snap("today_dayline_large", false, before = cursor, content = card(usual))
    @Test fun onToday() = snap("today_dayline_today", false, before = toCard) { TodayContent(ui, today = day, now = now) }
}
