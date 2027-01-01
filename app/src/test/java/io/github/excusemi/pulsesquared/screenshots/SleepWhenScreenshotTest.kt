package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.ui.sleep.SleepCompareCard
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** The nights card's second view, "When": each night from falling asleep to waking up by the clock. Made-up nights. */
class SleepWhenScreenshotTest : ScreenshotTest() {
    private val today = DemoMonth.TODAY
    private fun night(back: Long, asleepH: Int, asleepM: Int, minutes: Int): NightRow {
        val morning = today.minusDays(back)
        val a = if (asleepH >= 12) morning.minusDays(1).atTime(asleepH, asleepM) else morning.atTime(asleepH, asleepM)
        return NightRow(morning.toString(), fellAsleep = a.toString(), wokeUp = a.plusMinutes(minutes.toLong()).toString(), totalMin = minutes - 20, deepMin = 70, lightMin = minutes - 180, remMin = 90, score = 60 + (back % 5).toInt() * 4)
    }
    /** A week with a late night, an early one and an evening without a night. */
    private val week = listOf(night(0, 23, 20, 455), night(1, 1, 50, 380), night(2, 23, 5, 470), night(4, 21, 15, 520), night(5, 23, 40, 430), night(6, 23, 10, 460))
    private val month = (0L until 30L).filter { it % 9 != 3L }.map { b -> night(b, if (b % 6 == 1L) 0 else 23, listOf(10, 35, 50, 5, 25)[(b % 5).toInt()], 400 + (b % 4).toInt() * 25) }
    private val few = listOf(night(0, 23, 20, 455), night(3, 0, 30, 400))

    @Composable private fun Card(nights: List<NightRow>, days: Int, byClock: Boolean, cap: Int? = null) {
        var opened by remember { mutableStateOf(nights.first().date) }
        Column(Modifier.padding(16.dp)) { SleepCompareCard(nights, today, days, opened = opened, cap = cap) { opened = it } }
    }
    private val toWhen = { composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.sleep_nights_when)).performClick(); composeRule.waitForIdle() }

    @Test fun weekWhen() = snapBoth("sleep_when_week", before = toWhen) { Card(week, 7, true) }
    @Test fun weekHowLong() = snapBoth("sleep_when_week_how_long") { Card(week, 7, false) }
    @Test @Config(qualifiers = "+nl") fun weekWhenDutch() = snapBoth("sleep_when_week_nl", before = toWhen) { Card(week, 7, true) }
    @Test @Config(qualifiers = "+de") fun weekWhenGerman() = snap("sleep_when_week_de", false, before = toWhen) { Card(week, 7, true) }
    @Test fun monthWhen() = snapBoth("sleep_when_month", before = toWhen) { Card(month, 30, true, cap = 10) }
    @Test @Config(qualifiers = "+nl") fun monthWhenDutch() = snap("sleep_when_month_nl", false, before = toWhen) { Card(month, 30, true, cap = 10) }
    @Test fun fewNightsWhen() = snapBoth("sleep_when_few", before = toWhen) { Card(few, 7, true) }
    /** Nights without their times: there is nothing to place by the clock, so no choice; the card as before. */
    @Test fun noTimes() = snapBoth("sleep_when_none") { Card(listOf(NightRow(today.toString(), totalMin = 410, score = 70), NightRow(today.minusDays(1).toString(), totalMin = 380)), 7, false) }

    @Test fun howLongIsTheDefaultAndATapOnANightOpensItInBothViews() {
        var opened = ""
        composeRule.setContent { Column { SleepCompareCard(week, today, 7, opened = week.first().date) { opened = it } } }
        composeRule.onNodeWithTag("sleep-when").assertDoesNotExist()
        composeRule.onNodeWithTag("compare-${week[1].date}").assertExists()
        composeRule.onNodeWithText("When").performClick()
        composeRule.onNodeWithTag("sleep-when").assertExists()
        composeRule.onNodeWithTag("compare-${week[1].date}").assertDoesNotExist()
        // The opened night stays the chosen one; an evening without a night is there, empty, and opens nothing.
        composeRule.onNodeWithTag("when-${today.minusDays(1)}").assertIsSelected()
        composeRule.onNodeWithTag("when-${today.minusDays(4)}").assertExists()
        composeRule.onNodeWithTag("when-${today.minusDays(2)}").performClick()
        assertEquals(week[1].date, opened)
        composeRule.onNodeWithText("The lines: you usually fall asleep around 11:15 PM and wake up around 6:55 AM.").assertExists()
        composeRule.onNodeWithText("How long").performClick()
        composeRule.onNodeWithTag("sleep-when").assertDoesNotExist()
    }
}
