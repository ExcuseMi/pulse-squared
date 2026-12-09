package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.MainBottomBar
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.mainTabs
import io.github.excusemi.pulsesquared.TabCaps
import org.junit.Test
import org.robolectric.annotation.Config

/** The bottom bar with all five tabs (a tide watch) in English and Dutch, at the normal and a large font size. */
class BottomBarScreenshotTest : ScreenshotTest() {
    private val tabs = mainTabs(TabCaps(tide = true))

    @Test fun englishLight() = snap("bar5", false) { MainBottomBar(tabs, Screens.Device.route) {} }
    @Test fun englishDark() = snap("bar5", true) { MainBottomBar(tabs, Screens.Device.route) {} }
    @Test @Config(qualifiers = "+nl") fun dutchLight() = snap("bar5_nl", false) { MainBottomBar(tabs, Screens.Device.route) {} }
    @Test @Config(qualifiers = "+nl") fun dutchDark() = snap("bar5_nl", true) { MainBottomBar(tabs, Screens.Device.route) {} }

    @Test @Config(qualifiers = "w360dp-h740dp-420dpi", fontScale = 1.3f)
    fun englishLargeLight() = snap("bar5_large", false) { MainBottomBar(tabs, Screens.Device.route) {} }

    @Test @Config(qualifiers = "w360dp-h740dp-420dpi", fontScale = 1.3f)
    fun englishLargeDark() = snap("bar5_large", true) { MainBottomBar(tabs, Screens.Device.route) {} }

    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi", fontScale = 1.3f)
    fun dutchLargeLight() = snap("bar5_large_nl", false) { MainBottomBar(tabs, Screens.Device.route) {} }

    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi", fontScale = 1.3f)
    fun dutchLargeDark() = snap("bar5_large_nl", true) { MainBottomBar(tabs, Screens.Device.route) {} }
}
