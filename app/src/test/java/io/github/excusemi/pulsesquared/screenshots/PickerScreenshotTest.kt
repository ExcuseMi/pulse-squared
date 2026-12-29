package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.material3.Surface
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import org.junit.Test
import org.robolectric.annotation.Config

/** A long single choice (a setting with many values) opens the searchable picker sheet; a short one keeps its dialog. */
class PickerScreenshotTest : ScreenshotTest() {
    private fun shot(name: String, dark: Boolean, count: Int) {
        val title = str(R.string.catalog_set_night_start_title)
        composeRule.setContent {
            PulseSquaredTheme(darkTheme = dark) {
                Surface { GroupCard(rows = listOf { SettingChoiceRow(RowText(title), (0 until count).map { "%02d:00".format(18 + it) }, 3) {} }) }
            }
        }
        composeRule.onNodeWithTag("setting:$title").performClick()
        composeRule.waitForIdle()
        val locale = System.getProperty("shots.locale").orEmpty()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_${if (dark) "dark" else "light"}${if (locale.isEmpty()) "" else "_$locale"}.png")
    }

    @Test fun longLight() = shot("picker_long", false, 7)
    @Test fun longDark() = shot("picker_long", true, 7)
    @Test @Config(qualifiers = "+nl") fun longDutch() = shot("picker_long_nl", false, 7)
    @Test fun shortLight() = shot("picker_short", false, 6)

    /** A short list shows what each option means and how to pick too, in its dialog. */
    @Test fun aShortListShowsItsLinesAndHint() {
        composeRule.setContent {
            PulseSquaredTheme(darkTheme = false) { SettingChoiceRow(RowText("Row"), listOf("One", "Two"), 0, listOf("", "What two means"), hint = "How to pick") {} }
        }
        composeRule.onNodeWithTag("setting:Row").performClick()
        listOf("How to pick", "What two means").forEach { composeRule.onNodeWithText(it).assertExists() }
    }
}
