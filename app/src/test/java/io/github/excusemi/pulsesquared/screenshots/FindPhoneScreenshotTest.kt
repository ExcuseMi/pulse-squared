package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.ui.others.FIND_PHONE_STOP_TAG
import io.github.excusemi.pulsesquared.ui.others.FindPhoneContent
import org.junit.Assert.assertEquals
import org.junit.Test

/** The screen while the watch rings the phone, with Stop while it rings. */
class FindPhoneScreenshotTest : ScreenshotTest() {
    private var stops = 0
    private val screen = @Composable { FindPhoneContent("Find Phone", "When found, lift the phone to stop the ringing.", onStop = { stops++ }) }

    @Test fun light() = snap("find_phone", false, content = screen)
    @Test fun dark() = snap("find_phone", true, content = screen)

    @Test fun stopIsATap() {
        composeRule.setContent { screen() }
        composeRule.onNodeWithTag(FIND_PHONE_STOP_TAG).performClick()
        assertEquals(1, stops)
    }

    @Test fun noStopOnceTheRingEnded() {
        composeRule.setContent { FindPhoneContent("Find Phone", "When found, lift the phone to stop the ringing.") }
        composeRule.onNodeWithTag(FIND_PHONE_STOP_TAG).assertDoesNotExist()
    }
}
