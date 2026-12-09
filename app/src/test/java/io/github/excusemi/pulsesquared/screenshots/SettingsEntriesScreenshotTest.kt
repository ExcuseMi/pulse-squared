package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.ui.settings.PhoneNotificationsContent
import org.junit.Test
import org.robolectric.annotation.Config

/** Phone notifications, the entry that stays in Settings (the watch's own settings open from Device). */
class SettingsEntriesScreenshotTest : ScreenshotTest() {
    @Composable private fun Top() = Column(Modifier.fillMaxSize().padding(top = 16.dp)) {
        PhoneNotificationsContent(io.github.excusemi.pulsesquared.ui.settings.PhoneNotificationsUi(on = false), {}, { _, _ -> })
    }

    @Test fun topLight() = snap("settings_entries", false) { Top() }
    @Test fun topDark() = snap("settings_entries", true) { Top() }
    @Test @Config(qualifiers = "+nl") fun topDutch() = snap("settings_entries_nl", false) { Top() }
}
