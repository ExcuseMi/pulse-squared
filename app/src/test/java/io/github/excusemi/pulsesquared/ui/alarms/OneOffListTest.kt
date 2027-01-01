package io.github.excusemi.pulsesquared.ui.alarms

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.wakeup.OneOff
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakePlanner
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The exceptions sheet: each day has its own bin, a tap asks another time or no alarm, a passed one is gone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class OneOffListTest {
    @get:Rule val compose = createComposeRule()

    private val today = LocalDate.of(2026, 11, 28)
    private val work = WakeAlarm("w", "Work", time = LocalTime.of(7, 0), days = WakeAlarm.EVERY_DAY)
    private val rang = OneOff(today, "w", LocalTime.of(8, 0))
    private val later = OneOff(LocalDate.of(2026, 12, 4), "w", LocalTime.of(6, 0))
    private val old = OneOff(LocalDate.of(2026, 12, 8), "w", null)
    private val all = listOf(rang, later, old)
    private val ui = AlarmsUi(listOf(work), oneOffs = all, today = today, shownOneOffs = WakePlanner.shown(all, LocalDateTime.of(2026, 11, 28, 20, 0)))

    @Test fun eachDayRemovesOnItsOwn() {
        var saved: List<OneOff>? = null
        compose.setContent { OneOffList(ui, { saved = it }) }
        compose.onNodeWithTag("oneoff-remove:2026-12-04").performClick()
        // Today's passed one stays stored for the planner until tomorrow, though not shown.
        assertEquals(listOf(rang, old), saved)
    }

    @Test fun aPassedDayIsNotShownAndAnOldNoAlarmStill() {
        compose.setContent { OneOffList(ui, {}) }
        assertEquals(0, compose.onAllNodes(androidx.compose.ui.test.hasTestTag("oneoff-remove:2026-11-28")).fetchSemanticsNodes().size)
        compose.onNodeWithTag("oneoff-remove:2026-12-08").assertExists()
        compose.onNodeWithText("No alarm").assertExists()
    }

    @Test fun aTapOffersNoAlarmAndKeepsIt() {
        var saved: List<OneOff>? = null
        compose.setContent { OneOffList(ui, { saved = it }) }
        compose.onNodeWithTag("setting:Fri, Dec 4").performClick()
        // The dialog's option, over the list's own "No alarm" of another day.
        compose.onAllNodes(androidx.compose.ui.test.hasText("No alarm") and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog())).onFirst().performClick()
        assertEquals(listOf(rang, old, later.copy(time = null)), saved)
    }

    /** A day of an alarm that is off says so on its row and in its dialog; of one that is on, nothing. */
    @Test fun anAlarmThatIsOffSaysSo() {
        val off = WakeAlarm("o", "Gym", on = false)
        val day = OneOff(LocalDate.of(2026, 12, 9), "o", LocalTime.of(6, 0))
        compose.setContent { OneOffList(ui.copy(alarms = listOf(work, off), oneOffs = all + day, shownOneOffs = listOf(later, day)), {}) }
        assertEquals(1, compose.onAllNodes(androidx.compose.ui.test.hasText("This alarm is off")).fetchSemanticsNodes().size)
        compose.onNodeWithTag("setting:Wed, Dec 9").performClick()
        assertEquals(2, compose.onAllNodes(androidx.compose.ui.test.hasText("This alarm is off")).fetchSemanticsNodes().size)
    }

    @Test fun anotherTimeOpensTheTime() {
        var saved: List<OneOff>? = null
        compose.setContent { OneOffList(ui, { saved = it }) }
        compose.onNodeWithTag("setting:Fri, Dec 4").performClick()
        compose.onNodeWithText("Another time").performClick()
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodes(androidx.compose.ui.test.hasText("Set time")).fetchSemanticsNodes().size)
        assertTrue(compose.onAllNodes(androidx.compose.ui.test.hasText("Cancel", ignoreCase = true)).fetchSemanticsNodes().isNotEmpty())
        compose.onNode(androidx.compose.ui.test.hasText("Cancel", ignoreCase = true)).performClick()
        assertEquals(null, saved)
    }
}
