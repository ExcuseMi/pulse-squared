package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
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
    // One made-up person's last 120 days (DemoMonth): a year says the store starts later.
    private val today = DemoMonth.TODAY
    private val days = DemoMonth.days
    private val nights = DemoMonth.nights.take(60)
    private val hours = DemoMonth.hours.filter { it.date == today.minusDays(2).toString() }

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

    /** A page opened for one day shows that day at once, also where the day has no value of the page's own measure. */
    @Test fun aPageOpenedForADayShowsThatDay() {
        val day = today.minusDays(5)
        val noSteps = days.map { if (it.date == day.toString()) it.copy(steps = null) else it }
        composeRule.setContent { MeasureDetailContent(Measure.STEPS, noSteps, nights, today, initialOpen = day) }
        composeRule.onNodeWithTag("detail-day-$day").assertExists()
        composeRule.onNodeWithTag("detail-open-day").assertIsDisplayed()
    }
}
