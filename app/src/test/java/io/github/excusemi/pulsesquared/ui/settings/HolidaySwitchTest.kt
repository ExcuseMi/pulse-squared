package io.github.excusemi.pulsesquared.ui.settings

import androidx.compose.ui.test.isToggleable
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Holiday switch turned on gives the dates it is told to bring back, not always a week. */
@RunWith(RobolectricTestRunner::class)
class HolidaySwitchTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun onBringsTheKeptDatesBack() {
        val today = LocalDate.of(2026, 11, 24)
        val kept = Holiday(today.minusDays(3), today.plusDays(20))
        var got: Holiday? = null
        rule.setContent { PulseSquaredTheme(darkTheme = false) { HolidayCardContent(null, today, again = { kept }) { got = it } } }
        rule.onAllNodes(isToggleable()).onFirst().performClick()
        assertEquals(kept, got)
    }
}
