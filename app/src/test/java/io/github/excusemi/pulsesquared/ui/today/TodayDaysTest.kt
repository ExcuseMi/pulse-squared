package io.github.excusemi.pulsesquared.ui.today

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId

/** Today's arrows on screen: the day's title, what an earlier day leaves out, the way back, midnight. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h6000dp-420dpi")
class TodayDaysTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val zone = ZoneId.systemDefault()
    private val start = LocalDate.of(2026, 11, 30)
    private val first = start.minusDays(4)
    private val days = (0L..4L).map { DayRow(start.minusDays(it).toString(), steps = (1_000 + it * 1_111).toInt(), stepGoal = 6_000, breathingAt = "${start.minusDays(it)}T21:05:00", breathingSec = 300, hrRest = (50 + it).toInt(), hrMin = 45, hrMax = 120) }.filter { it.date != start.minusDays(3).toString() }
    private val nights = listOf(NightRow(start.minusDays(1).toString(), score = 77, fellAsleep = "${start.minusDays(2)}T23:00:00", wokeUp = "${start.minusDays(1)}T06:30:00", totalMin = 430))
    private var day by mutableStateOf<LocalDate?>(null)
    private var today by mutableStateOf(start)
    private var opened = mutableListOf<String>()

    private fun show(layout: StoredLayout? = TodayLayout(TodayCards.ALL.map { listOf(it) })) {
        rule.setContent {
            PulseSquaredTheme {
                val ui = day?.let { PastDayModel.of(StoredDay(it), days, nights, emptyList(), emptyMap(), 6_000, today, today.atTime(20, 0).atZone(zone).toInstant(), zone) }
                    ?: TodayUi(steps = 1_000, goal = 6_000, hrNow = 66, hrNowAtMs = 0, days = days, nights = nights)
                TodayContent(ui, today = today, now = today.atTime(20, 0), nav = TodayDayNav(day, first < (day ?: today), { day = DayPick.step(day, it, first, today) }, { day = null }),
                    layout = layout, onLayout = {}, battery = BatteryNow("w", 5, 0), alarm = TodayAlarm(today.plusDays(1).atTime(7, 0).atZone(zone), today = today),
                    tide = { androidx.compose.material3.Text("tide now") }, onRefresh = { opened += "read" }, bedNow = null, permissions = { androidx.compose.material3.Text("permission now") },
                    onOpenDetail = { opened += it.name }, onOpenDetailOn = { m, d -> opened += "${m.name} $d" }, onOpenNight = { opened += "night $it" }, onOpenSleep = { opened += "sleep" })
            }
        }
    }

    private fun title() = rule.onNodeWithTag("top_bar_title")
    private fun back() = rule.onNodeWithTag("today-day-back")
    private fun forward() = rule.onNodeWithTag("today-day-forward")
    private fun count(text: String) = rule.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().size

    @Test fun theArrowsAndTheWayBack() {
        show()
        title().assertTextEquals("Good evening")
        forward().assertIsNotEnabled()
        back().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        rule.onNodeWithContentDescription("Day before").performClick()
        title().assertTextEquals("Yesterday")
        rule.onNodeWithTag("top_bar_subtitle").assertTextEquals("Sunday, November 29")
        back().performClick()
        title().assertTextEquals("Saturday")
        rule.onNodeWithTag("top_bar_subtitle").assertTextEquals("November 28")
        // Quick taps past the first day stay on it.
        repeat(5) { back().performClick() }
        assertEquals(first, day)
        back().assertIsNotEnabled()
        forward().assertIsEnabled()
        rule.onNodeWithContentDescription("Back to today").performClick()
        title().assertTextEquals("Good evening")
        rule.onNodeWithTag("today-back-to-today").assertDoesNotExist()
    }

    @Test fun nothingOfNowIsOnAnEarlierDay() {
        show()
        assertTrue(count("tide now") == 1 && count("permission now") == 1 && count("Edit Today") > 0)
        back().performClick()
        assertEquals("only the way back says today", 0, rule.onAllNodesWithText("Today").fetchSemanticsNodes().size)
        listOf("tide now", "permission now", "Edit Today", "min ago", "Steps today", "Last night", "66", "Next alarm", "Watch battery", "Last workout", "Not counted").forEach { assertEquals(it, 0, count(it)) }
        assertEquals("the time of day is not a word of an earlier day", 0, rule.onAllNodesWithText("now").fetchSemanticsNodes().size)
        rule.onNodeWithTag("today-hero-steps", useUnmergedTree = true).assertTextEquals("2,111")
        assertTrue("its resting heart rate", count("51") > 0)
        assertEquals("no pull that reads the watch", 0, rule.onAllNodes(androidx.compose.ui.test.hasTestTag("pull-to-refresh")).fetchSemanticsNodes().size)
    }

    @Test fun aDayWithoutDataSaysSo() {
        show()
        repeat(3) { back().performClick() }
        assertEquals(start.minusDays(3), day)
        assertEquals("nothing of the days after it", 0, count("3,222") + count("2,111") + count("1,000"))
        assertTrue(count("No data for this day.") >= 2)
        assertEquals(1, count("No workout this day"))
        assertEquals(1, count("Nothing on this day"))
        rule.onNodeWithTag("roomy-card:steps").assertIsDisplayed()
    }

    @Test fun aTapOpensThePageAtThatDay() {
        show()
        back().performClick()
        rule.onNodeWithTag("today-hero").performClick()
        rule.onNodeWithTag("today-heart").performClick()
        rule.onNodeWithTag("today-night").performClick()
        assertEquals(listOf("STEPS 2026-11-29", "HEART 2026-11-29", "night 2026-11-29"), opened)
    }

    @Test fun atMidnightTodayMovesOnAndAnEarlierDayStays() {
        show()
        today = start.plusDays(1)
        rule.onNodeWithTag("top_bar_subtitle").assertTextEquals("Tuesday, December 1")
        back().performClick()
        assertEquals(start, day)
        title().assertTextEquals("Yesterday")
        today = start.plusDays(2)
        title().assertTextEquals("Monday")
        assertEquals(start, day)
    }
}
