package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import io.github.excusemi.pulsesquared.history.HrDayRange
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.Spo2Row
import io.github.excusemi.pulsesquared.ui.design.LocalCompactHeight
import io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad
import io.github.excusemi.pulsesquared.ui.today.PastDayModel
import io.github.excusemi.pulsesquared.ui.today.StoredDay
import io.github.excusemi.pulsesquared.ui.today.TestLayouts
import io.github.excusemi.pulsesquared.ui.today.TodayCards
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayDayNav
import io.github.excusemi.pulsesquared.ui.today.TodayLayout
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import org.junit.Test
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Today on an earlier day (made-up data). */
@Config(qualifiers = "w412dp-h2400dp-420dpi")
class TodayDaysScreenshotTest : ScreenshotTest() {
    private val today = DemoMonth.TODAY
    private val zone = java.time.ZoneId.systemDefault()
    private val hourSum = DemoMonth.hours.groupBy { it.date }.mapValues { (_, h) -> h.sumOf { it.steps ?: 0 } }
    private val days = DemoMonth.days.map { it.copy(stepGoal = 6500, steps = hourSum[it.date] ?: it.steps, cardioFeedback = it.cardioRatio?.let { 3 }, cardioStrain = it.cardioRatio?.let { r -> (r * 400).toInt() },
        cardioTolerance = it.cardioRatio?.let { 400 }, breathingAt = "${it.date}T21:05:00", breathingSec = 300, breathingOptimalSec = 120, breathingVeryGoodSec = 90, breathingGoodSec = 60) }
    private val ranges = days.associate { d -> d.date to HrDayRange(d.date, (d.hrRest ?: 55) - 4, d.hrMax ?: 140, 70.0) }

    private fun stored(day: LocalDate) = StoredDay(day, DemoMonth.hours,
        (DemoMonth.slots.map { it.time.hour * 60 + it.time.minute to it.bpm } + (1180 until 1440 step 2).map { it to 62 + it % 7 }).map { (m, v) -> HrSlotRow(day.toString(), m, v) },
        listOf(Spo2Row("${day}T03:12:00", day.toString(), 97)))

    private fun past(day: LocalDate) = PastDayModel.of(stored(day), days, DemoMonth.nights, DemoMonth.workoutsHere(), ranges, 6500, today, DemoMonth.HERE, zone)

    @Composable
    private fun page(day: LocalDate?, ui: TodayUi, layout: TodayLayout? = null) = TodayContent(ui, today = today, now = DemoMonth.NOW, layout = layout, onLayout = {},
        nav = TodayDayNav(day, true, {}, {}), readiness = { ReadinessLoad.Done(null) }, readinessOn = true)

    private val yesterday = today.minusDays(1)
    private val thursday = today.minusDays(4)
    private val able = TodayCards.ALL.filter { it !in TodayCards.FULL_ONLY && it !in TodayCards.NOW_ONLY }
    private fun inRowsOf(n: Int) = TodayLayout(able.chunked(n) + (TodayCards.FULL_ONLY + TodayCards.NOW_ONLY).map { listOf(it) }, TodayCards.FULL_ONLY)
    private val todayUi = TodayUi(steps = 4_812, goal = 6_500, distanceKm = 3.4f, kcal = 1_620, activeMin = 38, days = days, nights = DemoMonth.nights, lastNight = DemoMonth.nights.first())

    @Test fun yesterdayLight() = snap("days_yesterday", false) { page(yesterday, past(yesterday)) }
    @Test fun yesterdayDark() = snap("days_yesterday", true) { page(yesterday, past(yesterday)) }
    @Test @Config(qualifiers = "de-w360dp-h2600dp-420dpi") fun germanNarrow() = snap("days_thursday_de_360", false) { page(thursday, past(thursday)) }
    @Test @Config(qualifiers = "nl-w360dp-h3400dp-420dpi", fontScale = 1.5f) fun dutchLarge() = snap("days_thursday_nl_large", true) { page(thursday, past(thursday)) }
    @Test @Config(qualifiers = "w412dp-h5600dp-420dpi") fun allBig() = snap("days_all_big", false) { page(yesterday, past(yesterday), TestLayouts.BIG.copy(hidden = emptySet())) }
    @Test @Config(qualifiers = "de-w360dp-h2400dp-420dpi") fun allSmall() = snap("days_all_small_de", true) { page(thursday, past(thursday), inRowsOf(3)) }
    @Test @Config(qualifiers = "w412dp-h2400dp-420dpi") fun allHalf() = snap("days_all_half", false) { page(yesterday, past(yesterday), inRowsOf(2)) }
    @Test fun noData() = snap("days_no_data", false) {
        val day = LocalDate.parse(days.minOf { it.date }).minusDays(1)
        page(day, PastDayModel.of(StoredDay(day), days, emptyList(), emptyList(), emptyMap(), 6500, today, DemoMonth.HERE, zone))
    }
    @Test @Config(qualifiers = "w412dp-h915dp-420dpi") fun todayHeader() = snap("days_today", false) { page(null, todayUi) }
    @Test @Config(qualifiers = "w891dp-h412dp-420dpi") fun landscape() = snap("days_landscape", false) {
        androidx.compose.runtime.CompositionLocalProvider(LocalCompactHeight provides true) { page(thursday, past(thursday)) }
    }
}
