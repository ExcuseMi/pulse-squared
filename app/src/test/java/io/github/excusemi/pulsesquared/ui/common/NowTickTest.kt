package io.github.excusemi.pulsesquared.ui.common

import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "Synced 5 min ago", a pause's end and Bluetooth's state follow the clock while a page rests. */
@RunWith(RobolectricTestRunner::class)
class NowTickTest {
    @get:Rule val compose = createComposeRule()
    private var now = 1_000L

    @After fun reset() { NowTick.nowMs = System::currentTimeMillis }

    @Test fun nowMovesOnWhileThePageStays() {
        NowTick.nowMs = { now }
        compose.mainClock.autoAdvance = false
        compose.setContent { Text(rememberNowMs().toString()) }
        compose.onNodeWithText("1000").assertExists()
        now = 61_000L
        compose.mainClock.advanceTimeBy(NowTick.CHECK_MS + 100)
        compose.onNodeWithText("61000").assertExists()
    }
}
