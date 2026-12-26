package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** The header's one indicator: visible whenever an operation runs, on any screen, naming the newest with "+1" for more. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkIndicatorTest {
    @get:Rule val rule = createComposeRule()

    @Before fun clean() = Work.reset()

    private fun screen(refresh: (() -> Unit)? = null) = rule.setContent { PulseSquaredTheme { SwScreen("Page", onRefresh = refresh) {} } }

    @Test fun aTrackedLabelThatChangesEndsTheOldOneNotTheNewOne() {
        // "Saving VO2max…" then a second change ("Saving changes…") then done: the header must end up empty.
        var label by androidx.compose.runtime.mutableStateOf("Saving VO2max…")
        var active by androidx.compose.runtime.mutableStateOf(true)
        rule.setContent { TrackWork(active, label) }
        rule.waitForIdle()
        assertEquals(listOf("Saving VO2max…"), Work.ops.value.map { it.label })
        label = "Saving changes…"
        rule.waitForIdle()
        assertEquals(listOf("Saving changes…"), Work.ops.value.map { it.label })
        label = "Saving VO2max…"
        rule.waitForIdle()
        active = false
        rule.waitForIdle()
        assertEquals(emptyList<String>(), Work.ops.value.map { it.label })
    }

    @Test fun anOperationAnywhereShowsOnAScreenWithoutARefresh() {
        screen()
        rule.onNodeWithTag("work").assertDoesNotExist()
        Work.start("Reading steps…")
        rule.waitForIdle()
        rule.onNodeWithTag("work").assertExists()
        rule.onNodeWithTag("work-label", useUnmergedTree = true).assertTextEquals("Reading steps…")
        Work.end("Reading steps…")
        rule.waitForIdle()
        rule.onNodeWithTag("work").assertDoesNotExist()
    }

    @Test fun twoOperationsShowTheNewestWithoutACount() {
        Work.clock = { 1L }
        Work.start("Reading steps…")
        Work.clock = { 2L }
        Work.start("Saving Step goal…", save = true)
        screen(refresh = {})
        rule.onNodeWithTag("work-label", useUnmergedTree = true).assertTextEquals("Saving Step goal…")
        // No "+1": it meant nothing to the reader.
        rule.onNodeWithTag("work-more", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("refresh").assertDoesNotExist()
        Work.clock = System::currentTimeMillis
    }

    @Test fun theScreensOwnReadIsAnOperation() {
        rule.setContent { PulseSquaredTheme { SwScreen("Alarms", refreshing = true, readingLabel = "Reading alarms…") {} } }
        rule.onNodeWithTag("work-label", useUnmergedTree = true).assertTextEquals("Reading alarms…")
        assertEquals(listOf("Reading alarms…"), Work.ops.value.map { it.label })
    }

    @Test fun aFailedSaveSaysWhyAndATapRetries() {
        var retried = 0
        screen(refresh = {})
        Work.start("Saving Step goal…", save = true)
        Work.end("Saving Step goal…", failed = "the watch did not answer", retry = { retried++ })
        rule.waitForIdle()
        rule.onNodeWithTag("work-failed").performClick()
        assertEquals(1, retried)
    }

    @Test fun idleIsTheSyncIconThatReadsAgain() {
        var reads = 0
        screen(refresh = { reads++ })
        rule.onNodeWithTag("refresh").performClick()
        assertEquals(1, reads)
    }

    @Test fun theSameWorkFromTwoPlacesIsOneOperation() {
        Work.start("Reading steps…")
        Work.start("Reading steps…")
        assertEquals(1, Work.ops.value.size)
        Work.end("Reading steps…")
        assertEquals(1, Work.ops.value.size)
        Work.end("Reading steps…")
        assertEquals(0, Work.ops.value.size)
    }

    @Test fun readingAndWritingHaveTheirOwnPicture() {
        screen()
        Work.start("Reading steps…")
        rule.onNodeWithTag("work-reading", useUnmergedTree = true).assertExists()
        Work.end("Reading steps…")
        Work.start("Saving Step goal…", save = true)
        rule.onNodeWithTag("work-writing", useUnmergedTree = true).assertExists()
        Work.end("Saving Step goal…")
        // The link itself goes neither way.
        Work.start("Reconnecting…", way = Work.Way.WAIT)
        rule.onNodeWithTag("work").assertExists()
        rule.onNodeWithTag("work-reading", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("work-writing", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun wordsThatDoNotFitAreLeftToThePictureAndTheScreenReader() {
        val label = "Reading the watch's notification settings and all of its alarms…"
        screen()
        Work.start(label)
        rule.onNodeWithTag("work-label", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("work").assertContentDescriptionEquals(label)
    }
}
