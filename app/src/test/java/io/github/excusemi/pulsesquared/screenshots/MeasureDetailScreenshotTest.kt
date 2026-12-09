package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.ui.detail.DetailPeriod
import io.github.excusemi.pulsesquared.ui.detail.DetailRange
import io.github.excusemi.pulsesquared.ui.detail.Measure
import io.github.excusemi.pulsesquared.ui.detail.MeasureDetailContent
import java.time.LocalDate
import org.junit.Test
import org.robolectric.annotation.Config

/** A measure's history opened from its chart: the chart over the chosen period, the step back and forward, and the days. */
class MeasureDetailScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 11, 30)
    // 120 days stored: a year says the store starts later.
    private val days = (0 until 120).map { b ->
        DayRow(today.minusDays(b.toLong()).toString(), steps = if (b % 11 == 4) null else 4200 + (b * 1373) % 7000, hrRest = 51 + (b * 7) % 6, hrMax = 120 + (b * 13) % 50,
            cardioRatio = 0.8f + (b % 9) * 0.07f, activeMin = 40 + b % 30, walkSec = 1800 + (b * 97) % 1500, runSec = if (b % 4 == 0) 1200 else 0, cycleSec = 0, otherSec = 300)
    }
    private val nights = (0 until 60).map { b ->
        val d = today.minusDays(b.toLong())
        NightRow(d.toString(), score = 60 + (b * 7) % 30, fellAsleep = "${d.minusDays(1)}T23:${10 + b % 40}:00", wokeUp = "${d}T07:${10 + b % 40}:00", totalMin = 380 + (b * 17) % 100)
    }
    private val hours = (6..22).map { h -> HourRow(today.minusDays(2).toString(), h, steps = 120 + (h * 211) % 900) }

    private fun content(m: Measure, p: DetailPeriod = DetailPeriod.of(DetailRange.MONTH, today), open: LocalDate? = null) =
        @androidx.compose.runtime.Composable { MeasureDetailContent(m, days, nights, today, selectedHours = hours, initial = p, initialOpen = open) }

    @Test fun stepsMonthLight() = snap("detail_steps_month", false, content = content(Measure.STEPS))
    @Test fun stepsMonthDark() = snap("detail_steps_month", true, content = content(Measure.STEPS))
    @Test fun stepsYearLight() = snap("detail_steps_year", false, content = content(Measure.STEPS, DetailPeriod.of(DetailRange.YEAR, today)))
    @Test fun stepsDayOpenLight() = snap("detail_steps_day", false, content = content(Measure.STEPS, DetailPeriod.of(DetailRange.WEEK, today), open = today.minusDays(2)))
    @Test fun heartLight() = snap("detail_heart", false, content = content(Measure.HEART, DetailPeriod.of(DetailRange.QUARTER, today)))
    @Test fun cardioLight() = snap("detail_cardio", false, content = content(Measure.CARDIO))
    @Test fun activityLight() = snap("detail_activity", false, content = content(Measure.ACTIVITY))
    @Test fun sleepLight() = snap("detail_sleep", false, content = content(Measure.SLEEP))
    @Test fun sleepDark() = snap("detail_sleep", true, content = content(Measure.SLEEP))
    @Test fun customLight() = snap("detail_custom", false, content = content(Measure.STEPS, DetailPeriod.custom(today.minusDays(200), today.minusDays(100))))
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun stepsDutchNarrow() = snap("detail_steps_nl_360", false, content = content(Measure.STEPS))
    @Test @Config(qualifiers = "w360dp-h740dp-420dpi", fontScale = 1.3f) fun sleepLarge() = snap("detail_sleep_large", false, content = content(Measure.SLEEP))
}
