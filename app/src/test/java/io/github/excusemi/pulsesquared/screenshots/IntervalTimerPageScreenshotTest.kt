package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.ui.watchhealth.IntervalTimerPage
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutActivities
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutActivityUi
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutActivityContent
import io.mockk.mockk
import org.avmedia.gshockapi.io.ProgramTimerCodec
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import org.junit.Test
import org.robolectric.annotation.Config

/** One timer of the Interval timer: its name and time, with the not-checked note; and the timers listed by name. */
class IntervalTimerPageScreenshotTest : ScreenshotTest() {
    private val ui = WorkoutActivityUi(
        activity = WorkoutActivities.INTERVAL_TIMER, read = true,
        programTimer = ProgramTimerCodec.Setting(3, listOf(ProgramTimerCodec.Timer(0, 45, 0), ProgramTimerCodec.Timer(0, 15, 3)) + List(3) { ProgramTimerCodec.Timer(0, 0, 0) }),
        timerNames = mapOf(1 to "SQUATS", 2 to "REST", 3 to "", 4 to "WORKOUT_4", 5 to "WORKOUT_5"),
    )

    @Test fun pageLight() = snap("interval_timer_page", false) { IntervalTimerPage(ui, 1, {}, { _, _ -> }, {}) }
    @Test fun pageDark() = snap("interval_timer_page", true) { IntervalTimerPage(ui, 1, {}, { _, _ -> }, {}) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun pageDutch() = snap("interval_timer_page_nl_360", false) { IntervalTimerPage(ui, 1, {}, { _, _ -> }, {}) }
    @Test fun listLight() = snap("interval_timer_names", false, before = {
        composeRule.onNodeWithTag("timer:5").performScrollTo(); Unit
    }) { WorkoutActivityContent(ui, {}, mockk(relaxed = true)) }
}
