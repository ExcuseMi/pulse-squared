package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.State
import io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectSwitchContent
import io.github.excusemi.pulsesquared.ui.settings.DataTransferRows
import io.github.excusemi.pulsesquared.ui.settings.EXPORT_ROW_TAG
import io.github.excusemi.pulsesquared.ui.settings.SettingsContent
import io.github.excusemi.pulsesquared.ui.settings.SettingsUi
import org.junit.Test
import org.robolectric.annotation.Config

/** App settings scrolled to Your data at 360 dp, in English and Dutch: without and with the Health Connect switch. */
@Config(qualifiers = "w360dp-h740dp-420dpi")
class SettingsHealthConnectScreenshotTest : ScreenshotTest() {
    private fun page(name: String, hc: (@Composable () -> Unit)?) = snap(name, false, allowCut = PRE_EXISTING_CUT, before = { composeRule.onNodeWithTag(EXPORT_ROW_TAG).performScrollTo(); Unit }) {
        SettingsContent(SettingsUi(), data = { DataTransferRows({}, {}, {}, {}, {}, {}, healthConnect = hc) })
    }

    @Test fun beforeEnglish() = page("before_settings_en_360", null)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun beforeDutch() = page("before_settings_nl_360", null)
    @Test fun afterEnglish() = page("after_settings_en_360") { HealthConnectSwitchContent(State.Off) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun afterDutch() = page("after_settings_nl_360") { HealthConnectSwitchContent(State.Off) }
    @Test fun afterNoPermissionEnglish() = page("after_settings_permission_en_360") { HealthConnectSwitchContent(State.NoPermission(removed = true)) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun afterNoPermissionDutch() = page("after_settings_permission_nl_360") { HealthConnectSwitchContent(State.NoPermission(removed = true)) }
    @Test fun afterNotInstalledEnglish() = page("after_settings_not_installed_en_360") { HealthConnectSwitchContent(State.Unavailable(update = false)) }
}

/** Cut off at 360 dp in Dutch already before the Health Connect row (the import row's line). */
private val PRE_EXISTING_CUT = setOf("Laat een AI het schrijven: deel docs/IMPORT.md")
