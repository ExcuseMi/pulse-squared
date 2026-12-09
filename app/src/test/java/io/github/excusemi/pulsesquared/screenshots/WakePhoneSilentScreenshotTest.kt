package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.wakeup.Morning
import io.github.excusemi.pulsesquared.wakeup.MorningStep
import io.github.excusemi.pulsesquared.wakeup.MorningWhat
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Test
import org.robolectric.annotation.Config

/** A morning when the phone was on Do Not Disturb at total silence: the note on the Alarms page, opened, at 360 dp. */
@Config(qualifiers = "w360dp-h740dp-420dpi")
class WakePhoneSilentScreenshotTest : ScreenshotTest() {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(s: String) = ZonedDateTime.of(LocalDateTime.parse("2026-12-08T$s"), zone).toInstant()
    private val morning = Morning(at("07:00"), listOf(
        MorningStep(at("07:00"), MorningWhat.BUZZED), MorningStep(at("07:05"), MorningWhat.PHONE_RANG),
        MorningStep(at("07:05"), MorningWhat.PHONE_SILENT), MorningStep(at("07:08"), MorningWhat.STOPPED_WATCH)))

    private fun shot(name: String) = snap(name, false, before = { composeRule.onNodeWithTag("morning:${morning.alarm.toEpochMilli()}").performClick() }) {
        io.github.excusemi.pulsesquared.ui.design.SwFrame { io.github.excusemi.pulsesquared.ui.alarms.MorningsSection(listOf(morning), zone) }
    }

    @Test fun english() = shot("wake_phone_silent_en_360")
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun dutch() = shot("wake_phone_silent_nl_360")
}
