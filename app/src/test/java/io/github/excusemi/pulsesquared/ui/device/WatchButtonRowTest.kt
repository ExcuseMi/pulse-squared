package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Group
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.model.StepDef
import io.github.excusemi.pulsesquared.screenshots.ScreenshotTest
import io.github.excusemi.pulsesquared.ui.routine.RoutineFixtures
import io.github.excusemi.pulsesquared.ui.routine.RoutineRow
import org.junit.Assert.assertEquals
import org.junit.Test

/** "Watch button" at the top of the Watch tab: what a press does, and where a tap goes. */
class WatchButtonRowTest : ScreenshotTest() {
    private val f = RoutineFixtures
    private val catalog get() = RoutineCatalog.of(f.catalog.triggers(), f.catalog.conditions(), f.catalog.steps() + StepDef(B.RING, "Ring the phone") + StepDef(B.PHOTO, "Take a photo"))

    private fun row(id: String, step: String, on: Boolean = true, trigger: String = B.BUTTON, name: String = id): RoutineRow {
        val r = Routine(id, name = name, on = on, trigger = Call(trigger), steps = listOf(StepCall("s1", Call(step))))
        return RoutineRow(r, name, Group.WATCH, RoutineHealth.of(r, catalog, f.refs))
    }

    private val ring get() = row("r1", B.RING, name = "Find it")
    private val photo get() = row("r2", B.PHOTO, name = "Snap")

    private val went = mutableListOf<String>()
    private val links = WatchButtonLinks({ went += it }, { went += "find" }, { went += "new" })

    private fun show(ui: WatchButtonUi) = composeRule.setContent { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks(), button = ui, buttonLinks = links) }

    @Test fun whatAPressDoesComesFromTheRoutinesThatAreOnAndWhole() {
        val rows = listOf(ring, photo, row("r3", B.PHOTO, on = false), row("r4", B.RING, trigger = B.CONNECTED), row("r5", "app:none/gone"))
        val ui = WatchButtonUi.of(rows, catalog, listOf("Test plugin"))
        assertEquals("only the button's, the ones off last", listOf("r1", "r2", "r5", "r3"), ui.routines.map { it.id })
        assertEquals(listOf("Ring the phone", "Take a photo", "Test plugin"), ui.now)
        assertEquals(emptyList<String>(), WatchButtonUi.of(listOf(row("r3", B.RING, on = false)), catalog).now)
    }

    @Test fun withNoneItDoesNothingYetAndOffersFindMyPhone() {
        show(WatchButtonUi())
        composeRule.onNodeWithText(str(R.string.device_button_nothing)).assertIsDisplayed()
        composeRule.onNodeWithTag(BUTTON_ROW_TAG).performClick()
        assertEquals("nothing is made by looking", emptyList<String>(), went)
        composeRule.onNodeWithTag(WATCH_BUTTON_FIND_TAG).performClick()
        assertEquals(listOf("find"), went)
    }

    @Test fun oneRoutineOpensAtOnce() {
        show(WatchButtonUi.of(listOf(ring), catalog))
        composeRule.onNodeWithText(str(R.string.device_button_does, "Ring the phone")).assertIsDisplayed()
        composeRule.onNodeWithTag(BUTTON_ROW_TAG).performClick()
        assertEquals(listOf("r1"), went)
    }

    @Test fun severalAreAList() {
        show(WatchButtonUi.of(listOf(ring, photo), catalog))
        composeRule.onNodeWithTag(BUTTON_ROW_TAG).performClick()
        composeRule.onNodeWithTag(WATCH_BUTTON_FIND_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(watchButtonRoutineTag("r1")).assertExists()
        composeRule.onNodeWithTag(watchButtonRoutineTag("r2")).performClick()
        assertEquals(listOf("r2"), went)
    }

    @Test fun aWatchWithoutTheButtonHasNoRow() {
        composeRule.setContent { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks()) }
        composeRule.onNodeWithTag(BUTTON_ROW_TAG).assertDoesNotExist()
    }

    @Test fun nothingLight() = snap("device_watch_button_none", false) { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks(), button = WatchButtonUi()) }
    @Test fun ringDark() = snap("device_watch_button_ring", true) { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks(), button = WatchButtonUi.of(listOf(ring), catalog)) }
    @Test fun choicesLight() = snap("device_watch_button_choices", false) { WatchButtonChoices(WatchButtonUi(), WatchButtonLinks()) }
}
