package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HrDayRange
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.detail.DetailPeriod
import io.github.excusemi.pulsesquared.ui.detail.DetailRange
import io.github.excusemi.pulsesquared.ui.detail.Measure
import io.github.excusemi.pulsesquared.ui.detail.MeasureDetailContent
import io.github.excusemi.pulsesquared.ui.today.DayHeartChart
import io.github.excusemi.pulsesquared.ui.today.DayTimelineModel
import io.github.excusemi.pulsesquared.ui.today.HeartTrendCard
import java.time.LocalDate
import org.avmedia.gshockapi.model.HeartRateSlot
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The heart rate's highs and lows: the day per hour (each hour's low to high behind its mean, the day's high and low
 * ringed, an hour of untrusted values at 06:00 dimmed) with the cursor on 14:00; the week as daily low-to-high bands
 * behind the resting line on Today; the heart rate history of a week with one day opened.
 */
class HeartRangeScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 12, 2)
    private val now = today.atTime(19, 40)

    /** A day's samples: sleep low, a walk at noon, a run at 17:00, the watch put on at 06:00 (untrusted spikes). */
    private fun samples(day: LocalDate, upTo: Int = 24 * 60, shift: Int = 0): List<HeartRateSlot> = (0 until upTo / 2).map { i ->
        val t = day.atStartOfDay().plusMinutes(2L * i)
        val h = t.hour
        val bpm = when {
            h < 6 -> 52 + (i * 7) % 7
            h == 6 -> 120 + (i * 13) % 40
            h == 12 -> 88 + (i * 5) % 22
            h == 17 -> 112 + (i * 11) % 44
            else -> 66 + (i * 13) % 20
        } + shift
        HeartRateSlot(t, bpm, if (h == 6) 25 else 100)
    }

    private val dayline = DayTimelineModel.of(today, now, emptyList(), null, emptyList(), samples(today, 19 * 60 + 38), emptyList())!!

    private val days = (0..6).map { back -> today.minusDays(back.toLong()) }
    private val dayRows = days.mapIndexed { i, d -> DayRow(d.toString(), hrRest = 52 + (i * 3) % 6, hrMin = 48, hrMax = 150) }
    // One day (three back) without samples: no band there, the resting line goes on.
    private val ranges = days.mapIndexedNotNull { i, d ->
        if (i == 3) null else d.toString() to HrDayRange(d.toString(), 48 + (i * 5) % 7, 128 + (i * 17) % 40, 72.0 + i)
    }.toMap()

    private val opened = today.minusDays(1)
    private val openedSlots = samples(opened, shift = 3).map { s -> HrSlotRow(opened.toString(), s.time.hour * 60 + s.time.minute, s.bpm, s.reliability) }

    private fun dayCard() = @androidx.compose.runtime.Composable {
        Column(Modifier.padding(16.dp)) { SwCard { DayHeartChart(dayline, true) } }
    }

    private fun weekCard() = @androidx.compose.runtime.Composable {
        Column(Modifier.padding(16.dp)) {
            HeartTrendCard(dayRows, today, 7, ranges) {}
            Spacer(Modifier.padding(6.dp))
            HeartTrendCard(dayRows, today, 30, ranges) {}
        }
    }

    private fun detail() = @androidx.compose.runtime.Composable {
        MeasureDetailContent(Measure.HEART, dayRows, emptyList(), today, initial = DetailPeriod.of(DetailRange.WEEK, today),
            initialOpen = opened, hrRanges = ranges, selectedSlots = openedSlots)
    }

    private val cursor = {
        composeRule.onNodeWithTag("today-heart-chart").performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 14.5f / 24f * 0.9f, centerY)) }
        Unit
    }

    @Test fun dayLight() = snap("heart_range_day", false, before = cursor, content = dayCard())
    @Test fun dayDark() = snap("heart_range_day", true, before = cursor, content = dayCard())
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun dayDutch() = snap("heart_range_day_nl", false, before = cursor, content = dayCard())
    @Test fun weekLight() = snap("heart_range_week", false, content = weekCard())
    @Test fun weekDark() = snap("heart_range_week", true, content = weekCard())
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun weekDutch() = snap("heart_range_week_nl", false, content = weekCard())
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun weekDutchDark() = snap("heart_range_week_nl", true, content = weekCard())
    @Test fun detailLight() = snap("heart_range_detail", false, content = detail())
    @Test fun detailDark() = snap("heart_range_detail", true, content = detail())
    private val toOpened = { composeRule.onNodeWithTag("detail-day-heart").performScrollTo(); Unit }
    @Test fun detailOpenedLight() = snap("heart_range_detail_day", false, before = toOpened, content = detail())
    @Test fun detailOpenedDark() = snap("heart_range_detail_day", true, before = toOpened, content = detail())
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun detailOpenedDutch() = snap("heart_range_detail_day_nl", false, before = toOpened, content = detail())
}
