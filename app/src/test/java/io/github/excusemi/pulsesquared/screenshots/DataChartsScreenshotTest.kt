package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import io.github.excusemi.pulsesquared.ui.sleep.NightValuesTrendCard
import io.github.excusemi.pulsesquared.ui.sleep.SleepCompareCard
import io.github.excusemi.pulsesquared.ui.sleep.SleepScoreTrendCard
import io.github.excusemi.pulsesquared.ui.stats.SleepRhythmCard
import io.github.excusemi.pulsesquared.ui.today.DistanceTrendCard
import io.github.excusemi.pulsesquared.ui.today.EnergyTrendCard
import io.github.excusemi.pulsesquared.ui.today.HeartTrendCard
import io.github.excusemi.pulsesquared.ui.today.MeasureTrendCard
import io.github.excusemi.pulsesquared.ui.today.StepsTrendCard
import io.github.excusemi.pulsesquared.ui.today.TrendCardIds
import io.github.excusemi.pulsesquared.ui.today.TrendLinksCard
import java.time.LocalDate
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The watch data stored but not charted before, now over the days: energy and distance per day (Today's
 * trends), the sleep score and the night values per night (Sleep). Each section before (the cards it had) and after,
 * each card on its own and the new histories. Made-up values, 360 dp, English and Dutch.
 */
