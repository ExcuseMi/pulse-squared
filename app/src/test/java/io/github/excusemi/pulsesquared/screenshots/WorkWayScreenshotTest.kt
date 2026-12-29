package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.battery.BatteryNow
import androidx.compose.runtime.CompositionLocalProvider
import io.github.excusemi.pulsesquared.MainTopActions
import io.github.excusemi.pulsesquared.ui.design.LocalTopStatus
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.design.Work
import io.github.excusemi.pulsesquared.ui.devices.WatchChip
import io.github.excusemi.pulsesquared.session.WatchStatus
import org.junit.After
import org.junit.Test
import org.robolectric.annotation.Config

/** The header beside the watch's status while the app reads from the watch and writes to it: a picture each, words only where they fit. */
class WorkWayScreenshotTest : ScreenshotTest() {
    @After fun clean() = Work.reset()

    private fun page(name: String, dark: Boolean, status: Boolean, label: String, save: Boolean) {
        Work.reset()
        composeRule.mainClock.autoAdvance = false
        Work.start(label, save)
        snap(name, dark) {
            CompositionLocalProvider(LocalTopStatus provides if (status) ({ WatchChip(WatchStatus.CONNECTED, onClick = {}, battery = BatteryNow("w", 100, 0, steps = true)) }) else null) {
                SwScreen("Today", onRefresh = {}, actions = { if (status) MainTopActions {} }) {}
            }
        }
    }

    @Test fun readingBesideTheStatus() = page("work_reading_status", false, true, "Reading steps…", false)
    @Test fun writingBesideTheStatus() = page("work_writing_status", true, true, "Saving Step goal…", true)
    /** A narrow phone: no room for the words, the picture says it. */
    @Test @Config(qualifiers = "w360dp-h780dp-420dpi") fun narrowReading() = page("work_reading_narrow", true, true, "Reading steps…", false)
    @Test @Config(qualifiers = "w360dp-h780dp-420dpi") fun narrowWriting() = page("work_writing_narrow", false, true, "Saving Step goal…", true)
    @Test fun readingWithWords() = page("work_reading_words", true, false, "Reading steps…", false)
    @Test fun writingWithWords() = page("work_writing_words", false, false, "Saving Step goal…", true)
}
