package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.ui.catalog.CategoryContent
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.watchmodes.WatchModesPage
import io.github.excusemi.pulsesquared.watchmodes.WatchModesUi
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Watch functions of a GBX-H5600 (its list as read: the manual's order), the same with Tide hidden, a row being
 * dragged, and Profile and goals with the wrist and wear detection. Drag, switch and screen reader moves.
 */
class WatchModesScreenshotTest : ScreenshotTest() {
    private val nowMs = ZonedDateTime.of(2026, 12, 4, 14, 20, 0, 0, ZoneId.of("Europe/Brussels")).toInstant().toEpochMilli()
    private val gbx = listOf(0x01, 0x09, 0x13, 0x02, 0x0A, 0x08, 0x0E, 0x0F, 0x10, 0x11, 0x07, 0x03, 0x05, 0x06)

    private val read = WatchModesUi(onWatch = gbx, readAtMs = nowMs - 60_000L, seen = gbx, connected = true, nowMs = nowMs)
    private val hidden = read.copy(onWatch = listOf(0x01, 0x09, 0x02, 0x0A, 0x08, 0x0F, 0x0E, 0x10, 0x11, 0x07, 0x03, 0x05, 0x06))
    private val notRead = WatchModesUi(connected = false, nowMs = nowMs)

    @Test fun readLight() = snap("watchmodes_read", false) { WatchModesPage(read) }
    @Test fun readDark() = snap("watchmodes_read", true) { WatchModesPage(read) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun readDutch() = snap("watchmodes_read_nl_360", false) { WatchModesPage(read) }
    @Test fun hiddenLight() = snap("watchmodes_hidden", false) { WatchModesPage(hidden) }
    @Test fun hiddenDark() = snap("watchmodes_hidden", true) { WatchModesPage(hidden) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun hiddenDutch() = snap("watchmodes_hidden_nl_360", false) { WatchModesPage(hidden) }
    @Test fun notReadLight() = snap("watchmodes_not_read", false) { WatchModesPage(notRead) }

    /** Heart rate held by its handle, halfway past Tide. */
    @Test fun draggingLight() = snap("watchmodes_dragging", false, before = {
        val h = rowHeight()
        composeRule.onNodeWithTag("watchmodes-handle:2").performTouchInput { down(center); repeat(6) { moveBy(Offset(0f, -h * 0.12f)) } }
        composeRule.mainClock.advanceTimeBy(2_000)
        composeRule.waitForIdle()
    }) { WatchModesPage(read) }

    private fun rowHeight() = composeRule.onNodeWithTag("watchmodes-fn:2").fetchSemanticsNode().size.height.toFloat()

    /** Time and date is not on the page; Notifications is, with no handle, switch or moves. */
    @Test fun timeIsOffThePageAndNotificationsIsFixed() {
        composeRule.setContent { WatchModesPage(read) }
        composeRule.onNodeWithTag("watchmodes-fn:1").assertDoesNotExist()
        composeRule.onNodeWithTag("watchmodes-fn:9").assertIsDisplayed()
        composeRule.onNodeWithTag("watchmodes-handle:9").assertDoesNotExist()
        composeRule.onAllNodes(hasAnyAncestor(hasTestTag("watchmodes-fn:9")) and isToggleable()).assertCountEquals(0)
        assertEquals(null, composeRule.onNodeWithTag("watchmodes-fn:9").fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions))
        composeRule.onNodeWithTag("watchmodes-send").assertDoesNotExist()
    }

    /** A drag over two rows gives one new order, on the drop; nothing while it moves. */
    @Test fun aDragGivesOneOrderOnTheDrop() {
        val orders = mutableListOf<List<Int>>()
        val moves = mutableListOf<Pair<Int, Int>>()
        composeRule.setContent { WatchModesPage(read, onReorder = { orders += it }, onMove = { c, by -> moves += c to by }) }
        val h = rowHeight()
        composeRule.onNodeWithTag("watchmodes-fn:15").performScrollTo()
        composeRule.onNodeWithTag("watchmodes-handle:15").performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(0f, -h * 0.26f)) }
            assertEquals(emptyList<List<Int>>(), orders)
            up()
        }
        composeRule.waitForIdle()
        // Timer (fifth of the movable ones) passed Stopwatch and Breathing.
        assertEquals(listOf(listOf(0x01, 0x09, 0x13, 0x02, 0x0A, 0x0F, 0x08, 0x0E, 0x10, 0x11, 0x07, 0x03, 0x05, 0x06)), orders)
        assertEquals(emptyList<Pair<Int, Int>>(), moves)
    }

    /** A long press anywhere on the row drags it too; a short drag that passes no row gives nothing. */
    @Test fun aLongPressDragsTheRowAndASmallDragGivesNothing() {
        val orders = mutableListOf<List<Int>>()
        composeRule.setContent { WatchModesPage(read, onReorder = { orders += it }) }
        val h = rowHeight()
        composeRule.onNodeWithTag("watchmodes-handle:2").performTouchInput { down(center); moveBy(Offset(0f, h * 0.3f)); up() }
        composeRule.waitForIdle()
        assertEquals(emptyList<List<Int>>(), orders)
        composeRule.onNodeWithTag("watchmodes-fn:2").performTouchInput {
            down(Offset(width * 0.5f, height * 0.5f))
            advanceEventTime(1000)
            repeat(4) { moveBy(Offset(0f, -h * 0.3f)) }
            up()
        }
        composeRule.waitForIdle()
        assertEquals(listOf(listOf(0x01, 0x09, 0x02, 0x13, 0x0A, 0x08, 0x0E, 0x0F, 0x10, 0x11, 0x07, 0x03, 0x05, 0x06)), orders)
    }

    /** Screen readers move a row with Move up and Move down; the first and last have only the one that fits. */
    @Test fun screenReadersMoveUpAndDown() {
        val moves = mutableListOf<Pair<Int, Int>>()
        composeRule.setContent { WatchModesPage(read, onMove = { c, by -> moves += c to by }) }
        fun labels(code: Int) = composeRule.onNodeWithTag("watchmodes-fn:$code").fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        assertEquals(listOf("Move down"), labels(0x13))
        assertEquals(listOf("Move up", "Move down"), labels(0x0F))
        assertEquals(listOf("Move up"), labels(0x06))
        fun act(code: Int, label: String) = composeRule.runOnIdle {
            composeRule.onNodeWithTag("watchmodes-fn:$code").fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }.action()
        }
        act(0x0F, "Move up")
        act(0x0F, "Move down")
        assertEquals(listOf(0x0F to -1, 0x0F to 1), moves)
    }

    /** A switch hides a function, and one in the hidden group shows it again. */
    @Test fun switchesShowAndHide() {
        val shows = mutableListOf<Pair<Int, Boolean>>()
        composeRule.setContent { WatchModesPage(hidden, onShow = { c, on -> shows += c to on }) }
        composeRule.onNode(hasAnyAncestor(hasTestTag("watchmodes-fn:2")) and isToggleable()).performClick()
        composeRule.onNode(hasAnyAncestor(hasTestTag("watchmodes-fn:19")) and isToggleable()).performScrollTo().performClick()
        assertEquals(listOf(0x02 to false, 0x13 to true), shows)
    }

    private val wristValues = mapOf<String, Any>(
        "profile_height_cm" to 178, "profile_weight_kg" to 74, "profile_birth_date" to "1990-04-21", "profile_sex" to "male",
        "wrist_side" to "left", "wear_detection" to false,
    )
    private val wrist = CategoryUi(SettingsCatalog.HEALTH, SaverState(shown = wristValues, confirmed = wristValues), TestCaps.GBX_H5600, connected = true)

    @Test fun wristLight() = snap("profile_wrist", false) { CategoryContent(wrist) }
    @Test fun wristDark() = snap("profile_wrist", true) { CategoryContent(wrist) }
    @Test @Config(qualifiers = "+nl") fun wristDutch() = snap("profile_wrist_nl", false) { CategoryContent(wrist) }
}
