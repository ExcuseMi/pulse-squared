package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where a dragged card lands, by the place of the finger over the rows (300 wide, 100 high, 10 between them). */
class DropTargetTest {
    private fun boxes(vararg rows: List<String>) = rows.mapIndexed { i, ids ->
        val top = i * 110f
        val w = 300f / ids.size
        RowBox(ids, Rect(0f, top, 300f, top + 100f), ids.indices.map { Rect(it * w, top, (it + 1) * w, top + 100f) })
    }
    private val rows = boxes(listOf("a", "b"), listOf("c"), listOf("d", "e", "f"), listOf("wide"))
    private fun at(id: String, x: Float, y: Float, previous: Drop? = null, held: Boolean = false) = DropTarget.of(rows, id, Offset(x, y), previous, held, hold = 8f, edgeMax = 36f)

    @Test fun nearARowsEdgeIsBetweenTheRows() {
        assertEquals(Drop.Between("a"), at("c", 150f, -20f))
        assertEquals(Drop.Between("a"), at("c", 150f, 10f))
        assertEquals(Drop.Between("d"), at("a", 150f, 205f))
        assertEquals(Drop.Between("d"), at("a", 150f, 215f))
        assertEquals(Drop.Between(null), at("a", 150f, 900f))
        // Above the row it shares now: named by the card that stays.
        assertEquals(Drop.Between("b"), at("a", 150f, 5f))
    }

    @Test fun overARowWithRoomIsBesideItsCards() {
        assertEquals(Drop.Beside("a", after = false), at("c", 50f, 50f))
        assertEquals(Drop.Beside("a", after = true), at("c", 150f, 50f))
        assertEquals(Drop.Beside("b", after = true), at("c", 290f, 50f))
        // In its own row: the other side.
        assertEquals(Drop.Beside("b", after = true), at("a", 250f, 50f))
    }

    @Test fun itsOwnPlaceIsNoMove() {
        assertNull(at("c", 150f, 160f))
        assertNull(at("c", 150f, 112f))
        assertNull(at("c", 150f, 208f))
        assertNull(at("a", 50f, 50f))
        assertNull(at("gone", 50f, 50f))
    }

    @Test fun aFullRowChangesPlacesWithTheCardUnderTheFinger() {
        assertEquals(Drop.Swap("e"), at("c", 150f, 270f))
        assertEquals(Drop.Between("d"), at("c", 150f, 222f).let { it ?: Drop.Between("d") })
        assertEquals(Drop.Between("wide"), at("c", 150f, 318f))
    }

    @Test fun whereItWouldHaveItsTwinsSizeIsNoPlaceToDrop() {
        val rows = boxes(listOf("a", "b"), listOf("n"), listOf("d", "e", "n#2"), listOf("c"))
        fun at(id: String, x: Float, y: Float) = DropTarget.of(rows, id, Offset(x, y), null, held = false, hold = 8f, edgeMax = 36f)
        assertNull("large is taken", at("n#2", 150f, 205f))
        assertEquals("half is free", Drop.Beside("c", after = false), at("n#2", 50f, 380f))
        assertNull("small is taken", at("n", 290f, 50f))
        assertEquals("large to large", Drop.Between("a"), at("n", 150f, 5f))
        assertNull("beside its twin both are half", at("n#2", 50f, 160f))
    }

    @Test fun theMarkerHoldsUntilTheFingerIsClearlyPastTheEdge() {
        val beside = Drop.Beside("a", after = true)
        assertEquals(beside, at("c", 79f, 50f, previous = null))
        assertEquals(Drop.Beside("a", after = false), at("c", 71f, 50f))
        // Back and forth over the middle of a card at 75: stays what it was, and changes once past it by 8.
        assertEquals(beside, at("c", 71f, 50f, beside, held = true))
        assertEquals(Drop.Beside("a", after = false), at("c", 65f, 50f, beside, held = true))
        assertEquals(Drop.Between("a"), at("c", 150f, 30f, Drop.Between("a"), held = true))
        assertEquals(beside, at("c", 150f, 36f, Drop.Between("a"), held = true))
    }

    @Test fun inARowWhoseCardsLieUnderEachOtherTheHeightDecides() {
        fun at(rows: List<RowBox>, id: String, x: Float, y: Float) = DropTarget.of(rows, id, Offset(x, y), null, held = false, hold = 8f, edgeMax = 36f)
        // "a" and "b" under each other, each the whole width; "c" above them.
        val row = RowBox(listOf("a", "b"), Rect(0f, 110f, 300f, 310f), listOf(Rect(0f, 110f, 300f, 205f), Rect(0f, 215f, 300f, 310f)))
        val rows = listOf(RowBox(listOf("c"), Rect(0f, 0f, 300f, 100f), listOf(Rect(0f, 0f, 300f, 100f))), row)
        listOf(10f, 150f, 290f).forEach { x ->
            assertEquals(Drop.Beside("a", after = false), at(rows, "c", x, 150f))
            assertEquals(Drop.Beside("a", after = true), at(rows, "c", x, 210f))
            assertEquals(Drop.Beside("b", after = true), at(rows, "c", x, 270f))
            // In its own row: over the other one's lower half it goes under it; over its own place nothing.
            assertEquals(Drop.Beside("b", after = true), at(rows, "a", x, 270f))
            assertNull(at(rows, "a", x, 150f))
        }
        // One card that a second one would lie under, and one that it would lie beside.
        fun alone(stacks: Boolean) = listOf(rows[0], RowBox(listOf("a"), Rect(0f, 110f, 300f, 210f), listOf(Rect(0f, 110f, 300f, 210f)), stacks))
        assertEquals(Drop.Beside("a", after = false), at(alone(true), "c", 290f, 150f))
        assertEquals(Drop.Beside("a", after = true), at(alone(true), "c", 10f, 175f))
        assertEquals(Drop.Beside("a", after = true), at(alone(false), "c", 290f, 150f))
        // Two on a line and one under them: beside on the line, by height on the last.
        val three = listOf(rows[0], RowBox(listOf("a", "x", "b"), Rect(0f, 110f, 300f, 310f), listOf(Rect(0f, 110f, 145f, 205f), Rect(155f, 110f, 300f, 205f), Rect(0f, 215f, 300f, 310f))))
        assertEquals(Drop.Beside("x", after = true), at(three, "a", 280f, 150f))
        assertEquals(Drop.Beside("b", after = true), at(three, "a", 10f, 270f))
    }

    @Test fun theFreePlaceInTheRow() {
        assertEquals(listOf("a", null, "b"), DropTarget.cells(listOf("a", "b"), "c", Drop.Beside("a", after = true)))
        assertEquals(listOf(null, "a", "b"), DropTarget.cells(listOf("a", "b"), "c", Drop.Beside("a", after = false)))
        assertEquals(listOf("b", null), DropTarget.cells(listOf("a", "b"), "a", Drop.Beside("b", after = true)))
        assertEquals(listOf(null, "b"), DropTarget.cells(listOf("a", "b"), "a", Drop.Between("x")))
        assertEquals(listOf("a", "b"), DropTarget.cells(listOf("a", "b"), "c", null))
    }
}
