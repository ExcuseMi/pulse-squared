package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.wakeup.ProofKind
import io.github.excusemi.pulsesquared.wakeup.WakePermission
import io.github.excusemi.pulsesquared.wakeup.WakeUpSection
import io.github.excusemi.pulsesquared.wakeup.WakeUpSettings
import io.github.excusemi.pulsesquared.wakeup.WakeUpUi
import org.junit.Test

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
}
