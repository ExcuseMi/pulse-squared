package io.github.excusemi.pulsesquared.ui.devices

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * "Same watch as X?" shows over whichever screen is open: a pairing opens the watch's screens (Today) before the
 * question comes, and the question no longer waits for the Devices page.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w412dp-h915dp-420dpi")
class RePairHostUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val old = RePairCandidate("AA:BB:CC:DD:00:01", "GBX-H5600", model = "GBX-H5600")

    @Test fun theQuestionShowsOverTheTodayTabAndGoesWithTheAnswer() {
        val ask = MutableStateFlow<DevicesViewModel.RePairAsk?>(null)
        var onDevices by mutableStateOf(true)
        val same = mutableListOf<RePairCandidate>()
        var keptBoth = 0
        rule.setContent {
            PulseSquaredTheme {
                // Stand-ins for the app's screens: the Devices page, then the watch's screens the pairing opens.
                if (onDevices) Text("Devices page") else Text("Today tab")
                RePairHost(ask, onSame = { same += it; ask.value = null }, onKeepBoth = { keptBoth++; ask.value = null })
            }
        }
        // The pairing opens the watch's screens, then the question comes.
        onDevices = false
        rule.waitForIdle()
        ask.value = DevicesViewModel.RePairAsk("AA:BB:CC:DD:00:02", listOf(old))
        rule.waitForIdle()
        rule.onNodeWithText("Today tab").assertExists()
        val title = rule.activity.getString(R.string.device_repair_title, old.name)
        rule.onNodeWithText(title).assertIsDisplayed()

        rule.onNodeWithText(rule.activity.getString(R.string.device_replace)).performClick()
        rule.waitForIdle()
        assertEquals(listOf(old), same)
        assertEquals(0, keptBoth)
        rule.onNodeWithText(title).assertDoesNotExist()
    }
}
