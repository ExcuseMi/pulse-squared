package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.ui.sleep.SleepContent
import io.github.excusemi.pulsesquared.wakeup.OutOfBedDay
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Out of bed after the alarm on the Sleep tab: the row on last night's card and the trend over the alarm mornings, at
 * 360 dp. Made-up nights and mornings (weekdays only, one morning not seen).
 */
@Config(qualifiers = "w360dp-h740dp-420dpi")
class OutOfBedScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 12, 10)
    private val zone = ZoneId.systemDefault()

    private fun night(back: Long): NightRow {
        val d = today.minusDays(back)
        val start = d.minusDays(1).atTime(23, 40)
        val total = 430 - (back * 11 % 50).toInt()
        return NightRow(d.toString(), score = 72 + (back * 5 % 15).toInt(), fellAsleep = start.toString(), wokeUp = start.plusMinutes(total + 25L).toString(),
            totalMin = total, deepMin = total / 5, lightMin = total / 2, remMin = total - total / 5 - total / 2, awakeMin = 25, hr = 55, breathing = 14.0f)
    }

    private val nights = (0..13L).map(::night)

    /** The last 30 weekday mornings, alarm 08:00: 10 to 55 min to out of bed, one not seen; today 55 min after 2 snoozes. */
    private val days = generateSequence(today) { it.minusDays(1) }.filter { it.dayOfWeek.value <= 5 }.take(30).mapIndexed { i, d ->
        val alarm = d.atTime(8, 0).atZone(zone).toInstant()
        val minutes = if (i == 0) 55L else 10L + (i * 17 % 40)
        OutOfBedDay(alarm, alarm, snoozes = if (i == 0) 2 else i % 3, off = alarm.plusSeconds(60L * minutes / 2),
            out = if (i == 7) null else alarm.plusSeconds(60 * minutes), steps = 71)
    }.toList()

    private val toTrend = { composeRule.onNodeWithTag("sleep-out-of-bed-trend").performScrollTo(); Unit }

    private fun card(name: String) = snap(name, false) { SleepContent(nights, today, outOfBed = days) }
    private fun trend(name: String) = snap(name, false, before = toTrend) { SleepContent(nights, today, outOfBed = days) }

    @Test fun cardEnglish() = card("out_of_bed_card_en_360")
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun cardDutch() = card("out_of_bed_card_nl_360")
    @Test fun trendEnglish() = trend("out_of_bed_trend_en_360")
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun trendDutch() = trend("out_of_bed_trend_nl_360")
}
