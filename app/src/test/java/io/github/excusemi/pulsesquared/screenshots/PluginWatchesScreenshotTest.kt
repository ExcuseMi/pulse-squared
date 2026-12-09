package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.plugins.ui.PluginWatchSwitchesContent
import io.github.excusemi.pulsesquared.plugins.ui.WatchSwitch
import org.junit.Test
import org.robolectric.annotation.Config

/** Several watches: a plugin's switch per watch on its page (on for the first watch, off for a later one). */
class PluginWatchesScreenshotTest : ScreenshotTest() {
    private val rows = listOf(
        WatchSwitch("gshock-aabbccddee01", "GBX-H5600", on = true),
        WatchSwitch("gshock-aabbccddee02", "GW-B5600", on = false),
    )

    @androidx.compose.runtime.Composable private fun Page() = PluginWatchSwitchesContent(rows) { _, _ -> }

    @Test fun switchesLight() = snap("plugin_watches", false) { Page() }
    @Test fun switchesDark() = snap("plugin_watches", true) { Page() }
    @Test @Config(qualifiers = "+nl") fun switchesDutch() = snap("plugin_watches_nl", false) { Page() }
}
