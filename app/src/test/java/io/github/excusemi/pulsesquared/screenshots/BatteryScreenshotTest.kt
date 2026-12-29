package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.ui.time.BatteryIcon
import org.junit.Test

/** The main screen's battery (H5600: step 3 of 6 = 50 %, full = 100 %). */
class BatteryScreenshotTest : ScreenshotTest() {
    @Test fun half() = snapBoth("battery_50") { BatteryIcon(50) }
    @Test fun fullLight() = snap("battery_100", false) { BatteryIcon(100) }
}
