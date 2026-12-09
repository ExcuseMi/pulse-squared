package io.github.excusemi.pulsesquared.multiwatch

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.excusemi.pulsesquared.MainTabsHost
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.mainTabs
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.session.WatchBack
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.ui.devices.PickerWatch
import io.github.excusemi.pulsesquared.ui.devices.WATCH_PICKER_BATTERY_TAG
import io.github.excusemi.pulsesquared.ui.devices.WATCH_PICKER_TAG
import io.github.excusemi.pulsesquared.ui.devices.WatchPicker
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Not stuck in one watch's screens: the chip's picker opens another watch in one tap (the Battery page a
 * row in it), and Back on a tab's root goes to the watch shown before, one level only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class S14WatchPickerAndBackTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun setUp() = WatchBack.reset()
    @After fun tearDown() = WatchBack.reset()

    private fun pressBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    @Test fun thePickerOpensTheOtherWatchAndKeepsTheBatteryPage() {
        val picked = mutableListOf<String>()
        var battery = 0
        val watches = listOf(
            PickerWatch(H1.address, "GBX-H5600", WatchStatus.CONNECTED, 83),
            PickerWatch(G1.address, "GMW-B5000", WatchStatus.NOT_CONNECTED, null),
        )
        rule.setContent { PulseSquaredTheme { WatchPicker(watches, G1.address, onPick = { picked += it }, onBattery = { battery++ }, onAllWatches = {}) } }
        rule.onNodeWithTag(WATCH_PICKER_TAG).assertExists()
        rule.onNodeWithText("GBX-H5600").performClick()
        assertEquals(listOf(H1.address), picked)
        rule.onNodeWithTag(WATCH_PICKER_BATTERY_TAG).performClick()
        assertEquals(1, battery)
    }

    @Test fun backOnATabRootGoesToTheWatchShownBeforeOnce() {
        // The GBX was shown, then the B5000 opened (the picker, the Watches page or its visit).
        WatchBack.shown(H1.address)
        WatchBack.shown(G1.address)
        assertEquals(H1.address, WatchBack.previous.value)
        var shown by mutableStateOf(G1.address)
        val tabs = mainTabs(TabCaps(health = false, worldCities = true, alarmCount = 4))
        rule.setContent {
            val back by WatchBack.previous.collectAsState()
            MainTabsHost(tabs, backToWatch = back?.let { { WatchBack.back()?.let { a -> shown = a; WatchBack.shown(a) } } }) { p, _ ->
                Text("page ${p.tab}")
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("page ${Screens.Routines.route}").assertExists()
        pressBack()
        assertEquals(H1.address, shown)
        // One level: the B5000 is not gone back to again; no bouncing between the two.
        assertNull(WatchBack.previous.value)
    }

    @Test fun aRemovedWatchIsNotGoneBackTo() {
        WatchBack.shown(H1.address)
        WatchBack.shown(G1.address)
        WatchBack.removed(H1.address)
        assertNull(WatchBack.back())
    }
}
