package io.github.excusemi.pulsesquared.ui.alarms

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The timer's quick start times: a chip writes its start time through the catalog at once; the current one is selected. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class TimerQuickTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun smart(timer: Int, connected: Boolean = true) =
        CategoryUi(SettingsCatalog.ALARMS, SaverState(shown = mapOf("countdown_timer" to timer)), TestCaps.H5600_PLAIN, connected = connected)

    /** The minutes wheel goes to 60: the full hour has no seconds; below it the seconds stay. */
    @Test fun theFullHourHasNoSeconds() {
        assertEquals(3600, timerWithMinutes(59 * 60 + 30, 60))
        assertEquals(12 * 60 + 30, timerWithMinutes(59 * 60 + 30, 12))
        assertEquals(59 * 60, timerWithMinutes(3600, 59))
        assertEquals(true, 3600 in org.avmedia.gshockapi.io.CountdownTimerCodec.RANGE)
        assertEquals(false, 3601 in org.avmedia.gshockapi.io.CountdownTimerCodec.RANGE)
    }

    @Test fun tenMinutesWrites600() {
        val writes = mutableListOf<Pair<String, Any>>()
        rule.setContent { TimerGroup(smart(300)) { id, v -> writes += id to v } }
        rule.onNodeWithTag(timerQuickTag(5)).assertIsSelected()
        rule.onNodeWithTag(timerQuickTag(10)).performClick()
        assertEquals(listOf("countdown_timer" to 600), writes)
        // The current value's chip writes nothing again, and the wheels' roll to it writes nothing either.
        rule.onNodeWithTag(timerQuickTag(10)).performClick()
        rule.mainClock.advanceTimeBy(3 * TIMER_WRITE_DELAY_MS)
        rule.waitForIdle()
        assertEquals(1, writes.size)
    }

    /** The minutes wheel turned to 10 writes 600 once, after it stopped, not on every row. */
    @Test fun theWheelTurnedToTenWrites600Once() {
        val writes = mutableListOf<Pair<String, Any>>()
        rule.setContent { TimerGroup(smart(300)) { id, v -> writes += id to v } }
        rule.onNodeWithTag(TIMER_MINUTES_TAG).performScrollToIndex(10)
        rule.mainClock.advanceTimeBy(TIMER_WRITE_DELAY_MS + 200)
        rule.waitForIdle()
        assertEquals(listOf("countdown_timer" to 600), writes)
        rule.mainClock.advanceTimeBy(3 * TIMER_WRITE_DELAY_MS)
        rule.waitForIdle()
        assertEquals(1, writes.size)
    }

    /** Both wheels at 0 (0:00, which the watch cannot take): nothing is written; left alone, the watch's value comes back. */
    @Test fun zeroIsNotWrittenAndTheWatchsValueComesBackWhenLeftAlone() {
        val writes = mutableListOf<Pair<String, Any>>()
        rule.setContent { TimerGroup(smart(300)) { id, v -> writes += id to v } }
        rule.onNodeWithTag(TIMER_MINUTES_TAG).performScrollToIndex(0)
        rule.mainClock.advanceTimeBy(TIMER_WRITE_DELAY_MS + 200)
        rule.waitForIdle()
        assertEquals(emptyList<Pair<String, Any>>(), writes)
        rule.mainClock.advanceTimeBy(TIMER_PENDING_IDLE_MS + 200)
        rule.waitForIdle()
        rule.onNodeWithTag(timerQuickTag(5)).assertIsSelected()
        assertEquals(emptyList<Pair<String, Any>>(), writes)
    }

    /** Minutes to 0, then seconds to 30: 0:30 is written, built on the pending 0:00, not on the watch's 5:00. */
    @Test fun aPickAfterZeroBuildsOnThePendingWheels() {
        val writes = mutableListOf<Pair<String, Any>>()
        rule.setContent { TimerGroup(smart(300)) { id, v -> writes += id to v } }
        rule.onNodeWithTag(TIMER_MINUTES_TAG).performScrollToIndex(0)
        rule.mainClock.advanceTimeBy(TIMER_WRITE_DELAY_MS + 200)
        rule.waitForIdle()
        rule.onNodeWithTag(TIMER_SECONDS_TAG).performScrollToIndex(30)
        rule.mainClock.advanceTimeBy(TIMER_WRITE_DELAY_MS + 200)
        rule.waitForIdle()
        assertEquals(listOf("countdown_timer" to 30), writes)
    }

    @Test fun everyChipIsInRange() {
        TIMER_QUICK_MIN.forEach { assert(it * 60 in org.avmedia.gshockapi.io.CountdownTimerCodec.RANGE) }
    }

    /** The Watch tab's Timer row says the start time and opens the Timer page. */
    @Test fun theWatchTabRowOpensTheTimerPage() {
        var opened = 0
        rule.setContent {
            io.github.excusemi.pulsesquared.ui.device.DeviceContent(io.github.excusemi.pulsesquared.ui.device.DeviceUi("CASIO GBX-H5600", 83, true),
                io.github.excusemi.pulsesquared.ui.device.DeviceLinks(timer = { opened++ }), timer = io.github.excusemi.pulsesquared.ui.device.TimerLink(600))
        }
        rule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.device.TIMER_ROW_TAG).performScrollTo().performClick()
        assertEquals(1, opened)
        rule.onNodeWithText("10:00, start it on the watch").assertExists()
    }

    /** The alarms page no longer has the timer: it has its own page. */
    @Test fun theAlarmsPageHasNoTimer() {
        rule.setContent { WatchAlarmsSection(WatchAlarmsUi(smart = smart(600))) }
        rule.onNodeWithTag(timerQuickTag(10)).assertDoesNotExist()
    }

    @Test fun notConnectedTheChipsAreOff() {
        val writes = mutableListOf<Pair<String, Any>>()
        rule.setContent { TimerGroup(smart(600, connected = false)) { id, v -> writes += id to v } }
        rule.onNodeWithTag(timerQuickTag(10)).assertIsNotEnabled()
        assertEquals(emptyList<Pair<String, Any>>(), writes)
    }
}
