package io.github.excusemi.pulsesquared.ui.alarms

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.wakeup.Morning
import io.github.excusemi.pulsesquared.wakeup.MorningStep
import io.github.excusemi.pulsesquared.wakeup.MorningWhat
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Mornings list on the Alarms page: newest first, one line each, a tap shows the steps, the rest behind Show all. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class MorningsSectionTest {
    @get:Rule val compose = createComposeRule()

    private val first = Instant.parse("2026-11-29T08:00:00Z")
    private val mornings = (0L until 7L).map { d ->
        val at = first - Duration.ofDays(d)
        Morning(at, listOf(MorningStep(at, MorningWhat.RANG), MorningStep(at + Duration.ofMinutes(3), MorningWhat.PROOF_SUM), MorningStep(at + Duration.ofMinutes(4), MorningWhat.UP)))
    }

    private fun count(tag: String) = compose.onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size

    @Test fun aTapShowsTheStepsAndShowAllTheRest() {
        compose.setContent { MorningsSection(mornings, ZoneOffset.UTC) }
        compose.onNodeWithText("Sun, Nov 29", substring = true).assertExists()
        // Five shown, each with its one line (the time in the phone's own form).
        assertEquals(5, compose.onAllNodes(androidx.compose.ui.test.hasText("on the phone, stopped", substring = true)).fetchSemanticsNodes().size)
        assertEquals(0, count("morning:${(first - Duration.ofDays(6)).toEpochMilli()}"))
        assertEquals(0, compose.onAllNodes(androidx.compose.ui.test.hasText("Stopped with a sum")).fetchSemanticsNodes().size)
        compose.onNodeWithTag("morning:${first.toEpochMilli()}").performClick()
        compose.onNodeWithText("Stopped with a sum").assertExists()
        compose.onNodeWithText("Show all", ignoreCase = true).performClick()
        assertEquals(1, count("morning:${(first - Duration.ofDays(6)).toEpochMilli()}"))
    }

    @Test fun nothingBeforeTheFirstMorning() {
        compose.setContent { MorningsSection(emptyList()) }
        assertEquals(0, count("mornings"))
    }
}
