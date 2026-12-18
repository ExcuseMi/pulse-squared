package io.github.excusemi.pulsesquared.ui.common

import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import java.time.LocalDate
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Sleep and a measure's history left open over midnight: their "today" moves on, so last night is the right one. */
@RunWith(RobolectricTestRunner::class)
class TodayTickTest {
    @get:Rule val compose = createComposeRule()
    private var day = LocalDate.of(2026, 12, 17)

    @After fun reset() { TodayTick.today = LocalDate::now }

    @Test fun todayMovesOnAtMidnightWhileThePageStays() {
        TodayTick.today = { day }
        compose.mainClock.autoAdvance = false
        compose.setContent { Text(rememberToday().toString()) }
        compose.onNodeWithText("2026-12-17").assertExists()
        day = day.plusDays(1)
        compose.mainClock.advanceTimeBy(TodayTick.CHECK_MS + 100)
        compose.onNodeWithText("2026-12-18").assertExists()
    }
}