@Config(qualifiers = "w360dp-h1400dp-420dpi")
class DataChartsScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 12, 8)
    private val days = (0 until 40).map { b ->
        DayRow(today.minusDays(b.toLong()).toString(), steps = 5200 + (b * 1373) % 6000, distanceM = 3900 + (b * 977) % 4200,
            kcal = if (b == 3) null else 1900 + (b * 137) % 600,
            hrRest = 52 + b % 5, activeMin = 45 + b % 30, walkSec = 2000 + (b * 97) % 1500, runSec = if (b % 4 == 0) 1200 else 0, cycleSec = 0, otherSec = 300)
    }
    private val nights = (0 until 40).map { b ->
        val m = today.minusDays(b.toLong())
        NightRow(m.toString(), score = 58 + (b * 7) % 35, fellAsleep = "${m.minusDays(1)}T23:${10 + b % 40}:00", wokeUp = "${m}T07:${10 + b % 40}:00",
            totalMin = 390 + (b * 17) % 90, hr = if (b == 5) null else 54 + (b * 3) % 7, breathing = 13.5f + (b % 5) * 0.4f,
            ansCharge = -3.5f + (b * 1.7f) % 8f, hrv = 40 + (b * 7) % 13, hrvBaseline = 46)
    }

    private fun page(content: @Composable () -> Unit) = @Composable {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }

    // Today's trends with the cards they had, then with the new ones.
    private val todayBefore = page {
        StepsTrendCard(days, today, 7) {}
        HeartTrendCard(days, today, 7) {}
        MeasureTrendCard(Measure.ACTIVITY, days, emptyList(), today, 7, TrendCardIds.ACTIVITY, onOpen = {})
    }
    private val todayAfter = page {
        StepsTrendCard(days, today, 7) {}
        HeartTrendCard(days, today, 7) {}
        MeasureTrendCard(Measure.ACTIVITY, days, emptyList(), today, 7, TrendCardIds.ACTIVITY, onOpen = {})
        EnergyTrendCard(days, today, 7) {}
        TrendLinksCard(listOf(Measure.DISTANCE), days, emptyList(), today, 7) {}
    }
    // Sleep's history with the cards it had, then with the new ones.
    private val sleepBefore = page {
        SleepCompareCard(nights, today, 7, opened = null, onOpenHistory = {}) {}
        HrvTrendCard(nights, today, 7)
        SleepRhythmCard(nights, today, 7)
    }
    private val sleepAfter = page {
        SleepCompareCard(nights, today, 7, opened = null, onOpenHistory = {}) {}
        HrvTrendCard(nights, today, 7)
        SleepScoreTrendCard(nights, today, 7) {}
        NightValuesTrendCard(nights, today, 7) {}
        SleepRhythmCard(nights, today, 7)
    }
    // Each card alone, over a month.
    private val cards = page {
        EnergyTrendCard(days, today, 30) {}
        DistanceTrendCard(days, today, 30) {}
        SleepScoreTrendCard(nights, today, 30) {}
        NightValuesTrendCard(nights, today, 30, initial = Measure.NIGHT_BREATHING) {}
        NightValuesTrendCard(nights, today, 30, initial = Measure.NIGHT_CHARGE) {}
    }
    // Today's energy hour by hour (rest about 80 kcal an hour, more while walking), up to 14:20.
    private val dayline = io.github.excusemi.pulsesquared.ui.today.DayTimeline(
        List(24) { h -> io.github.excusemi.pulsesquared.ui.today.DayHour(h, steps = if (h in 8..14) 400 + h * 50 else 0, kcal = if (h <= 14) 78 + (if (h in 8..14) (h * 37) % 120 else 0) else null) },
        emptyList(), 14 * 60 + 20)
    private val energyBefore = page { EnergyTrendCard(days, today, 7) {} }
    private val energyAfter = page {
        EnergyTrendCard(days, today, 7, dayline, initial = io.github.excusemi.pulsesquared.ui.today.EnergyView.TODAY) {}
        EnergyTrendCard(days, today, 7, dayline) {}
    }
    private val dayOpen = @Composable {
        MeasureDetailContent(Measure.ENERGY, days, nights, today, initial = DetailPeriod.of(DetailRange.WEEK, today), initialOpen = today.minusDays(1),
            selectedHours = (0..23).map { h -> io.github.excusemi.pulsesquared.history.HourRow(today.minusDays(1).toString(), h, steps = 300, kcal = 75 + (h * 29) % 90) })
    }

    @Test fun energyHoursBeforeEn() = snap("data_energy_hours_before", false, content = energyBefore)
    @Test fun energyHoursAfterEn() = snap("data_energy_hours_after", false, content = energyAfter)
    @Test fun energyDayOpenEn() = snap("data_energy_day_open", false, content = dayOpen)
    @Test @Config(qualifiers = "nl-w360dp-h1400dp-420dpi") fun energyHoursBeforeNl() = snap("data_energy_hours_before_nl", false, content = energyBefore)
    @Test @Config(qualifiers = "nl-w360dp-h1400dp-420dpi") fun energyHoursAfterNl() = snap("data_energy_hours_after_nl", false, content = energyAfter)

    private fun detail(m: Measure) = @Composable { MeasureDetailContent(m, days, nights, today, initial = DetailPeriod.of(DetailRange.MONTH, today)) }

    @Test fun todayBeforeEn() = snap("data_today_before", false, content = todayBefore)
    @Test fun todayAfterEn() = snap("data_today_after", false, content = todayAfter)
    @Test fun sleepBeforeEn() = snap("data_sleep_before", false, content = sleepBefore)
    @Test fun sleepAfterEn() = snap("data_sleep_after", false, content = sleepAfter)
    @Test fun cardsEn() = snap("data_cards", false, content = cards)
    @Test fun cardsDark() = snap("data_cards", true, content = cards)
    @Test fun energyDetailEn() = snap("data_detail_energy", false, content = detail(Measure.ENERGY))
    @Test fun chargeDetailEn() = snap("data_detail_charge", false, content = detail(Measure.NIGHT_CHARGE))

    @Test @Config(qualifiers = "nl-w360dp-h1400dp-420dpi") fun todayBeforeNl() = snap("data_today_before_nl", false, content = todayBefore)
    @Test @Config(qualifiers = "nl-w360dp-h1400dp-420dpi") fun todayAfterNl() = snap("data_today_after_nl", false, content = todayAfter)
    @Test @Config(qualifiers = "nl-w360dp-h1400dp-420dpi") fun sleepBeforeNl() = snap("data_sleep_before_nl", false, content = sleepBefore)
    @Test @Config(qualifiers = "nl-w360dp-h1400dp-420dpi") fun sleepAfterNl() = snap("data_sleep_after_nl", false, content = sleepAfter)
    @Test @Config(qualifiers = "nl-w360dp-h1400dp-420dpi") fun cardsNl() = snap("data_cards_nl", false, content = cards)
    @Test @Config(qualifiers = "nl-w360dp-h1400dp-420dpi") fun distanceDetailNl() = snap("data_detail_distance_nl", false, content = detail(Measure.DISTANCE))
    @Test @Config(qualifiers = "nl-w360dp-h1400dp-420dpi") fun scoreDetailNl() = snap("data_detail_score_nl", false, content = detail(Measure.SLEEP_SCORE))
}
