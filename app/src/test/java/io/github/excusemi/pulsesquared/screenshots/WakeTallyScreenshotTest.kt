package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.ui.settings.TroubleshootingContent
import io.github.excusemi.pulsesquared.wakeup.Morning
import io.github.excusemi.pulsesquared.wakeup.MorningStep
import io.github.excusemi.pulsesquared.wakeup.MorningWhat
import io.github.excusemi.pulsesquared.wakeup.WakeTally
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Test
import org.robolectric.annotation.Config

/** Settings > Troubleshooting with the wake-up tally: 30 alarms, two missed (one late, one never went off), at 360 dp. */
@Config(qualifiers = "w360dp-h740dp-420dpi")
class WakeTallyScreenshotTest : ScreenshotTest() {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(s: String) = ZonedDateTime.of(LocalDateTime.parse(s), zone).toInstant()
    private val tally = WakeTally(30, 28, listOf(
        Morning(at("2026-12-04T07:00"), listOf(MorningStep(at("2026-12-04T07:00"), MorningWhat.NOT_FIRED))),
        Morning(at("2026-11-21T06:45"), listOf(MorningStep(at("2026-11-21T07:40"), MorningWhat.MISSED))),
    ))

    private fun shot(name: String) = snap(name, false) { TroubleshootingContent(wakeTally = tally, zone = zone) }

    @Test fun english() = shot("wake_tally_en_360")
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun dutch() = shot("wake_tally_nl_360")
}
