package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import io.github.excusemi.pulsesquared.LinkBarLayout
import io.github.excusemi.pulsesquared.session.LinkState
import io.github.excusemi.pulsesquared.ui.watchhealth.ValueRow
import org.junit.Test

/** A screen title under the Watch disconnected bar; a plugin row; a long value. */
class WatchListEntryScreenshotTest : ScreenshotTest() {
    @Composable private fun Top(link: LinkState) = LinkBarLayout(link) {
        Column {
            io.github.excusemi.pulsesquared.ui.design.SwTopBar("Time")
            io.github.excusemi.pulsesquared.plugins.ui.PluginListRow(io.github.excusemi.pulsesquared.plugins.ui.PluginRow("fake", io.github.excusemi.pulsesquared.plugins.FakePlugin(), "On, connected", on = true)) {}
            ValueRow("Target zone", LONG, false, note = "Read only")
        }
    }

    @Test fun lostLight() = snap("time_title_lost", false, allowCut = setOf(LONG)) { Top(LinkState.LOST) }
    @Test fun lostDark() = snap("time_title_lost", true, allowCut = setOf(LONG)) { Top(LinkState.LOST) }
    /** Reconnecting: no bar, the header's work indicator says "Reconnecting to the watch…". */
    @Test fun reconnectingLight() = snap("time_title_reconnecting", false, allowCut = setOf(LONG)) { Top(LinkState.RECONNECTING) }
    @Test fun reconnectingDark() = snap("time_title_reconnecting", true, allowCut = setOf(LONG)) { Top(LinkState.RECONNECTING) }
    @Test fun linkUpLight() = snap("time_title_link_up", false, allowCut = setOf(LONG)) { Top(LinkState.UP) }

    private companion object {
        /** A value longer than the row on purpose: it may end in "...". */
        const val LONG = "Zone 2, 120 to 150 bpm and a long text that needs several lines"
    }
}
