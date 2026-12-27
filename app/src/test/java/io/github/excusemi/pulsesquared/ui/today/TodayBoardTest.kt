package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.History
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.plugin.api.PluginCard
import io.github.excusemi.pulsesquared.plugin.api.UiBlock
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.detail.Measure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** Moving Today's cards with a finger: the long press, where a card lands, and that a tap and a scroll stay what they were. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class TodayBoardTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val today = LocalDate.of(2026, 11, 24)
    private val ui = TodayUi(steps = 6420, goal = 8000, distanceKm = 4.7f, kcal = 312, activeMin = 48, hrNow = 64, hrRest = 52, hrMin = 47, hrMax = 131)
    private val start = TodayLayout(listOf(listOf("distance", "energy", "active"), listOf("resting", "streak"), listOf("oxygen"), listOf("battery"), listOf("alarm")) +
        TodayCards.ALL.filter { it !in SHOWN }.map { listOf(it) }, TodayCards.ALL.toSet() - SHOWN)
    private var layout by mutableStateOf<StoredLayout?>(start)
    private var plugins by mutableStateOf(emptyList<TodayPluginCard>())
    private var shownUi by mutableStateOf(ui)
    private var changes = 0
    private var refreshed = 0
    private var watch by mutableStateOf("a")
    /** Watch b's layout. */
    private var other by mutableStateOf<StoredLayout?>(null)
    private var clock by mutableStateOf(java.time.LocalDateTime.of(2026, 11, 24, 18, 30))
    private val days = mutableListOf<LocalDate>()
    private var withTide = false
    private var built = 0
    /** A card that loads once it is there, as the tide card. */
    @androidx.compose.runtime.Composable
    private fun Tide() {
        androidx.compose.runtime.remember { built++ }
        androidx.compose.material3.Text("Tide", androidx.compose.ui.Modifier)
    }
    private val opened = mutableListOf<Measure>()

    private fun show() = rule.setContent {
        PulseSquaredTheme(darkTheme = false) {
            val saves = watch
            TodayContent(shownUi, today = today, now = clock, layout = if (saves == "a") layout else other, watch = saves, editing = false,
                onLayout = { if (saves == "a") layout = it else other = it; changes++ }, tide = if (!withTide) null else ({ Tide() }), onOpenDay = { days += it }, onOpenDetail = { opened += it }, pluginCards = plugins, onRefresh = { refreshed++ })
        }
    }

    private fun rows() = (layout as TodayLayout).let { l -> l.rows.map { r -> r.filter { it !in l.hidden } }.filter { it.isNotEmpty() } }
    private fun box(id: String) = rule.onNodeWithTag("today-card:$id").getUnclippedBoundsInRoot()
    private fun Offset.Companion.of(x: androidx.compose.ui.unit.Dp, y: androidx.compose.ui.unit.Dp) = with(rule.density) { Offset(x.toPx(), y.toPx()) }
    private fun center(id: String) = box(id).let { Offset.of((it.left + it.right) / 2, (it.top + it.bottom) / 2) }
    private fun touch(block: TouchInjectionScope.() -> Unit) = rule.onRoot().performTouchInput(block)

    private fun TouchInjectionScope.hold(at: Offset) { down(at); advanceEventTime(700); move() }
    private fun TouchInjectionScope.drag(to: Offset) { repeat(8) { i -> val from = currentPosition()!!; moveTo(from + (to - from) / (8f - i)) } }

    private fun carry(id: String, to: Offset) {
        val from = center(id)
        touch { hold(from) }
        rule.waitForIdle()
        touch { drag(to) }
        rule.waitForIdle()
    }

    @Test fun droppedBetweenRowsItGetsItsOwnRowAndIsBig() {
        show()
        val gap = (box("resting").bottom + box("oxygen").top) / 2
        carry("energy", Offset.of(200.dp, gap))
        assertEquals("nothing changes before it is let go", 0, changes)
        touch { up() }
        rule.waitForIdle()
        assertEquals(listOf(listOf("distance", "active"), listOf("resting", "streak"), listOf("energy"), listOf("oxygen"), listOf("battery"), listOf("alarm")), rows())
        assertEquals(1, changes)
        rule.onNodeWithTag("roomy-card:energy", useUnmergedTree = true).assertExists()
        // The page is the normal page again: the next tap opens.
        rule.onNodeWithTag("today-card:energy").performTouchInput { click() }
        assertEquals(listOf(Measure.ENERGY), opened)
    }

    @Test fun droppedBesideACardItJoinsTheRowAndIsSmall() {
        show()
        val oxygen = box("oxygen")
        carry("battery", Offset.of(oxygen.right - 40.dp, (oxygen.top + oxygen.bottom) / 2))
        touch { up() }
        rule.waitForIdle()
        assertEquals(listOf(listOf("distance", "energy", "active"), listOf("resting", "streak"), listOf("oxygen", "battery"), listOf("alarm")), rows())
        rule.onNodeWithTag("small-card:battery", useUnmergedTree = true).assertExists()
    }

    @Test fun droppedOnAFullRowItChangesPlaces() {
        show()
        carry("oxygen", center("energy"))
        touch { up() }
        rule.waitForIdle()
        assertEquals(listOf(listOf("distance", "oxygen", "active"), listOf("resting", "streak"), listOf("energy"), listOf("battery"), listOf("alarm")), rows())
    }

    @Test fun undoPutsBackExactlyWhatWasThere() {
        val old = OldLayout(listOf(OldPlace("night", half = true), OldPlace("workout", half = true), OldPlace("heart", shown = false)))
        layout = old
        show()
        val b = box("workout")
        carry("night", Offset.of(200.dp, b.bottom + 40.dp))
        touch { up() }
        rule.waitForIdle()
        assertTrue(layout is TodayLayout)
        rule.onNodeWithText(rule.activity.getString(R.string.sg_undo)).assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals(old, layout)
    }

    private val undo get() = rule.activity.getString(R.string.sg_undo)

    @Test fun undoEndsWithAnyOtherChangeOfTheLayout() {
        show()
        carry("oxygen", center("energy"))
        touch { up() }
        rule.waitForIdle()
        rule.onNodeWithText(undo).assertIsDisplayed()
        // Elsewhere a card is hidden meanwhile.
        val now = TodayCards.remove(layout as TodayLayout, "alarm")
        layout = now
        rule.waitForIdle()
        rule.onNodeWithText(undo).assertDoesNotExist()
        assertEquals(now, layout)
    }

    @Test fun undoStaysWhenEditingBegins() {
        show()
        carry("oxygen", center("energy"))
        touch { up() }
        rule.waitForIdle()
        rule.onNodeWithTag("today-edit").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("today-edit-top").assertExists()
        // The layout is still what the move made it: its Undo stays.
        rule.onNodeWithText(undo).performClick()
        rule.waitForIdle()
        assertEquals(start, layout)
    }

    @Test fun undoAndADragNeverReachAnotherWatch() {
        val theirs = TodayLayout(listOf(listOf("steps"), listOf("oxygen"), listOf("battery"), listOf("alarm")), TodayCards.ALL.toSet() - setOf("steps", "oxygen", "battery", "alarm"))
        other = theirs
        show()
        carry("oxygen", center("energy"))
        touch { up() }
        rule.waitForIdle()
        val mine = layout
        watch = "b"
        rule.waitForIdle()
        rule.onNodeWithText(undo).assertDoesNotExist()
        assertEquals(theirs, other)
        // A card in hand when the watch changes: nothing lands on either.
        carry("battery", center("oxygen"))
        watch = "a"
        rule.waitForIdle()
        touch { moveBy(Offset(0f, 40f)); up() }
        rule.waitForIdle()
        assertEquals(theirs, other)
        assertEquals(mine, layout)
    }

    @Test fun aLiftedCardKeepsWhatItShows() {
        withTide = true
        layout = TodayLayout(listOf(listOf("heart"), listOf("tide"), listOf("oxygen")) + TodayCards.ALL.filter { it !in setOf("heart", "tide", "oxygen") }.map { listOf(it) },
            TodayCards.ALL.toSet() - setOf("heart", "tide", "oxygen"))
        show()
        val year = rule.activity.getString(R.string.detail_range_year)
        rule.onNodeWithText(year).performClick()
        rule.waitForIdle()
        // Only a period says that it has no days; Today has its numbers.
        fun chosen() = rule.onNodeWithText(rule.activity.getString(R.string.today_hr_period_empty)).assertExists()
        chosen()
        // Held and let go, then moved to a row of its own.
        val label = box("heart").let { Offset.of(it.left + 60.dp, it.top + 24.dp) }
        touch { hold(label) }
        rule.waitForIdle()
        chosen()
        touch { up() }
        rule.waitForIdle()
        rule.onNodeWithTag("today-edit-top-done").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("today-edit-top").assertDoesNotExist()
        chosen()
        touch { hold(center("tide")) }
        rule.waitForIdle()
        touch { drag(Offset.of(200.dp, box("oxygen").bottom + 30.dp)); up() }
        rule.waitForIdle()
        assertEquals(listOf(listOf("heart"), listOf("oxygen"), listOf("tide")), rows())
        assertEquals("the card was built once", 1, built)
        // Small beside another card and big again: still the year.
        layout = TodayCards.drop(layout as TodayLayout, rows(), "heart", Drop.Beside("oxygen", after = true))
        rule.waitForIdle()
        rule.onNodeWithTag("small-card:heart", useUnmergedTree = true).assertExists()
        layout = TodayCards.drop(layout as TodayLayout, rows(), "heart", Drop.Between("oxygen"))
        rule.waitForIdle()
        chosen()
    }

    @Test @Config(qualifiers = "w320dp-h1400dp-420dpi", fontScale = 2f) fun aRowInALargeFontTakesACardAboveOrUnderItsCards() {
        layout = TodayLayout(listOf(listOf("oxygen"), listOf("distance", "resting")) + TodayCards.ALL.filter { it !in setOf("oxygen", "distance", "resting") }.map { listOf(it) },
            TodayCards.ALL.toSet() - setOf("oxygen", "distance", "resting"))
        show()
        assertTrue("the row is stacked", box("resting").top >= box("distance").bottom)
        // At the right, over the upper half of the first card: above it, not after it.
        val d = box("distance")
        carry("oxygen", Offset.of(d.right - 20.dp, d.top + (d.bottom - d.top) * 0.42f))
        assertTrue("a free place as tall as a card is open above it", box("distance").top - d.top >= d.bottom - d.top)
        touch { up() }
        rule.waitForIdle()
        assertEquals(listOf(listOf("oxygen", "distance", "resting")), rows())
        assertTrue(box("oxygen").bottom <= box("distance").top)
    }

    private val chart = listOf(2, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000).map { org.avmedia.gshockapi.model.HeartRateSlot(today.atStartOfDay().plusMinutes(it.toLong()), 60 + it % 7) }
    private fun plot() = rule.onNodeWithTag("today-heart-fine-chart", useUnmergedTree = true).getUnclippedBoundsInRoot()

    @Test fun aFingerThatMovesTheChartsCursorNeverLiftsTheCard() {
        shownUi = ui.copy(slots = chart)
        layout = TodayLayout(listOf(listOf("heart"), listOf("oxygen")) + TodayCards.ALL.filter { it != "heart" && it != "oxygen" }.map { listOf(it) }, TodayCards.ALL.toSet() - setOf("heart", "oxygen"))
        show()
        val p = plot()
        val y = (p.top + p.bottom) / 2
        touch { down(Offset.of(p.left + 40.dp, y)); advanceEventTime(200); repeat(4) { moveBy(Offset(30f, 0f)) }; advanceEventTime(1500); move() }
        rule.waitForIdle()
        rule.onNodeWithTag("today-heart-value", useUnmergedTree = true).assertExists()
        touch { drag(Offset.of(200.dp, box("oxygen").bottom + 20.dp)); up() }
        rule.waitForIdle()
        assertEquals(0, changes)
        // Held still first: the card is lifted.
        touch { hold(Offset.of(p.left + 40.dp, y)) }
        rule.waitForIdle()
        touch { drag(Offset.of(200.dp, box("oxygen").bottom + 20.dp)); up() }
        rule.waitForIdle()
        assertEquals(listOf(listOf("oxygen"), listOf("heart")), rows())
    }

    @Test fun theChartsCursorStaysWithTheFingerWhenTheMinuteChanges() {
        shownUi = ui.copy(slots = chart)
        layout = TodayLayout(listOf(listOf("heart")) + TodayCards.ALL.filter { it != "heart" }.map { listOf(it) }, TodayCards.ALL.toSet() - "heart")
        show()
        val p = plot()
        val y = (p.top + p.bottom) / 2
        fun read() = rule.onNodeWithTag("today-heart-value", useUnmergedTree = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].single().text
        touch { down(Offset.of(p.left + 20.dp, y)); repeat(4) { moveBy(Offset(30f, 0f)) } }
        rule.waitForIdle()
        val before = read()
        clock = clock.plusMinutes(1)
        rule.waitForIdle()
        touch { repeat(4) { moveBy(Offset(60f, 0f)) } }
        rule.waitForIdle()
        assertTrue("$before to ${read()}", read() != before)
        touch { up() }
    }

    @Test fun theBreathingCardOpensTheDayOfItsExercise() {
        val at = today.minusDays(2).atTime(21, 5)
        shownUi = ui.copy(breathing = io.github.excusemi.pulsesquared.history.BreathingShown(at, 300, 120, 90, 60))
        layout = TodayLayout(listOf(listOf("breathing", "oxygen")) + TodayCards.ALL.filter { it != "breathing" && it != "oxygen" }.map { listOf(it) }, TodayCards.ALL.toSet() - setOf("breathing", "oxygen"))
        show()
        rule.onNodeWithTag("small-card:breathing").performClick()
        assertEquals(listOf(at.toLocalDate()), days)
    }

    @Test fun aLongPressWithoutAMoveEditsAndOpensNothing() {
        show()
        val at = center("oxygen")
        touch { hold(at); up() }
        rule.waitForIdle()
        assertEquals(0, changes)
        assertEquals(emptyList<Measure>(), opened)
        rule.onNodeWithTag("today-edit-top").assertExists()
        rule.onNodeWithTag("today-edit-top-done").performClick()
        rule.waitForIdle()
        // Back at its own place after a move: neither.
        carry("oxygen", center("alarm"))
        touch { drag(at); up() }
        rule.waitForIdle()
        assertEquals(0, changes)
        rule.onNodeWithTag("today-edit-top").assertDoesNotExist()
    }

    // ---- editing

    private fun edit() { rule.onNodeWithTag("today-edit-pencil").performClick(); rule.waitForIdle() }
    private fun handle(first: String) = rule.onNodeWithTag("today-row:$first").getUnclippedBoundsInRoot().let { Offset.of((it.left + it.right) / 2, (it.top + it.bottom) / 2) }

    @Test fun aRowMovesWholeByItsHandleAndUndoPutsItBack() {
        show()
        edit()
        val to = box("battery")
        val from = handle("distance")
        touch { down(from) }
        touch { drag(Offset.of(200.dp, to.bottom - 4.dp)) }
        rule.waitForIdle()
        assertEquals("nothing changes before it is let go", 0, changes)
        touch { up() }
        rule.waitForIdle()
        assertEquals(listOf(listOf("resting", "streak"), listOf("oxygen"), listOf("battery"), listOf("distance", "energy", "active"), listOf("alarm")), rows())
        assertTrue("it lies there", box("energy").top > box("battery").top)
        rule.onNodeWithText(undo).performClick()
        rule.waitForIdle()
        assertEquals(start, layout)
        // Dragged back to where it was: nothing.
        changes = 0
        val again = handle("oxygen")
        touch { down(again); drag(handle("alarm")); drag(again); up() }
        rule.waitForIdle()
        assertEquals(0, changes)
    }

    @Test fun whileEditingATapOpensNothingTheXRemovesAndAShortHoldMoves() {
        show()
        edit()
        rule.onNodeWithTag("today-card:oxygen").performTouchInput { click(Offset(width * 0.3f, height * 0.6f)) }
        assertEquals(emptyList<Measure>(), opened)
        rule.onNodeWithTag("today-remove:energy").performTouchInput { down(center); advanceEventTime(400); up() }
        rule.waitForIdle()
        assertEquals("a slow press on the x is a press", listOf("distance", "active"), rows()[0])
        val gap = (box("resting").bottom + handle("oxygen").let { with(rule.density) { it.y.toDp() } }) / 2
        val from = center("active")
        touch { down(from); advanceEventTime(220); move() }
        rule.waitForIdle()
        touch { drag(Offset.of(200.dp, gap)); up() }
        rule.waitForIdle()
        assertEquals(listOf(listOf("distance"), listOf("resting", "streak"), listOf("active"), listOf("oxygen")), rows().take(4))
        // Back ends it, and the cards open again.
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithTag("today-edit-top").assertDoesNotExist()
        rule.onNodeWithTag("today-card:distance").performTouchInput { click() }
        assertEquals(listOf(Measure.DISTANCE), opened)
    }

    @Test fun theXStandsInsideItsCardAndNothingChangesSize() {
        show()
        val ids = rows().flatten()
        fun size(id: String) = box(id).let { (it.right - it.left) to (it.bottom - it.top) }
        val before = ids.associateWith(::size)
        edit()
        for (id in ids) {
            val card = box(id)
            val x = rule.onNodeWithTag("today-remove:$id").getUnclippedBoundsInRoot()
            assertTrue("$id: 48 dp to touch", x.right - x.left >= 47.9.dp && x.bottom - x.top >= 47.9.dp)
            assertTrue("$id: inside", x.left >= card.left && x.top >= card.top && x.right <= card.right + 0.5.dp && x.bottom <= card.bottom + 0.5.dp)
            assertTrue("$id: under the handle", x.top >= rule.onNodeWithTag("today-row:${rows().first { id in it }.first()}").getUnclippedBoundsInRoot().bottom - 0.5.dp)
        }
        // Alone in its row a value card keeps its value, and its x is at the left.
        assertTrue(rule.onNodeWithTag("today-remove:oxygen").getUnclippedBoundsInRoot().left <= box("oxygen").left + 0.5.dp)
        assertTrue(rule.onNodeWithTag("today-remove:energy").getUnclippedBoundsInRoot().left > box("energy").left + 10.dp)
        // A small or roomy card is what it was; only a tall one shows just its top.
        for (id in ids.filter { before.getValue(it).second <= 132.dp }) {
            val (w, h) = before.getValue(id)
            assertEquals(id, w.value, size(id).first.value, 0.1f)
            assertEquals(id, h.value, size(id).second.value, 0.1f)
        }
    }

    @Test fun aQuickSwipeStillScrollsWhileEditing() {
        layout = TodayLayout(TodayCards.ALL.map { listOf(it) })
        show()
        edit()
        val before = box("distance").top
        rule.onRoot().performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.4f, durationMillis = 150) }
        rule.waitForIdle()
        assertTrue(box("distance").top < before - 100.dp)
        assertEquals(0, changes)
    }

    /** Emulator round of 0.1.508, F2: a scroll that began between two cards moved the row under it. */
    @Test fun aSwipeOnTheStripAboveACardScrollsAndAShortHoldThereMovesTheRow() {
        layout = TodayLayout(TodayCards.ALL.map { listOf(it) })
        show()
        edit()
        val before = box("distance").top
        for (x in listOf(20.dp, 130.dp, 390.dp)) {
            val from = Offset(Offset.of(x, 0.dp).x, handle("distance").y)
            touch { down(from); repeat(10) { moveBy(Offset(0f, -30f), delayMillis = 40) }; up() }
            rule.waitForIdle()
            rule.onNodeWithTag("today-row:distance").assertExists()
            assertEquals("no row moved from $x", 0, changes)
            assertTrue("it scrolled from $x", box("distance").top < before - 40.dp)
            touch { down(Offset(from.x, from.y - 200f)); repeat(10) { moveBy(Offset(0f, 30f), delayMillis = 40) }; up() }
            rule.waitForIdle()
            assertEquals(0, changes)
        }
    }

    @Test fun aRowIsLiftedAtOnceByItsHandleOrByAHoldBesideIt() {
        show()
        edit()
        val strip = rule.onNodeWithTag("today-row:oxygen").getUnclippedBoundsInRoot()
        val y = (strip.top + strip.bottom) / 2
        fun lifts(at: Offset, hold: Long): Boolean {
            changes = 0
            layout = start
            rule.waitForIdle()
            touch { down(at); advanceEventTime(hold); move() }
            rule.waitForIdle()
            touch { drag(Offset(at.x, Offset.of(0.dp, box("battery").bottom - 4.dp).y)); up() }
            rule.waitForIdle()
            return changes == 1
        }
        val middle = (strip.left + strip.right) / 2
        // 48 dp to touch: the edges of the handle, and the space above it.
        for (at in listOf(Offset.of(middle - 23.dp, y), Offset.of(middle + 23.dp, y), Offset.of(middle, strip.bottom - 47.dp))) assertTrue("$at", lifts(at, 0))
        assertTrue("a short hold beside it", lifts(Offset.of(60.dp, y), 220))
    }

    @Test fun withoutCardsTheButtonsAreThereOnce() {
        layout = TodayLayout(TodayCards.ALL.map { listOf(it) }, TodayCards.ALL.toSet())
        show()
        edit()
        rule.onNodeWithTag("today-edit-top").assertExists()
        rule.onNodeWithTag("today-edit-end").assertDoesNotExist()
        layout = start
        rule.waitForIdle()
        rule.onNodeWithTag("today-edit-end").assertExists()
    }

    @Test fun aCardIsAddedAtTheBottomAndOnceMoreInAnotherSize() {
        show()
        edit()
        fun add(id: String) {
            rule.onNodeWithTag("today-edit-top-add").performSemanticsAction(SemanticsActions.OnClick)
            rule.waitForIdle()
            rule.onNodeWithTag("today-add:$id").performSemanticsAction(SemanticsActions.OnClick)
            rule.waitForIdle()
        }
        add("night")
        assertEquals(listOf("night"), rows().last())
        // Large at the bottom: the next one goes into the row of two, small. For the third the row of three makes room.
        add("night")
        assertEquals(listOf("resting", "streak", "night#2"), rows()[1])
        val two = layout
        add("night")
        assertEquals(listOf(listOf("distance", "energy"), listOf("active", "night#3"), listOf("resting", "streak", "night#2")), rows().take(3))
        rule.onNodeWithText(undo).performClick()
        rule.waitForIdle()
        assertEquals("Undo brings the row back", two, layout)
        rule.onNodeWithTag("today-remove:night").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("the other one stays what it is", listOf("resting", "streak", "night#2"), rows()[1])
        rule.onNodeWithTag("today-edit-top-done").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("small-card:night#2", useUnmergedTree = true).assertExists()
    }

    @Test fun aScreenReaderMovesARow() {
        show()
        edit()
        fun actions(first: String) = rule.onNodeWithTag("today-row:$first").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf(rule.activity.getString(R.string.today_edit_move_down)), actions("distance").map { it.label })
        val up = actions("oxygen").first()
        rule.runOnUiThread { up.action() }
        rule.waitForIdle()
        assertEquals(listOf(listOf("distance", "energy", "active"), listOf("oxygen"), listOf("resting", "streak")), rows().take(3))
    }

    @Test fun aTouchThatIsTakenAwayPutsTheCardBack() {
        show()
        carry("oxygen", center("energy"))
        touch { cancel() }
        rule.waitForIdle()
        assertEquals(0, changes)
        rule.onNodeWithTag("today-card:oxygen").performTouchInput { click() }
        assertEquals(listOf(Measure.HEART), opened)
    }

    @Test fun aTapOpensAndAScrollNeverLifts() {
        shownUi = ui.copy(days = emptyList())
        layout = TodayLayout(TodayCards.ALL.map { listOf(it) })
        show()
        rule.onNodeWithTag("today-card:distance").performTouchInput { click() }
        assertEquals(listOf(Measure.DISTANCE), opened)
        val before = box("distance").top
        rule.onRoot().performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.4f, durationMillis = 900) }
        rule.waitForIdle()
        assertTrue("the page scrolled", box("distance").top < before - 100.dp)
        // A slow start, then a scroll: still a scroll.
        touch { down(center); advanceEventTime(300); repeat(10) { moveBy(Offset(0f, 30f)) }; advanceEventTime(800); up() }
        rule.waitForIdle()
        assertEquals(0, changes)
        assertEquals(1, opened.size)
    }

    @Test fun aPullStillRefreshes() {
        show()
        touch { down(Offset(width / 2f, height * 0.3f)); repeat(20) { moveBy(Offset(0f, height * 0.03f)) }; up() }
        rule.waitForIdle()
        assertEquals(1, refreshed)
    }

    @Test fun atTheBottomEdgeThePageScrollsUnderTheFinger() {
        layout = TodayLayout(TodayCards.ALL.map { listOf(it) })
        show()
        val before = box("timeline").top
        carry("distance", center("distance") + Offset(0f, 60f))
        val h = rule.onRoot().getUnclippedBoundsInRoot().bottom
        touch { drag(Offset.of(200.dp, h - 8.dp)) }
        rule.waitForIdle()
        assertTrue("the page scrolled to its end", box("timeline").top < before - 300.dp)
        touch { up() }
        rule.waitForIdle()
        // It lands at the end, far from where it was.
        assertTrue((layout as TodayLayout).rows.indexOf(listOf("distance")) > TodayCards.ALL.size / 2)
    }

    @Test fun aPluginCardThatGoesMeanwhileIsNoCrash() {
        val id = TodayCards.plugin("weather", null, "now")
        plugins = listOf(TodayPluginCard("weather", PluginCard("now", "Weather now", listOf(UiBlock.Value("Outside", "12", "°C")))))
        layout = start.copy(rows = listOf(listOf(id)) + start.rows)
        show()
        carry(id, center("battery"))
        plugins = emptyList()
        rule.waitForIdle()
        touch { moveBy(Offset(0f, 40f)); up() }
        rule.waitForIdle()
        assertEquals(0, changes)
        // The page works on: another card moves.
        carry("oxygen", center("energy"))
        touch { up() }
        rule.waitForIdle()
        assertEquals(1, changes)
    }

    @Test fun aSyncWhileDraggingKeepsTheCardInHand() {
        show()
        carry("oxygen", center("alarm"))
        shownUi = ui.copy(steps = 7000, distanceKm = 5.1f, refreshing = true)
        rule.waitForIdle()
        val battery = box("battery")
        touch { drag(Offset.of(battery.right - 30.dp, (battery.top + battery.bottom) / 2)); up() }
        rule.waitForIdle()
        assertEquals(listOf("battery", "oxygen"), rows()[2])
    }

    @Test fun aScreenReaderMovesACardWithoutDragging() {
        show()
        fun actions(id: String) = rule.onNode(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions) and
            androidx.compose.ui.test.hasAnyAncestor(hasTestTag("today-card:$id"))).fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions)!!
        fun s(r: Int, vararg a: Any) = rule.activity.getString(r, *a)
        assertEquals(listOf(s(R.string.today_edit_move_up), s(R.string.today_edit_move_down), s(R.string.today_move_beside), s(R.string.today_move_beside_next), s(R.string.today_edit_remove, s(R.string.today_small_battery_title))),
            actions("battery").map { it.label })
        val beside = actions("battery").first { it.label == s(R.string.today_move_beside) }
        rule.runOnUiThread { beside.action() }
        rule.waitForIdle()
        assertEquals(listOf("oxygen", "battery"), rows()[2])
        val hide = actions("battery").last()
        rule.runOnUiThread { hide.action() }
        rule.waitForIdle()
        assertEquals(listOf("oxygen"), rows()[2])
    }

    private companion object { val SHOWN = setOf("distance", "energy", "active", "resting", "streak", "oxygen", "battery", "alarm") }

    /** A card's icon in the add sheet is its own, whatever the newest moment or the last sport is. */
    @Test fun theTimelineAndTheLastWorkoutHaveTheirOwnIconInTheAddSheet() {
        val flag = androidx.compose.material.icons.Icons.Filled.Flag
        assertEquals(androidx.compose.material.icons.Icons.Filled.History, addIcon(TodayCards.TIMELINE, flag))
        assertEquals(androidx.compose.material.icons.Icons.Filled.FitnessCenter, addIcon(TodayCards.WORKOUT, flag))
        assertEquals(flag, addIcon(TodayCards.STREAK, flag))
    }
}
