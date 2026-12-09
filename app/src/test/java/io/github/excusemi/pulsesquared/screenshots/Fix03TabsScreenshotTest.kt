package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.providers.ui.BindingRow
import io.github.excusemi.pulsesquared.providers.ui.BindingsUi
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.routines.RoutinesContent
import io.github.excusemi.pulsesquared.ui.routines.RoutinesCounts
import io.github.excusemi.pulsesquared.ui.routines.RoutinesUi
import io.github.excusemi.pulsesquared.ui.settings.InsightsSettingsContent
import io.github.excusemi.pulsesquared.ui.settings.SettingsContent
import io.github.excusemi.pulsesquared.ui.settings.SettingsLinks
import io.github.excusemi.pulsesquared.ui.settings.SettingsUi
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * #3: the Routines tab (routines and ideas only), the Watch tab (with Messages to the watch: Notifications, Alert
 * patterns, the insights) and App settings (with Places and connections), whole pages at 360 dp. Made-up data.
 */
@Config(qualifiers = "w360dp-h1500dp-420dpi")
class Fix03TabsScreenshotTest : ScreenshotTest() {
    private val list get() = BindingsUi(button = str(R.string.button_press, str(R.string.button_ring_short)), rows = listOf(
        BindingRow("r1", str(R.string.bind_t_woke_up), listOf(str(R.string.bind_act_buzz)))))

    private fun routines(name: String) = snap(name, false) {
        RoutinesContent(RoutinesUi(model = "GBX-H5600", watchName = "CASIO GBX-H5600", counts = RoutinesCounts(phoneApps = 3, calendarsOn = 1, routinesOn = 3, phoneEventsOn = 2),
            button = true), list = list)
    }
    private fun watch(name: String) = snap(name, false) {
        DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true, notificationsOn = 5), DeviceLinks(),
            button = io.github.excusemi.pulsesquared.ui.device.WatchButtonUi(listOf(io.github.excusemi.pulsesquared.watchbutton.ButtonStep.Ring)),
            insights = { InsightsSettingsContent(io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL, io.github.excusemi.pulsesquared.notifications.BuzzPattern.NONE) })
    }
    private fun settings(name: String) = snap(name, false, allowCut = setOf("Laat een AI het schrijven: deel docs/IMPORT.md")) {
        SettingsContent(SettingsUi(uses = io.github.excusemi.pulsesquared.ui.settings.UsesUi(2, 1, 2, 3, 0)), links = SettingsLinks(profile = {}), freeDays = {})
    }

    @Test fun routinesEnglish() = routines("after_routines_en_360")
    @Test @Config(qualifiers = "nl-w360dp-h1500dp-420dpi") fun routinesDutch() = routines("after_routines_nl_360")
    @Test fun watchEnglish() = watch("after_watch_en_360")
    @Test @Config(qualifiers = "nl-w360dp-h1500dp-420dpi") fun watchDutch() = watch("after_watch_nl_360")
    @Test fun settingsEnglish() = settings("after_settings_en_360")
    @Test @Config(qualifiers = "nl-w360dp-h1500dp-420dpi") fun settingsDutch() = settings("after_settings_nl_360")
}
