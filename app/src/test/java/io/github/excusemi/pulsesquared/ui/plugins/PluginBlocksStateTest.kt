package io.github.excusemi.pulsesquared.ui.plugins

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.plugin.api.UiBlock
import io.github.excusemi.pulsesquared.plugin.api.UiEvent
import io.github.excusemi.pulsesquared.plugin.api.UiTone
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A plugin's switch follows the plugin's answer, also a refusal with the same value; a value's tone is a mark, not coloured text. */
@RunWith(RobolectricTestRunner::class)
class PluginBlocksStateTest {
    @get:Rule val compose = createComposeRule()

    @Test fun aSwitchThePluginRefusedGoesBack() {
        val blocks = mutableStateOf(listOf<UiBlock>(UiBlock.Toggle("sync", "Sync", false)))
        val sent = mutableListOf<UiEvent>()
        compose.setContent { Column { PluginBlocks(blocks.value) { sent += it } } }
        val switch = compose.onAllNodes(isToggleable()).onFirst()
        switch.assertIsOff()
        switch.performClick()
        compose.onAllNodes(isToggleable()).onFirst().assertIsOn()
        assertEquals(listOf<UiEvent>(UiEvent.Toggle("sync", true)), sent)
        // The plugin answers with the same block as before (no new value reaches the page): it goes back to off.
        compose.runOnIdle { blocks.value = listOf(UiBlock.Toggle("sync", "Sync", false)) }
        compose.mainClock.advanceTimeBy(PLUGIN_TOGGLE_SETTLE_MS + 100)
        compose.onAllNodes(isToggleable()).onFirst().assertIsOff()
    }

    @Test fun aSwitchThePluginTookStaysOn() {
        val blocks = mutableStateOf(listOf<UiBlock>(UiBlock.Toggle("sync", "Sync", false)))
        compose.setContent { Column { PluginBlocks(blocks.value) { e -> if (e is UiEvent.Toggle) blocks.value = listOf(UiBlock.Toggle("sync", "Sync", e.value)) } } }
        compose.onAllNodes(isToggleable()).onFirst().performClick()
        compose.mainClock.advanceTimeBy(PLUGIN_TOGGLE_SETTLE_MS + 100)
        compose.onAllNodes(isToggleable()).onFirst().assertIsOn()
    }

    @Test fun aToneIsAMarkBesideTheValue() {
        val blocks = mutableStateOf(listOf<UiBlock>(UiBlock.Value("Stress", "72", tone = UiTone.BAD)))
        compose.setContent { Column { PluginBlocks(blocks.value, null) } }
        compose.onNodeWithTag(PLUGIN_TONE_MARK_TAG, useUnmergedTree = true).assertExists()
        compose.runOnIdle { blocks.value = listOf(UiBlock.Value("Stress", "30")) }
        compose.onNodeWithTag(PLUGIN_TONE_MARK_TAG, useUnmergedTree = true).assertDoesNotExist()
    }
}
