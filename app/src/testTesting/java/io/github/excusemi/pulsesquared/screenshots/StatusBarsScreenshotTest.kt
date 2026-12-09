package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import io.github.excusemi.pulsesquared.LINK_BAR_TAG
import io.github.excusemi.pulsesquared.LinkBar
import io.github.excusemi.pulsesquared.remotehelp.REMOTE_SESSION_BAR_TAG
import io.github.excusemi.pulsesquared.remotehelp.RemoteSessionBar
import io.github.excusemi.pulsesquared.runlocation.LiveWorkout
import io.github.excusemi.pulsesquared.session.LinkState
import io.github.excusemi.pulsesquared.ui.activities.ACTIVE_WORKOUT_BANNER_TAG
import io.github.excusemi.pulsesquared.ui.activities.ActiveWorkoutBanner
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The app-wide bars are one bar ([io.github.excusemi.pulsesquared.ui.design.SwStatusBar]): Remote help's session,
 * the link (Watch disconnected) and the active workout, stacked as on a phone, full width, same height. Reconnecting has
 * no bar: the header's work indicator shows it.
 */
class StatusBarsScreenshotTest : ScreenshotTest() {
    private val start = 1_000_000L
    private val until = System.currentTimeMillis() + 3_600_000L
    private val workout = LiveWorkout.Session("w1", start, meters = 2148)

    private fun bars(link: LinkState) = @androidx.compose.runtime.Composable {
        Column {
            RemoteSessionBar(until) // later today: the bar shows a clock time
            LinkBar(link)
            ActiveWorkoutBanner(workout, start + 754_000L, miles = false, onOpen = {})
            Text("Today")
        }
    }

    @Test fun lostLight() = snap("status_bars_lost", false, content = bars(LinkState.LOST))
    @Test fun lostDark() = snap("status_bars_lost", true, content = bars(LinkState.LOST))

    @Test fun allThreeAreTheSameFullWidthBar() = snap("status_bars_measure", false, before = {
        val root = composeRule.onNodeWithTag(ACTIVE_WORKOUT_BANNER_TAG).getBoundsInRoot()
        for (tag in listOf(REMOTE_SESSION_BAR_TAG, LINK_BAR_TAG, ACTIVE_WORKOUT_BANNER_TAG)) {
            val b = composeRule.onNodeWithTag(tag).getBoundsInRoot()
            assertEquals("$tag starts at the left edge", 0.dp, b.left)
            assertEquals("$tag is as wide as the others", root.width, b.width)
        }
        assertEquals("the link bar is as high as the workout bar", root.height, composeRule.onNodeWithTag(LINK_BAR_TAG).getBoundsInRoot().height)
    }, content = bars(LinkState.LOST))

    @Test fun noLinkBarWhileTheLinkIsUp() = snap("status_bars_up", false, before = {
        composeRule.onNodeWithTag(LINK_BAR_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(REMOTE_SESSION_BAR_TAG).assertExists()
    }, content = bars(LinkState.UP))

    @Test fun noLinkBarWhileReconnecting() {
        composeRule.setContent { bars(LinkState.RECONNECTING)() }
        composeRule.onNodeWithTag(LINK_BAR_TAG).assertDoesNotExist()
    }
}
