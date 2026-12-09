package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.ui.detail.DetailPeriod
import io.github.excusemi.pulsesquared.ui.detail.DetailRange
import io.github.excusemi.pulsesquared.ui.detail.Measure
import io.github.excusemi.pulsesquared.ui.detail.MeasureDetailContent
import io.github.excusemi.pulsesquared.ui.sleep.HrvTrendCard
import io.github.excusemi.pulsesquared.ui.today.HeartTrend
import io.github.excusemi.pulsesquared.ui.today.HeartTrendCard
import java.time.LocalDate
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The watch's word on the cardio load (the trend on Today and the cardio history with its days) and the heart rate
 * variability per night on Sleep (week and month, two nights without a value).
 */
class CardioWordHrvScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 12, 5)
    private val days = (0 until 14).map { b ->
        DayRow(today.minusDays(b.toLong()).toString(), hrRest = 52 + b % 4, cardioRatio = 1.45f - b * 0.05f, cardioStrain = 300, cardioTolerance = 280,
            cardioFeedback = when { b == 0 -> 4; b < 4 -> 3; else -> 2 })
    }
    private val nights = (0 until 30).map { b ->
        val m = today.minusDays(b.toLong())
        NightRow(m.toString(), score = 70 + b % 15, fellAsleep = "${m.minusDays(1)}T23:${10 + b % 40}:00", wokeUp = "${m}T07:00:00", totalMin = 420,
            hrv = if (b == 2 || b == 9) null else 42 + (b * 7) % 13, hrvBaseline = 47)
    }

    private fun page(content: @Composable () -> Unit) = @Composable {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }

    private val trend = page { HeartTrendCard(days, today, 7, initial = HeartTrend.CARDIO_LOAD) }
    private val detail = @Composable { MeasureDetailContent(Measure.CARDIO, days, emptyList(), today, initial = DetailPeriod.of(DetailRange.WEEK, today)) }
    private val hrv = page {
        HrvTrendCard(nights, today, 7)
        HrvTrendCard(nights, today, 30)
    }

    @Test fun trendLight() = snap("cardio_word_trend", false, content = trend)
    @Test fun trendDark() = snap("cardio_word_trend", true, content = trend)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun trendDutch() = snap("cardio_word_trend_nl_360", false, content = trend)
    @Test fun detailLight() = snap("cardio_word_detail", false, content = detail)
    @Test fun detailDark() = snap("cardio_word_detail", true, content = detail)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun detailDutch() = snap("cardio_word_detail_nl_360", false, content = detail)
    @Test fun hrvLight() = snap("sleep_hrv_trend", false, content = hrv)
    @Test fun hrvDark() = snap("sleep_hrv_trend", true, content = hrv)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun hrvDutch() = snap("sleep_hrv_trend_nl_360", false, content = hrv)
}
