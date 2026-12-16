package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.CONNECT_FROM_WATCH_MORE_TAG
import io.github.excusemi.pulsesquared.CONNECT_FROM_WATCH_TAG
import io.github.excusemi.pulsesquared.ConnectFromWatchBar
import io.github.excusemi.pulsesquared.LINK_BAR_TAG
import io.github.excusemi.pulsesquared.LinkBarLayout
import io.github.excusemi.pulsesquared.session.ConnectFromWatch
import io.github.excusemi.pulsesquared.session.LinkState
import io.github.excusemi.pulsesquared.ui.devices.DevicesActions
import io.github.excusemi.pulsesquared.ui.devices.DevicesContent
import io.github.excusemi.pulsesquared.ui.devices.DevicesUi
import org.junit.After
import org.junit.Test

/** "Connect once from the watch" over the screens after a new pairing, and the pairing's last step that says so up front. */
class ConnectFromWatchScreenshotTest : ScreenshotTest() {
    private val a = "AA:BB:CC:DD:EE:01"

    @After fun clear() = ConnectFromWatch.resetForTest()

    private fun hint(name: String, dark: Boolean, expanded: Boolean) = snap(name, dark) {
        Column(Modifier.fillMaxSize()) {
            ConnectFromWatchBar(expanded = expanded)
            DevicesContent(DevicesUi(devices = emptyList()), DevicesActions())
        }
    }

    @Test fun hintLight() = hint("connect_from_watch", false, false)
    @Test fun hintDark() = hint("connect_from_watch", true, false)
    @Test fun hintStillNotConnectingLight() = hint("connect_from_watch_still", false, true)

    @Test fun theHintTakesTheBarsPlaceAndGoesWhenTheWatchLinksAgain() {
        ConnectFromWatch.paired(null, a)
        ConnectFromWatch.dropped(a, 0, intended = false)
        ConnectFromWatch.due(ConnectFromWatch.WAIT_MS)
        composeRule.setContent { LinkBarLayout(LinkState.LOST) { Text("screen") } }
        composeRule.onNodeWithTag(CONNECT_FROM_WATCH_TAG).assertExists()
        composeRule.onNodeWithTag(LINK_BAR_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(CONNECT_FROM_WATCH_MORE_TAG).performClick()
        composeRule.onNodeWithTag(CONNECT_FROM_WATCH_MORE_TAG).assertDoesNotExist()
        ConnectFromWatch.linkUp(null, a)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(CONNECT_FROM_WATCH_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(LINK_BAR_TAG).assertExists()
    }
}
