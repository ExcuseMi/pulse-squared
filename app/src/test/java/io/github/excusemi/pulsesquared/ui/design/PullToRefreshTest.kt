package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A screen that can refresh does it on a pull down too; one that cannot has no pull. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class PullToRefreshTest {
    @get:Rule val compose = createComposeRule()

    @Test fun aPullDownRefreshes() {
        var pulled = 0
        compose.setContent { SwScreen("Today", onRefresh = { pulled++ }) { Text("Steps") } }
        compose.onNodeWithTag("pull-to-refresh").performTouchInput { swipeDown(startY = top + 10f, endY = bottom, durationMillis = 400) }
        compose.waitForIdle()
        assertEquals(1, pulled)
    }

    private fun indicators() = compose.onAllNodes(androidx.compose.ui.test.hasTestTag("pull-indicator")).fetchSemanticsNodes().size

    @Test fun aReadTheAppStartsShowsNoPullIndicator() {
        var refreshing by androidx.compose.runtime.mutableStateOf(false)
        compose.setContent { SwScreen("Today", refreshing = refreshing, onRefresh = {}) { Text("Steps") } }
        refreshing = true
        compose.waitForIdle()
        assertEquals(0, indicators())
    }

    @Test fun aPullShowsItsIndicatorOnlyForItsOwnRead() {
        var refreshing by androidx.compose.runtime.mutableStateOf(false)
        compose.setContent { SwScreen("Today", refreshing = refreshing, onRefresh = { refreshing = true }) { Text("Steps") } }
        compose.onNodeWithTag("pull-to-refresh").performTouchInput { swipeDown(startY = top + 10f, endY = bottom, durationMillis = 400) }
        compose.waitForIdle()
        assertEquals(1, indicators())
        refreshing = false
        compose.waitForIdle()
        assertEquals(0, indicators())
        // A later read the app starts by itself: no pull indicator.
        refreshing = true
        compose.waitForIdle()
        assertEquals(0, indicators())
    }

    @Test fun aPulledReadThatACardShowsHasNoCircleOnTop() {
        var refreshing by androidx.compose.runtime.mutableStateOf(false)
        compose.setContent { SwScreen("Today", refreshing = refreshing, onRefresh = { refreshing = true }) { if (refreshing) CardReadingLine() } }
        compose.onNodeWithTag("pull-to-refresh").performTouchInput { swipeDown(startY = top + 10f, endY = bottom, durationMillis = 400) }
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodes(androidx.compose.ui.test.hasTestTag("card-reading")).fetchSemanticsNodes().size)
        assertEquals(0, indicators())
    }

    @Test fun aPullWhoseReadNeverStartsLeavesNothingForALaterRead() {
        val gate = PullGate()
        gate.pull(refreshing = false)
        assertEquals(true, gate.pulled)
        gate.expire()
        assertEquals(false, gate.pulled)
        gate.update(true)
        assertEquals(false, gate.pulled)
        // A pull during a read the app runs already does not take that read for its own.
        gate.pull(refreshing = true)
        assertEquals(false, gate.pulled)
    }

    @Test fun withoutARefreshThereIsNoPull() {
        compose.setContent { SwScreen("About") { Text("Version") } }
        assertEquals(0, compose.onAllNodes(androidx.compose.ui.test.hasTestTag("pull-to-refresh")).fetchSemanticsNodes().size)
    }
}
