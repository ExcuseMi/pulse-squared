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
import java.time.LocalDate
import java.time.ZoneOffset
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutSampleRow
import io.github.excusemi.pulsesquared.history.WorkoutStats
import io.github.excusemi.pulsesquared.ui.stats.CardioLoadRow
import io.github.excusemi.pulsesquared.ui.stats.ZoneBar
import io.github.excusemi.pulsesquared.ui.stats.SleepRhythmCard
import io.github.excusemi.pulsesquared.ui.stats.StepGoalLine
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.stats.TrendsCard
import io.github.excusemi.pulsesquared.ui.stats.WorkoutTotalsCard
import org.junit.Test
import org.robolectric.annotation.Config

/** The statistics cards, each with enough data and with too little: Today, Sleep, Workouts and one workout. */
class StatsScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 11, 24)
    private val now = 1_764_000_000_000L

    private val days = (0 until 45).map { b ->
        DayRow(
            today.minusDays(b.toLong()).toString(), steps = if (b == 4 || b == 20) null else 5200 + (b * 1373) % 6100, distanceM = 3600 + (b * 911) % 4200,
            kcal = 280 + (b * 37) % 190, activeMin = 35 + (b * 13) % 40, hrRest = 52 + (b / 9) % 4,
            cardioRatio = 0.8f + (b % 7) * 0.08f, cardioStrain = 70 + b % 30, cardioTolerance = 81, cardioFeedback = 3,
        )
    }
    private val hours = (1..30).flatMap { b -> (6..22).map { h -> HourRow(today.minusDays(b.toLong()).toString(), h, 150 + (h * 97 + b * 31) % 500 + if (h == 8 || h == 17) 900 else 0) } }
    private val nights = (0 until 14).filter { it != 3 }.map { b ->
        val d = today.minusDays(b.toLong())
        NightRow(d.toString(), score = 68 + (b * 5) % 22, fellAsleep = "${d.minusDays(1)}T23:${10 + (b * 11) % 45}:00", wokeUp = "${d}T07:${(b * 7) % 30 + 10}:00", totalMin = 400 + (b * 17) % 60)
    }
    private fun workout(daysAgo: Int, sport: Int, sec: Int, km: Double?, pace: Int?, hrMax: Int) =
        WorkoutRow(now - daysAgo * 86_400_000L, sport, org.avmedia.gshockapi.model.WorkoutSports.name(sport), totalSec = sec, distance = km, avgPace = pace, hrMax = hrMax, hrAvg = hrMax - 25, kcal = 300)
    private val workouts = listOf(
        workout(1, 1, 1810, 5.2, 348, 176), workout(4, 1, 3120, 10.0, 312, 184), workout(9, 8, 5400, 32.4, null, 158), workout(16, 5, 4200, 5.9, 712, 121),
        workout(33, 1, 1500, 4.1, 366, 171), workout(40, 11, 2700, null, null, 149), workout(52, 1, 2400, 7.0, 343, 180),
    )
    private val samples = (0 until 180).map { i -> WorkoutSampleRow(1, 1, i, elapsedSec = i * 10, hr = (105 + 70 * kotlin.math.sin(i / 57.0) + (i % 9)).toInt(), paused = i in 90..95) }

    @Composable
    private fun Page(content: @Composable () -> Unit) =
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }

    @Composable
    private fun TodayCards(d: List<DayRow>, h: List<HourRow>, length: Int = 7) = Page {
        SwCard { CardioLoadRow(d, today) }
        TrendsCard(d, today, length)
        SwCard { StepGoalLine(d, today, 8000) }
    }

    @Composable
    private fun Sleep(n: List<NightRow>) = Page { SleepRhythmCard(n, today, 7) }

    @Composable
    private fun Workouts(w: List<WorkoutRow>, nowMs: Long = now) = Page {
        io.github.excusemi.pulsesquared.ui.activities.WorkoutRecordsCard(w, false, java.time.ZoneOffset.UTC) {}
        WorkoutTotalsCard(w, false, nowMs)
    }

    @Composable
    private fun Zones() = Page {
        ZoneBar(WorkoutStats.heartRanges(samples, io.github.excusemi.pulsesquared.zones.HeartZones.zones(186, io.github.excusemi.pulsesquared.zones.MaxSource.WATCH, io.github.excusemi.pulsesquared.zones.ZoneMethod.PERCENT_MAX, null))!!)
        ZoneBar(WorkoutStats.heartRanges(samples, null)!!)
    }

    @Test fun todayLightAndDark() = snapBoth("stats_today") { TodayCards(days, hours) }
    @Test fun todayMonthLight() = snap("stats_today_month", false) { TodayCards(days, hours, 30) }
    @Test @Config(qualifiers = "+nl") fun todayDutch() = snap("stats_today_nl", false) { TodayCards(days, hours) }
    // Three days of history: every trend says what it needs, the hours too; the goal card has its first numbers.
    @Test fun todayLittleLight() = snap("stats_today_little", false) { TodayCards(days.take(3).map { it.copy(cardioRatio = null) }, hours.take(20)) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi", fontScale = 1.3f) fun todayDutchLarge() = snap("stats_today_nl_large", false) { TodayCards(days, hours) }
    /** The cardio load row alone: overreaching at a high status (today), and productive at 1.3 of yesterday. */
    @Composable
    private fun Cardio() = Page {
        SwCard { CardioLoadRow(listOf(DayRow(today.toString(), cardioRatio = 9.99f, cardioFeedback = 4, cardioStrain = 410, cardioTolerance = 120)), today) }
        SwCard { CardioLoadRow(listOf(DayRow(today.minusDays(1).toString(), cardioRatio = 1.26f, cardioFeedback = 3, cardioStrain = 320, cardioTolerance = 290)), today) }
    }
    @Test fun cardio() = snapBoth("stats_cardio") { Cardio() }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun cardioDutchNarrow() = snapBoth("stats_cardio_nl_360") { Cardio() }
    @Test fun sleep() = snapBoth("stats_sleep") { Sleep(nights) }
    @Test @Config(qualifiers = "+nl") fun sleepDutch() = snap("stats_sleep_nl", false) { Sleep(nights) }
    @Test fun sleepLittleLight() = snap("stats_sleep_little", false) { Sleep(nights.take(3)) }
    // Six nights, none in the week before: no change to show.
    @Test fun sleepNoChangeLight() = snap("stats_sleep_no_change", false) { Sleep(nights.take(6)) }

    /** The right edge of each row's value in the Sleep rhythm card: the second text of every row with two or more. */
    private fun valueEdges(): List<Float> {
        val inCard = androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("sleep-rhythm")) and androidx.compose.ui.test.hasText("", substring = true)
        val nodes = composeRule.onAllNodes(inCard, useUnmergedTree = true).fetchSemanticsNodes()
        // A row: the texts whose middles are within a few pixels of each other.
        val rows = mutableListOf<MutableList<androidx.compose.ui.semantics.SemanticsNode>>()
        for (n in nodes.sortedBy { it.boundsInRoot.center.y }) {
            if (rows.isNotEmpty() && n.boundsInRoot.center.y - rows.last().last().boundsInRoot.center.y < 6f) rows.last() += n else rows += mutableListOf(n)
        }
        return rows.filter { it.size >= 2 }.map { row -> row.sortedBy { it.boundsInRoot.left }[1].boundsInRoot.right }
    }

    @Test fun theSleepRhythmValuesStandInOneColumnAtTheEdgeWithNoChangeToShow() {
        composeRule.setContent { Sleep(nights.take(6)) }
        val edges = valueEdges()
        org.junit.Assert.assertEquals(6, edges.size)
        org.junit.Assert.assertEquals(edges.toString(), 1, edges.map { kotlin.math.round(it) }.distinct().size)
        val card = composeRule.onNode(androidx.compose.ui.test.hasTestTag("sleep-rhythm")).fetchSemanticsNode().boundsInRoot.right
        org.junit.Assert.assertTrue("$edges in $card", card - edges.first() < 64f)
    }

    @Test fun theSleepRhythmValuesStandInOneColumnBesideAChange() {
        composeRule.setContent { Sleep(nights) }
        val edges = valueEdges()
        org.junit.Assert.assertEquals(6, edges.size)
        org.junit.Assert.assertEquals(edges.toString(), 1, edges.map { kotlin.math.round(it) }.distinct().size)
    }

    private val demoWorkouts = DemoMonth.workouts.map { it.workout }
    @Test fun workoutsLightAndDark() = snapBoth("stats_workouts") { Workouts(demoWorkouts, DemoMonth.NOW_MS) }
    @Test @Config(qualifiers = "+nl") fun workoutsDutch() = snap("stats_workouts_nl", false) { Workouts(workouts) }
    @Test fun workoutsOneLight() = snap("stats_workouts_one", false) { Workouts(workouts.take(1)) }
    @Test fun zones() = snapBoth("stats_zones") { Zones() }
    @Test @Config(qualifiers = "+nl") fun zonesDutch() = snap("stats_zones_nl", false) { Zones() }
}
