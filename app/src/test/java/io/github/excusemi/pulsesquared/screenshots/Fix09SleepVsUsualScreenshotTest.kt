package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.ui.sleep.SleepContent
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import java.time.LocalDate
import org.junit.Test
import org.robolectric.annotation.Config

/** #9: last night against the usual of the nights before, on the Sleep tab and Today's sleep card, at 360 dp. Made-up nights. */
@Config(qualifiers = "w360dp-h740dp-420dpi")
class Fix09SleepVsUsualScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 3, 10)

    private fun night(back: Long, total: Int, score: Int): NightRow {
        val d = today.minusDays(back)
        val start = d.minusDays(1).atTime(23, 15)
        return NightRow(d.toString(), score = score, fellAsleep = start.toString(), wokeUp = start.plusMinutes(total + 20L).toString(),
            totalMin = total, deepMin = total / 5, lightMin = total / 2, remMin = total - total / 5 - total / 2, awakeMin = 20, hr = 54, breathing = 14.2f)
    }

    /** Last night 7 h 32, score 84; the nine nights before about 6 h 45, score about 74. */
    private val nights = listOf(night(0, 452, 84)) + (1..9L).map { b -> night(b, 395 + (b * 7 % 30).toInt(), 70 + (b * 3 % 9).toInt()) }

    /** Last night 8 h 10 but a score of 61: more sleep, a lower score. */
    private val mixed = listOf(night(0, 490, 61)) + nights.drop(1)

    /** Only three nights before: no usual yet, nothing said. */
    private val few = nights.take(4)

    private fun todayUi(list: List<NightRow>) = TodayUi(steps = 6420, goal = 8000, distanceKm = 4.7f, kcal = 312, activeMin = 48, hrNow = 64, hrRest = 52, hrMin = 47, hrMax = 131,
        battery = 83, lastNight = list.first(), lastNightVsUsual = io.github.excusemi.pulsesquared.history.SleepVsUsual.of(list, list.first()))
    private val toNight = { composeRule.onNodeWithTag("today-night").performScrollTo(); Unit }

    private fun sleep(name: String, list: List<NightRow> = nights) = snap(name, false) { SleepContent(list, today) }
    private fun todayCard(name: String, list: List<NightRow> = nights) = snap(name, false, before = toNight) { TodayContent(todayUi(list), today = today, layout = io.github.excusemi.pulsesquared.ui.today.TestLayouts.BIG) }

    @Test fun afterSleepEnglish() = sleep("after_sleep_en_360")
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun afterSleepDutch() = sleep("after_sleep_nl_360")
    @Test fun afterTodayEnglish() = todayCard("after_today_en_360")
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun afterTodayDutch() = todayCard("after_today_nl_360")
    @Test fun afterSleepMixedEnglish() = sleep("after_sleep_mixed_en_360", mixed)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun afterTodayMixedDutch() = todayCard("after_today_mixed_nl_360", mixed)
    @Test fun afterSleepFewNightsEnglish() = sleep("after_sleep_few_nights_en_360", few)

}
