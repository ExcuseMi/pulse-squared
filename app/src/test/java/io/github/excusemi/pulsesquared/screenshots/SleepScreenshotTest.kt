package io.github.excusemi.pulsesquared.screenshots

import java.time.LocalDate
import java.time.LocalDateTime
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.ui.sleep.SleepContent
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.pinch
import org.junit.Test

/** The Sleep tab's hypnogram: a normal night, a night with many short wake-ups, a short night; and a week with a night missing. */
class SleepScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 3, 10)

    /** A night from [stages] (minute, stage) starting at [start]; the totals are the timeline's own. */
    private fun night(date: LocalDate, start: LocalDateTime, length: Int, stages: List<Pair<Int, String>>, score: Int): NightRow {
        val ends = stages.map { it.first }.drop(1) + length
        val mins = stages.zip(ends).groupBy({ it.first.second }, { it.second - it.first.first }).mapValues { it.value.sum() }
        return NightRow(date.toString(), score = score, fellAsleep = start.toString(), wokeUp = start.plusMinutes(length.toLong()).toString(),
            totalMin = length - (mins["awake"] ?: 0), deepMin = mins["deep"] ?: 0, lightMin = mins["light"] ?: 0, remMin = mins["rem"] ?: 0,
            awakeMin = mins["awake"] ?: 0, hr = 54, breathing = 14.2f,
            stages = stages.joinToString("\n") { (m, s) -> "${start.plusMinutes(m.toLong())},$s" })
    }

    private val normalStages = listOf(0 to "light", 25 to "deep", 80 to "light", 150 to "rem", 175 to "light", 260 to "deep", 300 to "awake",
        305 to "light", 380 to "rem", 420 to "light")
    private val wakeUps = (0 until 14).flatMap { i -> listOf(i * 30 to (if (i % 3 == 0) "deep" else if (i % 3 == 1) "light" else "rem"), i * 30 + 27 to "awake") }
    private val shortStages = listOf(0 to "light", 20 to "deep", 65 to "light", 100 to "rem", 120 to "light")

    private fun week(first: NightRow): List<NightRow> = listOf(first) + (1..6).filter { it != 3 }.map { b ->
        val d = today.minusDays(b.toLong())
        night(d, d.minusDays(1).atTime(23, 20), 430 - b * 15, normalStages, 70 + b)
    }

    private val normal = night(today, today.minusDays(1).atTime(23, 12), 452, normalStages, 78)
    private val restless = night(today, today.minusDays(1).atTime(22, 50), 420, wakeUps, 52)
    private val short = night(today, today.atTime(3, 40), 150, shortStages, 41)

    /** A made-up night (01:41 to 07:29, 5 h 14, score 58): the chart shows. */
    private val sample = io.github.excusemi.pulsesquared.history.SampleNight.night

    @Test fun sampleLight() = snap("sleep_sample_night", false) { SleepContent(week(sample), LocalDate.parse(sample.date)) }
    @Test fun sampleDark() = snap("sleep_sample_night", true) { SleepContent(week(sample), LocalDate.parse(sample.date)) }

    /** A timeline a little off the totals: still drawn, one short line under it. */
    @Test fun offLight() = snap("sleep_sample_night_off", false) { SleepContent(week(sample.copy(deepMin = 80, lightMin = 170)), LocalDate.parse(sample.date)) }

    @Test fun normalLight() = snap("sleep_normal", false) { SleepContent(week(normal), today) }
    @Test fun normalDark() = snap("sleep_normal", true) { SleepContent(week(normal), today) }
    @Test fun wakeUpsLight() = snap("sleep_wakeups", false) { SleepContent(week(restless), today) }
    @Test fun wakeUpsDark() = snap("sleep_wakeups", true) { SleepContent(week(restless), today) }
    @Test fun shortLight() = snap("sleep_short", false) { SleepContent(week(short), today) }
    @Test fun shortDark() = snap("sleep_short", true) { SleepContent(week(short), today) }

    /**
     * The sample night with its heart rate: a value per 2 minutes from before falling asleep to after waking up (only
     * the night's own are drawn), none from 04:10 to 04:30 (the line stays open there).
     */
    private val sampleHeart: List<io.github.excusemi.pulsesquared.history.HrSlotRow> = (70 until 470 step 2).filter { it !in 250 until 270 }.map { m ->
        val wave = 6 * kotlin.math.sin(m / 28.0) + 3 * kotlin.math.sin(m / 7.0)
        io.github.excusemi.pulsesquared.history.HrSlotRow(sample.date, m, (if (m < 101 || m >= 449) 68 else 54 - (m - 101) / 60) + wave.toInt())
    }

    @androidx.compose.runtime.Composable private fun WithHeart() = SleepContent(week(sample), LocalDate.parse(sample.date), heartRate = { n -> if (n.date == sample.date) sampleHeart else emptyList() })

    @Test fun heartLight() = snap("sleep_heart", false) { WithHeart() }
    @Test fun heartDark() = snap("sleep_heart", true) { WithHeart() }

    /** A restless timeline of 3 h 53 in bed with one- and two-minute blips (drawn as blocks): 75-minute cycles. */
    private val noisy: List<Pair<Int, String>> = (0 until 3).flatMap { k ->
        listOf(0 to "light", 25 to "awake", 26 to "light", 38 to "rem", 40 to "light", 48 to "deep", 58 to "awake", 60 to "rem").map { (m, s) -> k * 75 + m to s }
    } + (225 to "light")

    /**
     * Nights side by side, like a real week: a short restless night of 3 h 44 (the one shown above), a night of
     * 5 h 22, a night with no data (left out), one with only totals, and two ordinary nights. Made-up values.
     */
    private val compareWeek: List<NightRow> = listOf(
        night(today, today.atTime(3, 20), 233, noisy, 52),
        night(today.minusDays(1), today.minusDays(1).atTime(0, 40), 340, shortStages + (150 to "light") + (220 to "rem") + (260 to "light") + (322 to "awake"), 54),
        NightRow(today.minusDays(2).toString(), fellAsleep = today.minusDays(2).atTime(1, 0).toString(), wokeUp = today.minusDays(2).atTime(6, 0).toString()),
        night(today.minusDays(3), today.minusDays(4).atTime(23, 45), 440, normalStages, 74).copy(stages = null),
        night(today.minusDays(5), today.minusDays(6).atTime(22, 40), 420, wakeUps, 61),
        night(today.minusDays(6), today.minusDays(7).atTime(23, 5), 465, normalStages, 82),
    )

    @androidx.compose.runtime.Composable private fun Compare() = androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(16.dp)) {
        io.github.excusemi.pulsesquared.ui.sleep.SleepCompareCard(compareWeek, today, 7, opened = today.toString()) {}
    }

    @Test fun compareLight() = snap("sleep_compare", false) { Compare() }
    @Test fun compareDark() = snap("sleep_compare", true) { Compare() }

    /** The whole tab scrolled to the comparison, under the last night's card. */
    @Test fun compareInTabLight() = snap("sleep_compare_tab", false, before = {
        composeRule.onNodeWithTag("sleep-compare").performScrollTo()
        composeRule.waitForIdle()
    }) { SleepContent(compareWeek, today) }

    /**
     * A Saturday at 19:45: nights 02:47 to 07:59 Saturday and 04:31 to 10:02 Thursday morning,
     * named and placed by their evening (Friday 27 and Wednesday 25); Saturday has no night yet. Made-up stages.
     */
    private val saturday = LocalDate.of(2026, 11, 28)
    private val sampleWeek = listOf(
        night(saturday, saturday.atTime(2, 47), 312, normalStages.filter { it.first < 312 }, 61),
        night(saturday.minusDays(2), saturday.minusDays(2).atTime(4, 31), 331, normalStages.filter { it.first < 331 }, 66),
    )

    @Test fun eveningsLight() = snap("sleep_evenings", false, before = {
        composeRule.onNodeWithTag("sleep-compare").performScrollTo()
        composeRule.waitForIdle()
    }) { SleepContent(sampleWeek, saturday) }
    @Test fun eveningsDark() = snap("sleep_evenings", true, before = {
        composeRule.onNodeWithTag("sleep-compare").performScrollTo()
        composeRule.waitForIdle()
    }) { SleepContent(sampleWeek, saturday) }

    /** The top of the tab: the restless short night's stage chart reads as blocks. */
    @Test fun restlessTopLight() = snap("sleep_restless", false) { SleepContent(compareWeek, today) }
    @Test fun restlessTopDark() = snap("sleep_restless", true) { SleepContent(compareWeek, today) }

    /** A tap on the chart: the moment's time, stage and heart rate in the label above it. */
    @Test fun heartTappedLight() = snap("sleep_heart_tapped", false, before = {
        composeRule.onNodeWithTag("sleep-chart").performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.19f, height * 0.5f)) }
        composeRule.waitForIdle()
    }) { WithHeart() }

    /** Pinched out on the night, then a tap: the hours closer together, the moment's label still there, "Show all" under it. */
    @Test fun zoomedLight() = snap("sleep_zoomed", false, before = {
        composeRule.onNodeWithTag("sleep-chart").performTouchInput {
            pinch(center - androidx.compose.ui.geometry.Offset(30f, 0f), center - androidx.compose.ui.geometry.Offset(width * 0.45f, 0f),
                center + androidx.compose.ui.geometry.Offset(30f, 0f), center + androidx.compose.ui.geometry.Offset(width * 0.45f, 0f), 400)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sleep-chart").performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.4f, height * 0.5f)) }
        // The tap waits for a second one (a double tap shows all) before it picks.
        composeRule.mainClock.advanceTimeBy(500)
        composeRule.waitForIdle()
    }) { WithHeart() }

    /** The sample night with the whole recovery detail and the three tips of the day. Made-up values. */
    private val recovered = sample.copy(rechargeStatus = 5, rechargeLevel = 62, ansCharge = 3.47f, ansFeedback = 4, hrBaseline = 57, beatMs = 1093,
        beatBaselineMs = 1046, hrv = 41, hrvBaseline = 38, breathingBaseline = 14.8f, sleepFeedback = 2, tipSleep = 2, tipExercise = 46, tipVitality = 28)
    private val toRecovery = { composeRule.onNodeWithTag("sleep-recovery").performScrollTo(); composeRule.waitForIdle(); Unit }

    @Test fun recoveryLight() = snap("sleep_recovery", false, before = toRecovery) { SleepContent(week(recovered), LocalDate.parse(sample.date)) }
    @Test fun recoveryDark() = snap("sleep_recovery", true, before = toRecovery) { SleepContent(week(recovered), LocalDate.parse(sample.date)) }
    @Test @org.robolectric.annotation.Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun recoveryDutchNarrow() =
        snap("sleep_recovery_nl_360", false, before = toRecovery) { SleepContent(week(recovered), LocalDate.parse(sample.date)) }
    @Test @org.robolectric.annotation.Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun recoveryDutchNarrowDark() =
        snap("sleep_recovery_nl_360", true, before = toRecovery) { SleepContent(week(recovered), LocalDate.parse(sample.date)) }
    /** Only a part of it: a status and a negative charge, no tips. */
    @Test fun recoveryPartLight() = snap("sleep_recovery_part", false, before = toRecovery) {
        SleepContent(week(sample.copy(rechargeStatus = 2, ansCharge = -6.81f, ansFeedback = 1)), LocalDate.parse(sample.date))
    }
}
