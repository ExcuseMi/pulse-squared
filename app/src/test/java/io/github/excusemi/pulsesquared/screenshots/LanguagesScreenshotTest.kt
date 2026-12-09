package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.ui.catalog.CategoryContent
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.settings.SettingsContent
import io.github.excusemi.pulsesquared.ui.settings.SettingsUi
import org.junit.Test
import org.robolectric.annotation.Config

/** Settings and two catalog screens in English and Dutch (light), to look at both languages side by side. */
class LanguagesScreenshotTest : ScreenshotTest() {
    private val h5600 = TestCaps.GBX_H5600
    private val settings = @Composable { SettingsContent(SettingsUi(receivers = listOf("Home Assistant"), pluginSummary = "2")) }
    private val health = @Composable {
        CategoryContent(CategoryUi(SettingsCatalog.HEALTH, SaverState(shown = mapOf(
            "profile_height_cm" to 178, "profile_weight_kg" to 74, "profile_birth_date" to "1985-04-12", "profile_sex" to "male",
            "hr_measurement" to "always", "bedtime" to "23:00", "wake_time" to "07:00", "step_goal" to 8000, "step_reminder" to true,
        )), h5600, connected = true))
    }
    private val watchAway = @Composable {
        CategoryContent(CategoryUi(SettingsCatalog.WATCH, SaverState(shown = mapOf("auto_light" to true, "light_duration" to "short", "length_unit" to "km")),
            h5600, connected = false))
    }

    @Test fun settingsEn() = snap("lang_settings_en", false, content = settings)
    @Test @Config(qualifiers = "+nl") fun settingsNl() = snap("lang_settings_nl", false, content = settings)
    @Test fun healthEn() = snap("lang_category_health_en", false, content = health)
    @Test @Config(qualifiers = "+nl") fun healthNl() = snap("lang_category_health_nl", false, content = health)
    @Test fun watchEn() = snap("lang_category_watch_en", false, content = watchAway)
    @Test @Config(qualifiers = "+nl") fun watchNl() = snap("lang_category_watch_nl", false, content = watchAway)
}
