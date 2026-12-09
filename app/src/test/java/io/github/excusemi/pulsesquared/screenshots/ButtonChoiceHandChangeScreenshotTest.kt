package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.ui.catalog.CategoryContent
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.catalog.LocalSetBy
import io.github.excusemi.pulsesquared.ui.catalog.SetBy
import io.github.excusemi.pulsesquared.ui.device.WatchButtonContent
import io.github.excusemi.pulsesquared.ui.device.WatchButtonUi
import io.github.excusemi.pulsesquared.watchbutton.ButtonStep
import io.github.excusemi.pulsesquared.watchbutton.PressPlugin
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * On a tall screen, in English and Dutch: the watch button's page with its one choice first (Find my phone, then Also
 * do; Something else, then Instead), and a setting a routine keeps with the question asked once on a change by hand.
 */
class ButtonChoiceHandChangeScreenshotTest : ScreenshotTest() {
    private val plugins = listOf(PressPlugin("home_assistant_mqtt", "Home Assistant"), PressPlugin("lap_timer", "Lap timer"))
    private val ring = WatchButtonUi(listOf(ButtonStep.Ring, ButtonStep.Plugin("home_assistant_mqtt"), ButtonStep.UserPlugin("lap_timer")), plugins)
    private val other = WatchButtonUi(listOf(ButtonStep.Flashlight, ButtonStep.Plugin("home_assistant_mqtt")), plugins)
    private val watch = CategoryUi(SettingsCatalog.WATCH, SaverState(shown = mapOf("auto_light" to true, "light_duration" to "short", "length_unit" to "km")),
        TestCaps.GBX_H5600, connected = true)
    private val owned = @Composable {
        CompositionLocalProvider(LocalSetBy provides mapOf("auto_light" to SetBy("Watch light", "shot-light"))) { CategoryContent(watch) }
    }

    private fun shot(name: String, nl: Boolean, tap: String? = null, content: @Composable () -> Unit) {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme { androidx.compose.material3.Surface { content() } } }
        tap?.let { composeRule.onNodeWithTag(it).performClick() }
        composeRule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_light${if (nl) "_nl" else ""}.png")
    }

    @Test @Config(qualifiers = "w412dp-h1400dp-420dpi") fun buttonRing() = shot("fix10_button_ring", false) { WatchButtonContent(ring, onBack = {}) }
    @Test @Config(qualifiers = "nl-w412dp-h1400dp-420dpi") fun buttonRingDutch() = shot("fix10_button_ring", true) { WatchButtonContent(ring, onBack = {}) }
    @Test @Config(qualifiers = "w412dp-h1400dp-420dpi") fun buttonOther() = shot("fix10_button_other", false) { WatchButtonContent(other, onBack = {}) }
    @Test @Config(qualifiers = "nl-w412dp-h1400dp-420dpi") fun buttonOtherDutch() = shot("fix10_button_other", true) { WatchButtonContent(other, onBack = {}) }

    @Test @Config(qualifiers = "w412dp-h1400dp-420dpi") fun ownedRow() = shot("fix07_owned_row", false, content = owned)
    @Test @Config(qualifiers = "nl-w412dp-h1400dp-420dpi") fun ownedRowDutch() = shot("fix07_owned_row", true, content = owned)
    @Test @Config(qualifiers = "w412dp-h1400dp-420dpi") fun ask() = shot("fix07_ask", false, "setting:" + settingTitle("auto_light"), owned)
    @Test @Config(qualifiers = "nl-w412dp-h1400dp-420dpi") fun askDutch() = shot("fix07_ask", true, "setting:" + settingTitle("auto_light"), owned)
}
