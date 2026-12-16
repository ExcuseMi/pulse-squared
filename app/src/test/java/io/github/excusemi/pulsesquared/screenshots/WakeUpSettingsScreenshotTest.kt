package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.wakeup.FolderOrder
import io.github.excusemi.pulsesquared.wakeup.ProofKind
import io.github.excusemi.pulsesquared.wakeup.SoundTest
import io.github.excusemi.pulsesquared.wakeup.SoundTestFallback
import io.github.excusemi.pulsesquared.wakeup.WakePermission
import io.github.excusemi.pulsesquared.wakeup.WakeUpSection
import io.github.excusemi.pulsesquared.wakeup.WakeUpSettings
import io.github.excusemi.pulsesquared.wakeup.WakeUpUi
import org.junit.Test
import org.robolectric.annotation.Config

/** "When the phone rings" on the Alarms page: all allowed, then permissions missing. */
class WakeUpSettingsScreenshotTest : ScreenshotTest() {
    private val settings = WakeUpSettings(proof = ProofKind.STEPS, steps = 20, snoozes = 2)
    private val all = WakePermission.entries.map { it to true }
    private val ready = WakeUpUi(settings, "Cesium", all)
    private val missing = WakeUpUi(settings.copy(proof = ProofKind.WATCH_BUTTON, snoozes = 0), "Cesium",
        listOf(WakePermission.EXACT to false, WakePermission.NOTIFICATIONS to true, WakePermission.FULL_SCREEN to false, WakePermission.ACTIVITY to false))

    private fun page(ui: WakeUpUi) = @Composable {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { WakeUpSection(ui) }
    }

    @Test fun settingsLight() = snap("wakeup_settings", false, content = page(ready))
    @Test fun settingsDark() = snap("wakeup_settings", true, content = page(ready))
    @Test fun permissionsLight() = snap("wakeup_permissions", false, content = page(missing))
    @Test fun permissionsDark() = snap("wakeup_permissions", true, content = page(missing))

    // A file of one's own, full volume after 2 min, the phone after 10 min; then "Never, only the watch".
    private val file = WakeUpUi(settings.copy(sound = "content://files/doc/3", soundFile = "Morning birds.mp3", fadeSeconds = 120, phoneMinutes = 10), "Morning birds.mp3", all)
    private val never = WakeUpUi(settings.copy(phoneMinutes = WakeUpSettings.NEVER, fadeSeconds = 0), "Cesium", all)

    @Test fun fileLight() = snap("wakeup_settings_file", false, content = page(file))
    @Test fun neverLight() = snap("wakeup_settings_never", false, content = page(never))
    @Test @Config(qualifiers = "+nl") fun fileLightNl() = snap("wakeup_settings_file_nl", false, content = page(file))
    @Test @Config(qualifiers = "+nl") fun neverLightNl() = snap("wakeup_settings_never_nl", false, content = page(never))

    // A folder of one's own with 12 songs, played in order.
    private val folder = WakeUpUi(settings.copy(sound = "content://tree/doc/5", soundFolder = "Wake songs", folderOrder = FolderOrder.IN_ORDER),
        "Wake songs", all, folderSongs = 12)

    @Test fun folderLight() = snap("wakeup_settings_folder", false, content = page(folder))
    @Test @Config(qualifiers = "+nl") fun folderLightNl() = snap("wakeup_settings_folder_nl", false, content = page(folder))

    // The sound test: a song of the folder playing ("Stop"); not playing with the alarm volume at 0; a file that cannot play.
    private val testing = folder.copy(soundTest = SoundTest(playing = true, song = "Sunrise song.mp3"))
    private val silent = file.copy(alarmVolumeZero = true)
    private val failed = file.copy(soundTest = SoundTest(playing = true, song = "Morning birds.mp3", fallback = SoundTestFallback.CHOSEN_FAILED))

    @Test fun testSoundLight() = snap("wakeup_test_sound", false, content = page(testing))
    @Test @Config(qualifiers = "+nl") fun testSoundLightNl() = snap("wakeup_test_sound_nl", false, content = page(testing))
    @Test fun testSoundSilentLight() = snap("wakeup_test_sound_silent", false, content = page(silent))
    @Test @Config(qualifiers = "+nl") fun testSoundSilentLightNl() = snap("wakeup_test_sound_silent_nl", false, content = page(silent))
    @Test fun testSoundFailedLight() = snap("wakeup_test_sound_failed", false, content = page(failed))
}
