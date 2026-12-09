package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.workoutscreens.WorkoutScreens
import io.github.excusemi.pulsesquared.workoutscreens.WorkoutScreensGroups
import io.github.excusemi.pulsesquared.workoutscreens.WorkoutScreensUi
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The screens of a workout on a GBX-H5600: Running with its items as the watch sent them (0x4E) and a screen list of the
 * layout (0x58: measurement screens 1 to 3 and heart rate), the interval timer (no measurement screens), a watch that did
 * not send its screen list, and one never read.
 */
class WorkoutScreensScreenshotTest : ScreenshotTest() {
    private val nowMs = ZonedDateTime.of(2026, 12, 5, 9, 20, 0, 0, ZoneId.of("Europe/Brussels")).toInstant().toEpochMilli()

    private val running = WorkoutScreensUi(
        activity = 1, readAtMs = nowMs - 60_000L, nowMs = nowMs,
        onWatch = WorkoutScreens.Screens(listOf(1, 2, 3, 5), listOf(listOf(1, 2, 0), listOf(6, 3, 0), listOf(4, 5, 0))),
    )
    private val interval = WorkoutScreensUi(activity = 0x0E, readAtMs = nowMs - 60_000L, nowMs = nowMs, onWatch = WorkoutScreens.Screens(listOf(0x0B, 5), null))
    private val noList = WorkoutScreensUi(activity = 6, readAtMs = nowMs - 60_000L, nowMs = nowMs,
        onWatch = WorkoutScreens.Screens(null, listOf(listOf(1, 0x0B, 0), listOf(0, 0, 0), listOf(0, 0, 0))))
    private val waiting = running.copy(waiting = WorkoutScreens.Screens(listOf(1, 5), running.onWatch!!.items))
    private val notRead = WorkoutScreensUi(activity = 2, nowMs = nowMs)

    @Composable private fun Page(ui: WorkoutScreensUi, title: String = "Running") = SwScreen(title, onBack = {}) { WorkoutScreensGroups(ui) }

    @Test fun runningLight() = snap("workout_screens_running", false) { Page(running) }
    @Test fun runningDark() = snap("workout_screens_running", true) { Page(running) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun runningDutch() = snap("workout_screens_running_nl_360", false) { Page(running, "Hardlopen") }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun runningDutchDark() = snap("workout_screens_running_nl_360", true) { Page(running, "Hardlopen") }
    /** Off screens stay in their own place between the on ones: the watch's own order. */
    @Test fun orderLight() = snap("workout_screens_order", false) {
        Page(running.copy(onWatch = running.onWatch!!.copy(screens = listOf(1, 2, 5, 4))))
    }
    @Test fun waitingLight() = snap("workout_screens_waiting", false) { Page(waiting) }
    @Test fun intervalLight() = snap("workout_screens_interval", false) { Page(interval, "Interval timer") }
    @Test fun noListLight() = snap("workout_screens_no_list", false) { Page(noList, "Gym workout") }
    @Test fun notReadLight() = snap("workout_screens_not_read", false) { Page(notRead, "Walking") }

    /** A switch and a picked item each go out at once: no Send button. */
    @Test fun eachChangeIsOneCall() {
        val shows = mutableListOf<Pair<Int, Boolean>>()
        val items = mutableListOf<Triple<Int, Int, Int>>()
        composeRule.setContent { SwScreen("Running") { WorkoutScreensGroups(running, onShow = { c, on -> shows += c to on }, onItem = { s, a, i -> items += Triple(s, a, i) }) } }
        composeRule.onNodeWithContentDescription(str(R.string.workoutscreens_current_time)).performScrollTo().performClick()
        composeRule.onNodeWithTag("workoutscreens-items:2").performScrollTo()
        composeRule.onNodeWithText(str(R.string.screen_item_pace)).performScrollTo().performClick()
        composeRule.onNodeWithText(str(R.string.workout_avg_pace)).performClick()
        composeRule.onNodeWithTag("workoutscreens-not-checked").assertDoesNotExist()
        assertEquals(listOf(4 to true), shows)
        assertEquals(listOf(Triple(1, 1, 7)), items)
    }
}
