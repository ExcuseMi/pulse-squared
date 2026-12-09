package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import io.github.excusemi.pulsesquared.ui.design.SwFrame
import io.github.excusemi.pulsesquared.ui.design.WatchWriteState
import io.github.excusemi.pulsesquared.ui.design.WatchWriteStatusLine
import org.junit.Test
import org.robolectric.annotation.Config

/** The one status of watch writes: waiting (with what, or without a name), and the last write the watch took. */
class WatchWriteStatusScreenshotTest : ScreenshotTest() {
    private val today = java.time.LocalDate.now().atTime(16, 46).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val lines = @Composable {
        SwFrame {
            Column {
                WatchWriteStatusLine(WatchWriteState(listOf("Auto light", "Light duration")))
                WatchWriteStatusLine(WatchWriteState(emptyList()))
                WatchWriteStatusLine(WatchWriteState(lastAt = today))
            }
        }
    }

    @Test fun light() = snap("watch_write_status", false, content = lines)
    @Test fun dark() = snap("watch_write_status", true, content = lines)
    @Test @Config(qualifiers = "+nl") fun dutch() = snap("watch_write_status_nl", false, content = lines)
}
