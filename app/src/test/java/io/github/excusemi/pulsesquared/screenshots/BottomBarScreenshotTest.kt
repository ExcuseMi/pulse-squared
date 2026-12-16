package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.MainBottomBar
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.mainTabs
import io.github.excusemi.pulsesquared.TabCaps
import androidx.compose.ui.test.onNodeWithContentDescription
import org.junit.Test
import org.robolectric.annotation.Config

/** The bottom bar with all five tabs (a tide watch) in English and Dutch, at the normal and a large font size. */
class BottomBarScreenshotTest : ScreenshotTest() {
    private val tabs = mainTabs(TabCaps(tide = true))

    @Test fun englishLight() = snap("bar5", false) { MainBottomBar(tabs, Screens.Device.route) {} }
    @Test fun englishDark() = snap("bar5", true) { MainBottomBar(tabs, Screens.Device.route) {} }
    @Test @Config(qualifiers = "+nl") fun dutchLight() = snap("bar5_nl", false) { MainBottomBar(tabs, Screens.Device.route) {} }
    @Test @Config(qualifiers = "+nl") fun dutchDark() = snap("bar5_nl", true) { MainBottomBar(tabs, Screens.Device.route) {} }

    /** A new night and a new workout: the quiet dot on Sleep and Workouts, ", nieuw" for a screen reader. */
    @Test @Config(qualifiers = "+nl") fun dutchDotsLight() {
        val dots = setOf(Screens.Sleep.route, Screens.Activities.route)
        snap("bar5_dots_nl", false) { MainBottomBar(tabs, Screens.Today.route, dots) {} }
        composeRule.onNodeWithContentDescription("Slaap, nieuw", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithContentDescription("Trainingen, nieuw", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithContentDescription("Vandaag", useUnmergedTree = true).assertExists()
    }

    @Test @Config(qualifiers = "w360dp-h740dp-420dpi", fontScale = 1.3f)
    fun englishLargeLight() = snap("bar5_large", false) { MainBottomBar(tabs, Screens.Device.route) {} }

    @Test @Config(qualifiers = "w360dp-h740dp-420dpi", fontScale = 1.3f)
    fun englishLargeDark() = snap("bar5_large", true) { MainBottomBar(tabs, Screens.Device.route) {} }

    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi", fontScale = 1.3f)
    fun dutchLargeLight() = snap("bar5_large_nl", false) { MainBottomBar(tabs, Screens.Device.route) {} }

    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi", fontScale = 1.3f)
    fun dutchLargeDark() = snap("bar5_large_nl", true) { MainBottomBar(tabs, Screens.Device.route) {} }
}
