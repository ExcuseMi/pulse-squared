package io.github.excusemi.pulsesquared.ui.catalog

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.ui.design.Work
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * While the watch is away a watch setting can still be changed. The change that waits shows only in the header's one
 * indicator ("Saving Auto light…"), as every other save: the row has no line or cancel of its own.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class WaitingRowTest {
    @get:Rule val compose = createComposeRule()

    @Before fun clean() = Work.reset()

    private fun ui(waiting: Set<String>, checking: Set<String> = emptySet()) = CategoryUi(
        SettingsCatalog.WATCH,
        SaverState(shown = mapOf("auto_light" to true, "light_duration" to "short"), waiting = waiting, checking = checking),
        TestCaps.H5600_PLAIN, connected = false, read = true,
    )

    @Test fun aWaitingChangeShowsInTheHeaderNotInTheRow() {
        val changes = mutableListOf<Pair<String, Any>>()
        compose.setContent { CategoryContent(ui(setOf("auto_light")), onChange = { id, v -> changes += id to v }) }
        compose.waitForIdle()
        compose.onNodeWithText("Waits for the watch").assertDoesNotExist()
        compose.onNodeWithText("Cancel").assertDoesNotExist()
        assertTrue(Work.ops.value.any { it.label == "Saving Auto light…" })
        compose.onNodeWithTag("setting:Auto light").assertIsEnabled().performClick()
        assertEquals(listOf("auto_light" to false), changes)
    }

    @Test fun aChangeBeingCheckedShowsInTheHeaderToo() {
        compose.setContent { CategoryContent(ui(emptySet(), checking = setOf("auto_light"))) }
        compose.waitForIdle()
        compose.onNodeWithTag("checking").assertDoesNotExist()
        assertTrue(Work.ops.value.any { it.label == "Saving Auto light…" })
    }

    @Test fun nothingWaitingNothingInTheHeader() {
        compose.setContent { CategoryContent(ui(emptySet())) }
        compose.waitForIdle()
        assertTrue(Work.ops.value.none { it.label.startsWith("Saving") })
    }
}
