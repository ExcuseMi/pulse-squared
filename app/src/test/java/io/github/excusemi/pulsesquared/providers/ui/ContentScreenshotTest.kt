package io.github.excusemi.pulsesquared.providers.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.providers.core.ContentStore
import io.github.excusemi.pulsesquared.providers.core.SlotKind
import io.github.excusemi.pulsesquared.screenshots.ScreenshotTest
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.device.ON_THE_WATCH_TAG
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Watch tab > On the watch: the row (hidden without slots), the list of the family's slots with who fills each, a
 * slot page with a choice (an alternative is installed: the providers and Nobody) and one without (only the built-in:
 * no picker), with its last write and why.
 */
class ContentScreenshotTest : ScreenshotTest() {
    private val list = @Composable {
        OnTheWatchContent(OnTheWatchUi(listOf(
            SlotLine("FACE", "Watch face", "Filled by Automatic watch face", SlotKind.FACE),
            SlotLine("CUSTOM_ITEM", "Custom face item", "Filled by Next meeting", SlotKind.CUSTOM_ITEM),
            SlotLine("TIDE_PORT:1", "Tide port 1", "Filled by Tide", SlotKind.TIDE_PORT),
            SlotLine("TIDE_PORT:2", "Tide port 2", "Filled by Tide", SlotKind.TIDE_PORT),
            SlotLine("WORLD_CITY:1", "World city 1", "Filled by World time", SlotKind.WORLD_CITY),
            SlotLine("ALARM:4", "Alarm 4", "Filled by Wake-up alarms", SlotKind.ALARM),
        )), onBack = {})
    }
    private val listNl = @Composable {
        OnTheWatchContent(OnTheWatchUi(listOf(
            SlotLine("FACE", "Wijzerplaat", "Gevuld door Automatische wijzerplaat", SlotKind.FACE),
            SlotLine("CUSTOM_ITEM", "Onderdeel van de Custom-wijzerplaat", "Zoals ingesteld op het horloge", SlotKind.CUSTOM_ITEM),
            SlotLine("TIDE_PORT:1", "Getijhaven 1", "Gevuld door Getijden", SlotKind.TIDE_PORT),
            SlotLine("WORLD_CITY:1", "Wereldstad 1", "Gevuld door Wereldtijd", SlotKind.WORLD_CITY),
        )), onBack = {})
    }
    private val withChoice = @Composable {
        SlotContent(SlotUi(
            "Custom face item", "Filled by Automatic watch face",
            listOf(SlotOption("app:autoface", "Automatic watch face"), SlotOption("js:meeting", "Next meeting"), SlotOption(ContentStore.NOBODY, "Nobody (leave as set on the watch)")),
            selected = "app:autoface",
        ), onBack = {})
    }
    private val withChoiceNl = @Composable {
        SlotContent(SlotUi(
            "Onderdeel van de Custom-wijzerplaat", "Gevuld door Automatische wijzerplaat",
            listOf(SlotOption("app:autoface", "Automatische wijzerplaat"), SlotOption("js:meeting", "Volgende vergadering"), SlotOption(ContentStore.NOBODY, "Niemand (laten zoals ingesteld op het horloge)")),
            selected = "js:meeting",
        ), onBack = {})
    }
    private val only = @Composable {
        SlotContent(SlotUi("Tide port 1", "Filled by Tide", only = "Tide"), onBack = {})
    }
    private val onlyNl = @Composable {
        SlotContent(SlotUi("Getijhaven 1", "Gevuld door Getijden", only = "Getijden"), onBack = {})
    }
    // On the watch is a row of the Watch tab.
    private val device = @Composable {
        io.github.excusemi.pulsesquared.ui.device.DeviceContent(io.github.excusemi.pulsesquared.ui.device.DeviceUi(name = "CASIO GBX-H5600", model = "GBX-H5600",
            caps = io.github.excusemi.pulsesquared.TabCaps.of("CASIO GBX-H5600"), onTheWatch = "Watch face"), io.github.excusemi.pulsesquared.ui.device.DeviceLinks())
    }
    private val toRow = { composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.device.ON_THE_WATCH_ROW_TAG).performScrollTo(); Unit }

    @Test fun deviceRowLight() = snap("content_device", false, before = toRow, content = device)

    @Test fun noSlotsNoRow() {
        composeRule.setContent { io.github.excusemi.pulsesquared.ui.device.DeviceContent(io.github.excusemi.pulsesquared.ui.device.DeviceUi(name = "CASIO GBX-H5600"), io.github.excusemi.pulsesquared.ui.device.DeviceLinks()) }
        composeRule.onAllNodesWithTag(io.github.excusemi.pulsesquared.ui.device.ON_THE_WATCH_ROW_TAG).assertCountEquals(0)
    }

    @Test fun listLight() = snap("content_list", false, content = list)
    @Test fun listDark() = snap("content_list", true, content = list)
    @Test @Config(qualifiers = "+nl") fun listDutch() = snap("content_list_nl", false, content = listNl)
    @Test fun choiceLight() = snap("content_slot_choice", false, content = withChoice)
    @Test fun choiceDark() = snap("content_slot_choice", true, content = withChoice)
    @Test @Config(qualifiers = "+nl") fun choiceDutch() = snap("content_slot_choice_nl", false, content = withChoiceNl)
    @Test fun onlyLight() = snap("content_slot_only", false, content = only)
    @Test fun onlyDark() = snap("content_slot_only", true, content = only)
    @Test @Config(qualifiers = "+nl") fun onlyDutch() = snap("content_slot_only_nl", false, content = onlyNl)

    @Test fun onlyHasNoPicker() {
        composeRule.setContent { only() }
        composeRule.onAllNodesWithTag("slot-option:app:tide").assertCountEquals(0)
        composeRule.onAllNodesWithTag("slot-option:" + ContentStore.NOBODY).assertCountEquals(0)
    }

    @Test fun aChoiceListsNobody() {
        composeRule.setContent { withChoice() }
        composeRule.onAllNodesWithTag("slot-option:" + ContentStore.NOBODY).assertCountEquals(1)
        composeRule.onAllNodesWithTag("slot-option:js:meeting").assertCountEquals(1)
    }
}
