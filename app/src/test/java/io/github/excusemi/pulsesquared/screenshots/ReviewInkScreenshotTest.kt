package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.notifications.NotificationAccessCheck
import io.github.excusemi.pulsesquared.ui.design.ProblemText
import io.github.excusemi.pulsesquared.ui.settings.NotificationAccessBannerContent
import io.github.excusemi.pulsesquared.wakeup.WakeState
import io.github.excusemi.pulsesquared.wakeup.WakeUpAlarmContent
import io.github.excusemi.pulsesquared.wakeup.WakeUpProof
import java.time.Instant
import org.junit.Test
import org.robolectric.annotation.Config

/** Problem lines in ink with the icon in the status colour; titles and marks in ink. */
class ReviewInkScreenshotTest : ScreenshotTest() {
    private val alarm = Instant.parse("2026-11-27T05:45:00Z")

    @Composable
    private fun Rows() {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            NotificationAccessBannerContent(NotificationAccessCheck.WARNING, {})
            ProblemText(str(R.string.tidew_check_values))
            ProblemText(str(R.string.wakeup_watch_lost), style = MaterialTheme.typography.bodyMedium)
            io.github.excusemi.pulsesquared.conditions.NowLabel()
        }
    }

    private fun ring(name: String, dark: Boolean) = snap(name, dark) {
        WakeUpAlarmContent(WakeState.Ringing(alarm, alarm, WakeUpProof.WatchButton(3, 1), 2, false, 0), "06:45", watchConnected = false, now = java.time.ZonedDateTime.parse("2026-11-27T06:47:00+01:00[Europe/Amsterdam]"))
    }

    @Test fun rowsLight() = snap("review_ink_rows", false) { Rows() }
    @Test fun rowsDark() = snap("review_ink_rows", true) { Rows() }
    @Test @Config(qualifiers = "+nl") fun rowsDutch() = snap("review_ink_rows_nl", false) { Rows() }
    @Test fun ringLight() = ring("review_ink_ring_watch_lost", false)
    @Test fun ringDark() = ring("review_ink_ring_watch_lost", true)
    @Test @Config(qualifiers = "+nl") fun ringDutch() = ring("review_ink_ring_watch_lost_nl", false)
}
