package io.github.excusemi.pulsesquared.ui.today

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.Trends
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.detail.DisplayUnits
import io.github.excusemi.pulsesquared.ui.detail.Measure
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Trends cards of day counters average the full days before today, as "Last 7 days" does; today's bar stays. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class TrendAverageTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val today = LocalDate.of(2026, 11, 29)

    // Made-up values: 1,000 to 7,000 steps on the 7 days before today, 100 so far today.
    private val days = (1..7).map { b ->
        DayRow(today.minusDays(b.toLong()).toString(), steps = b * 1000, kcal = 2000 + b * 100, distanceM = b * 1000, activeMin = b * 10)
    } + DayRow(today.toString(), steps = 100, kcal = 300, distanceM = 50, activeMin = 1)

    @Test fun counterAveragesLeaveTodayOut() {
        val stats = Trends.days(days, today, 7) { it.steps }.now!!.average
        assertEquals(4000.0, stats, 0.01)
        assertEquals(stats.toFloat(), MeasureTrend.of(Measure.STEPS, days, emptyList(), today, 7, DisplayUnits()).average!!, 0.01f)
        assertEquals(Trends.days(days, today, 7) { it.kcal }.now!!.average.toFloat(),
            MeasureTrend.of(Measure.ENERGY, days, emptyList(), today, 7, DisplayUnits()).average!!, 0.01f)
        assertEquals(4.0f, MeasureTrend.of(Measure.DISTANCE, days, emptyList(), today, 7, DisplayUnits()).average!!, 0.01f)
        assertEquals(40f, MeasureTrend.of(Measure.ACTIVITY, days, emptyList(), today, 7, DisplayUnits()).average!!, 0.01f)
        // Today's bar is still drawn.
        assertEquals(100f, MeasureTrend.of(Measure.STEPS, days, emptyList(), today, 7, DisplayUnits()).values.last())
    }

    @Test fun aNightlyMeasureKeepsItsOwnPeriod() {
        val nights = (0..6).map { b -> NightRow(today.minusDays(b + 1L).toString(), score = 60 + b) }
        val t = MeasureTrend.of(Measure.SLEEP_SCORE, emptyList(), nights, today, 7, DisplayUnits())
        assertEquals(t.values.filterNotNull().average().toFloat(), t.average!!, 0.01f)
    }

    @Test fun theDetailPageAveragesAsItsCard() {
        val week = io.github.excusemi.pulsesquared.ui.detail.DetailPeriod.of(io.github.excusemi.pulsesquared.ui.detail.DetailRange.WEEK, today)
        for (m in listOf(Measure.STEPS, Measure.ENERGY, Measure.DISTANCE, Measure.ACTIVITY)) {
            assertEquals(m.name, MeasureTrend.of(m, days, emptyList(), today, 7, DisplayUnits()).average!!,
                io.github.excusemi.pulsesquared.ui.detail.DetailModel.average(m, days, emptyList(), week, today)!!, 0.01f)
        }
        // A period before today keeps its own days.
        val before = week.step(-1)
        assertEquals(io.github.excusemi.pulsesquared.ui.detail.DetailModel.average(io.github.excusemi.pulsesquared.ui.detail.DetailModel.values(Measure.STEPS, days, emptyList(), before)),
            io.github.excusemi.pulsesquared.ui.detail.DetailModel.average(Measure.STEPS, days, emptyList(), before, today))
        // The detail page shows the card's 4,000.
        rule.setContent { PulseSquaredTheme { io.github.excusemi.pulsesquared.ui.detail.MeasureDetailContent(Measure.STEPS, days, emptyList(), today, initial = week) } }
        rule.onAllNodesWithText("4,000 avg", substring = true).onFirst().assertExists()
    }

    @Test fun aCustomRangeAveragesItsOwnDaysWithoutToday() {
        val dm = io.github.excusemi.pulsesquared.ui.detail.DetailModel
        // The 3 days up to today: 2,000 and 1,000 before today; not shifted back to 3 full days (3,000 2,000 1,000).
        val three = io.github.excusemi.pulsesquared.ui.detail.DetailPeriod.custom(today.minusDays(2), today)
        assertEquals(1500f, dm.average(Measure.STEPS, days, emptyList(), three, today)!!, 0.01f)
        // A preset of the same days would be: the week stays shifted.
        val week = io.github.excusemi.pulsesquared.ui.detail.DetailPeriod.of(io.github.excusemi.pulsesquared.ui.detail.DetailRange.WEEK, today)
        assertEquals(4000f, dm.average(Measure.STEPS, days, emptyList(), week, today)!!, 0.01f)
        // Today alone: nothing to average, the page says today's value.
        val todayOnly = io.github.excusemi.pulsesquared.ui.detail.DetailPeriod.custom(today, today)
        assertEquals(null, dm.average(Measure.STEPS, days, emptyList(), todayOnly, today))
        rule.setContent { PulseSquaredTheme { io.github.excusemi.pulsesquared.ui.detail.MeasureDetailContent(Measure.STEPS, days, emptyList(), today, initial = todayOnly) } }
        rule.onAllNodesWithText("100 today", substring = true).onFirst().assertExists()
        rule.onNodeWithText("no data").assertDoesNotExist()
    }

    // The first day: only today has a value.
    private val firstDay = listOf(DayRow(today.toString(), steps = 1200, kcal = 300, distanceM = 50, activeMin = 1))

    @Test fun onlyTodaySaysTodayNotNoData() {
        val t = MeasureTrend.of(Measure.STEPS, firstDay, emptyList(), today, 7, DisplayUnits())
        assertEquals(null, t.average)
        assertEquals(1200f, t.todayOnly)
        rule.setContent { PulseSquaredTheme { androidx.compose.foundation.layout.Column {
            StepsTrendCard(firstDay, today, 7)
            MeasureTrendCard(Measure.ENERGY, firstDay, emptyList(), today, 7, "energy-card")
            TrendLinksCard(listOf(Measure.DISTANCE), firstDay, emptyList(), today, 7) {}
        } } }
        rule.onNodeWithText("no data").assertDoesNotExist()
        rule.onNodeWithText("1,200 today").assertExists()
        rule.onAllNodesWithText(" today", substring = true).assertCountEquals(3)
        rule.onNodeWithTag("trend-link-distance").assertExists()
    }

    @Test fun theStepsCardShowsTheSameAverageAsTheStats() {
        rule.setContent { PulseSquaredTheme { StepsTrendCard(days, today, 7) } }
        rule.onNodeWithText("4,000 avg").assertExists()
    }
}
