package io.github.excusemi.pulsesquared.ui.routines

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.routines.HandKeep
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.catalog.CategoryContent
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.catalog.LocalSetBy
import io.github.excusemi.pulsesquared.ui.catalog.SetBy
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A setting a routine keeps, changed by hand: asked once (keep until tomorrow, or turn the routine off), not at every change. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class HandChangeUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val ui = CategoryUi(SettingsCatalog.WATCH, SaverState(shown = mapOf("auto_light" to true, "light_duration" to "short")), TestCaps.GBX_H5600, connected = true)
    private val by = SetBy("Watch light", "test-light-" + System.nanoTime())

    @Test fun askedOnceThenKeptWithoutAsking() {
        val changes = mutableListOf<Pair<String, Any>>()
        rule.setContent {
            PulseSquaredTheme {
                CompositionLocalProvider(LocalSetBy provides mapOf("auto_light" to by)) { CategoryContent(ui, onChange = { id, v -> changes += id to v }) }
            }
        }
        rule.onNodeWithText("By routine Watch light").assertExists()
        rule.onNodeWithTag("setting:Auto light").performClick()
        // Not changed until answered.
        rule.onNodeWithTag(HAND_ASK_TAG).assertExists()
        assertEquals(emptyList<Pair<String, Any>>(), changes)
        rule.onNodeWithText("Keep until tomorrow").performClick()
        assertEquals(listOf<Pair<String, Any>>("auto_light" to false), changes)
        rule.onNodeWithText("Yours until tomorrow, then routine Watch light").assertExists()
        // The second change: no question, kept again.
        rule.onNodeWithTag("setting:Auto light").performClick()
        rule.onNodeWithTag(HAND_ASK_TAG).assertDoesNotExist()
        assertEquals(2, changes.size)
    }

    @Test fun turningTheRoutineOffChangesTheSettingAndAsksNoMore() {
        val changes = mutableListOf<Pair<String, Any>>()
        rule.setContent {
            PulseSquaredTheme {
                CompositionLocalProvider(LocalSetBy provides mapOf("auto_light" to by)) { CategoryContent(ui, onChange = { id, v -> changes += id to v }) }
            }
        }
        rule.onNodeWithTag("setting:Auto light").performClick()
        rule.onNodeWithText("Turn the routine off").performClick()
        assertEquals(listOf<Pair<String, Any>>("auto_light" to false), changes)
        rule.onNodeWithText("By routine Watch light").assertDoesNotExist()
    }

    @Test fun keptUntilTheStartOfTomorrow() {
        val zone = ZoneId.of("Europe/Amsterdam")
        val now = ZonedDateTime.of(2026, 12, 8, 21, 30, 0, 0, zone)
        val until = HandKeep.tomorrow(now)
        assertEquals(ZonedDateTime.of(2026, 12, 9, 0, 0, 0, 0, zone).toInstant().toEpochMilli(), until)
        assertTrue(HandKeep.holds(until, until - 1))
        assertFalse(HandKeep.holds(until, until))
        assertFalse(HandKeep.holds(null, 0))
    }
}
