package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import io.github.excusemi.pulsesquared.ui.others.FindPhoneContent
import org.junit.Test

/** The screen while the watch rings the phone. */
class FindPhoneScreenshotTest : ScreenshotTest() {
    private val screen = @Composable { FindPhoneContent("Find Phone", "When found, lift the phone to stop the ringing.") }

    @Test fun light() = snap("find_phone", false, content = screen)
    @Test fun dark() = snap("find_phone", true, content = screen)
}
