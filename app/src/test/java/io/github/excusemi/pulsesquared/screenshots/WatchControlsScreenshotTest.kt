package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.ui.catalog.SetBy
import io.github.excusemi.pulsesquared.ui.device.ControlAlarm
import io.github.excusemi.pulsesquared.ui.device.ControlChoice
import io.github.excusemi.pulsesquared.ui.device.ControlFace
import io.github.excusemi.pulsesquared.ui.device.ControlSwitch
import io.github.excusemi.pulsesquared.ui.device.ControlTile
import io.github.excusemi.pulsesquared.ui.device.ControlWake
import io.github.excusemi.pulsesquared.ui.device.WatchControlsContent
import io.github.excusemi.pulsesquared.ui.device.WatchControlsEvents
import io.github.excusemi.pulsesquared.ui.device.WatchControlsUi
import org.junit.Test
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime

/**
 * Watch controls as a grid of tiles on a small phone, light and dark, in English and Dutch: closed, with a panel open
 * (timer, alarm, pause, face kept by a routine), and without the watch.
 */
class WatchControlsScreenshotTest : ScreenshotTest() {
    private fun ui(nl: Boolean, connected: Boolean = true, paused: Boolean = false, skipped: Boolean = false): WatchControlsUi {
        val routine = if (nl) "Horlogelicht" else "Watch light"
        val by = SetBy(routine, "r1")
        val faces = (SettingsCatalog.find("watch_face")!!.control as Control.Choice).values
        val today = LocalDate.of(2026, 12, 8)
        val tomorrow = today.plusDays(1)
        val name = if (nl) "Opstaan" else "Get up"
        val day = if (nl) (if (skipped) "Vr" else "Wo") else (if (skipped) "Fri" else "Wed")
        val wake = ControlWake(if (skipped) tomorrow.plusDays(1) else tomorrow, if (skipped) tomorrow else null, today, LocalTime.of(7, 0), name)
        val duration = SettingsCatalog.find("light_duration")!!
        val words = (duration.control as Control.Choice).values.map { it to str("catalog_opt_light_duration_" + it.toString().lowercase()) }
        return WatchControlsUi(
            connected = connected, timer = 600,
            alarm = ControlAlarm("07:00", "$day · $name", true, wake),
            pausedUntil = if (paused) "09:00" else null,
            sound = ControlSwitch(true),
            light = ControlSwitch(false, str(R.string.wr_set_by, routine), by),
            lightDuration = ControlChoice(words, words.first().first),
            face = ControlFace(faces, faces.first(), str(R.string.wr_set_by, routine), by),
        )
    }

    private fun shot(name: String, nl: Boolean, dark: Boolean, open: ControlTile? = null, ui: WatchControlsUi = ui(nl), allowCut: Set<String> = emptySet()) =
        snap("grid_watch_controls_$name" + (if (nl) "_nl" else ""), dark, allowCut = allowCut) {
            androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow) {
                WatchControlsContent(ui, WatchControlsEvents(), initiallyOpen = open)
            }
        }

    @Test @Config(qualifiers = "w360dp-h800dp-420dpi") fun closed() = shot("closed", false, false)
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun closedDutch() = shot("closed", true, false)
    @Test @Config(qualifiers = "w360dp-h800dp-420dpi") fun closedDark() = shot("closed", false, true)
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun closedDutchDark() = shot("closed", true, true)

    @Test @Config(qualifiers = "w360dp-h800dp-420dpi") fun timer() = shot("timer", false, false, ControlTile.TIMER)
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun timerDutch() = shot("timer", true, false, ControlTile.TIMER)
    @Test @Config(qualifiers = "w360dp-h800dp-420dpi") fun timerDark() = shot("timer", false, true, ControlTile.TIMER)
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun timerDutchDark() = shot("timer", true, true, ControlTile.TIMER)

    @Test @Config(qualifiers = "w360dp-h800dp-420dpi") fun alarm() = shot("alarm", false, false, ControlTile.ALARM)
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun alarmDutch() = shot("alarm", true, false, ControlTile.ALARM)
    @Test @Config(qualifiers = "w360dp-h800dp-420dpi") fun alarmSkipped() = shot("alarm_skipped", false, false, ControlTile.ALARM, ui(false, skipped = true))
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun alarmSkippedDutch() = shot("alarm_skipped", true, false, ControlTile.ALARM, ui(true, skipped = true))

    @Test @Config(qualifiers = "w360dp-h800dp-420dpi") fun paused() = shot("paused", false, false, ControlTile.PAUSE, ui(false, paused = true))
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun pausedDutch() = shot("paused", true, false, ControlTile.PAUSE, ui(true, paused = true))

    @Test @Config(qualifiers = "w360dp-h800dp-420dpi") fun face() = shot("face", false, false, ControlTile.FACE)
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun faceDutch() = shot("face", true, false, ControlTile.FACE)
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun faceDutchDark() = shot("face", true, true, ControlTile.FACE)

    /** The Custom face with what it shows, on the tile and its choice; a long item ends in an ellipsis on the tile. */
    private fun custom(nl: Boolean, item: String?) = ui(nl).let { it.copy(face = it.face!!.copy(value = "custom", line = null, routine = null, item = item)) }
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun faceCustomDutch() = shot("face_custom", true, false, ui = custom(true, "heart_rate"))
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun faceCustomOpenDutch() = shot("face_custom_open", true, false, ControlTile.FACE, custom(true, "heart_rate"))
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun faceCustomLongDutch() = shot("face_custom_long", true, false, ControlTile.FACE,
        custom(true, "highest_lowest_heart_rate"), allowCut = setOf("Custom (Hoogste/laagste hartslag)"))
    @Test @Config(qualifiers = "w360dp-h800dp-420dpi") fun faceCustomOpen() = shot("face_custom_open", false, false, ControlTile.FACE, custom(false, "heart_rate"))
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun faceCustomNotReadDutch() = shot("face_custom_not_read", true, false, ControlTile.FACE, custom(true, null))

    @Test @Config(qualifiers = "w360dp-h800dp-420dpi") fun noWatch() = shot("no_watch", false, false, ui = ui(false, connected = false))
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun noWatchDutch() = shot("no_watch", true, false, ui = ui(true, connected = false))
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun noWatchDutchDark() = shot("no_watch", true, true, ui = ui(true, connected = false))
}
