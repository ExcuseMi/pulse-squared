package io.github.excusemi.pulsesquared

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.session.LinkState
import io.github.excusemi.pulsesquared.ui.watchhealth.ValueRow
import org.avmedia.gshockapi.io.WatchFaceCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The way to the watch list, the link bar, Home Assistant's entries and the removed decoding aids. */
@RunWith(RobolectricTestRunner::class)
// Real text measuring (as in the screenshot tests): the layout checks need true text widths.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class MainScreensUiTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun pressBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    @Test fun backOnTheTodayTabOpensTheWatchList() {
        var opened = 0
        rule.setContent { TodayTabBack(Screens.Today.route) { opened++ } }
        pressBack()
        assertEquals(1, opened)
    }

    @Test fun backOnAnotherTabStillGoesToToday() {
        var opened = 0
        var toToday = 0
        rule.setContent {
            BackHandler { toToday++ } // stands for the NavHost popping back to Today
            TodayTabBack(Screens.Settings.route) { opened++ }
        }
        pressBack()
        assertEquals("the watch list does not open", 0, opened)
        assertEquals(1, toToday)
    }

    @Test fun reconnectingShowsInTheHeaderNotAsABar() {
        io.github.excusemi.pulsesquared.ui.design.Work.reset()
        rule.setContent { LinkBarLayout(LinkState.RECONNECTING) { io.github.excusemi.pulsesquared.ui.design.SwScreen("Time") {} } }
        rule.onNodeWithTag(LINK_BAR_TAG).assertDoesNotExist()
        rule.onNodeWithTag("work-label", useUnmergedTree = true).assertTextEquals("Reconnecting to the watch…")
        assertEquals(listOf("Reconnecting to the watch…"), io.github.excusemi.pulsesquared.ui.design.Work.ops.value.map { it.label })
    }

    @Test fun reconnectingEndsInTheHeaderWhenTheLinkIsBack() {
        io.github.excusemi.pulsesquared.ui.design.Work.reset()
        var link by androidx.compose.runtime.mutableStateOf(LinkState.RECONNECTING)
        rule.setContent { LinkBarLayout(link) { Text("Time") } }
        rule.waitForIdle()
        assertEquals(1, io.github.excusemi.pulsesquared.ui.design.Work.ops.value.size)
        link = LinkState.LOST
        rule.waitForIdle()
        assertEquals("Watch disconnected is the bar, not work", 0, io.github.excusemi.pulsesquared.ui.design.Work.ops.value.size)
        rule.onNodeWithTag(LINK_BAR_TAG).assertExists()
        link = LinkState.UP
        rule.waitForIdle()
        rule.onNodeWithTag(LINK_BAR_TAG).assertDoesNotExist()
        assertEquals(0, io.github.excusemi.pulsesquared.ui.design.Work.ops.value.size)
    }

    @Test fun theLinkBarAndTheTitleBothShow() {
        rule.setContent { LinkBarLayout(LinkState.LOST) { Text("Time") } }
        val bar = rule.onNodeWithText("Watch disconnected")
        val title = rule.onNodeWithText("Time")
        bar.assertIsDisplayed()
        title.assertIsDisplayed()
        assertTrue(
            "the bar sits above the title, not over it",
            bar.getBoundsInRoot().bottom <= title.getBoundsInRoot().top,
        )
    }

    @Test fun theWatchFaceScreenHasNoDetailsControl() {
        val ui = io.github.excusemi.pulsesquared.ui.catalog.CategoryUi(io.github.excusemi.pulsesquared.catalog.SettingsCatalog.FACES,
            io.github.excusemi.pulsesquared.catalog.SaverState(shown = mapOf("watch_face" to "custom", "custom_slot" to "heart_rate")),
            io.github.excusemi.pulsesquared.catalog.TestCaps.H5600_PLAIN, connected = true)
        rule.setContent { io.github.excusemi.pulsesquared.ui.catalog.CategoryContent(ui) }
        rule.onNodeWithText("Watch face").assertExists()
        rule.onNodeWithText("Details").assertDoesNotExist()
        rule.onNodeWithText("Hide details").assertDoesNotExist()
        rule.onNodeWithText("For decoding only", substring = true).assertDoesNotExist()
    }

    @Test fun aLongValueDoesNotSqueezeTheTitle() {
        rule.setContent {
            Column(Modifier.width(360.dp)) {
                ValueRow("Target zone", ">", false, note = "Read only")
                ValueRow("Target zone", "Zone 2, 120 to 150 bpm and a long text that needs several lines", false, note = "Read only")
            }
        }
        val titles = rule.onAllNodesWithText("Target zone")
        val alone = titles[0].getBoundsInRoot()
        val long = titles[1].getBoundsInRoot()
        assertTrue("the title stays on one line ($long)", long.right - long.left > long.bottom - long.top)
        assertTrue("the title keeps its width next to a long value ($long vs $alone)", long.right - long.left >= alone.right - alone.left - 1.dp)
    }

    @Test fun settingsListsEachPluginWithItsStatusAndATapOpensIt() {
        var opened = 0
        val p = io.github.excusemi.pulsesquared.plugins.FakePlugin(status = "Not set up")
        rule.setContent { io.github.excusemi.pulsesquared.plugins.ui.PluginListRow(io.github.excusemi.pulsesquared.plugins.ui.PluginRow("fake", p, "On, not set up", on = true)) { opened++ } }
        rule.onNodeWithText("Home Assistant").assertIsDisplayed()
        rule.onNodeWithText("On, not set up").assertIsDisplayed()
        rule.onNodeWithText("Home Assistant").performClick()
        assertEquals(1, opened)
        rule.onAllNodes(androidx.compose.ui.test.isToggleable()).fetchSemanticsNodes().let { assertEquals("no switch on the row", 0, it.size) }
    }

    @Test fun theActionsCardShowsThePluginsLineOnlyWhileOn() {
        val p = io.github.excusemi.pulsesquared.plugins.FakePlugin()
        var on by androidx.compose.runtime.mutableStateOf(true)
        rule.setContent { io.github.excusemi.pulsesquared.plugins.ui.PluginActionCard(p, on, onSwitch = { on = it }, onOpenSettings = {}) }
        rule.onNodeWithText("Watch button:", substring = true).assertExists()
        on = false
        rule.waitForIdle()
        rule.onNodeWithText("Watch button:", substring = true).assertDoesNotExist()
    }
}
