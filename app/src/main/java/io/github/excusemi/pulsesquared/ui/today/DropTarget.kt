package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

/** One row of Today as it lies on the page: its cards, its place, and each card's place. [stacks]: with the lifted card its cards would lie under each other (a large font). [handle]: the strip that moves the whole row, while Today is edited; [grip]: the part of it that does so without a hold. */
data class RowBox(val ids: List<String>, val rect: Rect, val cards: List<Rect>, val stacks: Boolean = false, val handle: Rect? = null, val grip: Rect? = null) {
    /** Whether [at] is past the middle of card [i], in reading order: beside it where cards lie side by side, under it where it fills a line. */
    fun past(i: Int, at: Offset): Boolean {
        val r = cards[i]
        if (at.y > r.bottom || at.y < r.top) return at.y > r.bottom
        val line = r.width > rect.width * 0.9f && (stacks || cards.size > 1)
        return if (line) at.y > r.center.y else at.x > r.center.x
    }
}

/** Where a card dragged over the rows would land. Pure. */
object DropTarget {
    /** The part of a card's height at its row's top and bottom that means "between the rows". */
    private const val EDGE = 0.25f

    /**
     * The place for card [id] with the finger at [at]; null: where it is now. [previous] stays the answer until the
     * finger is [hold] px past its edge, so the marker does not flicker. [edgeMax]: the most px of a tall row's edge that
     * mean "between".
     */
    fun of(rows: List<RowBox>, id: String, at: Offset, previous: Drop?, held: Boolean, hold: Float, edgeMax: Float): Drop? {
        val now = raw(rows, id, at, edgeMax)
        if (!held || now == previous) return now
        val near = listOf(Offset(hold, 0f), Offset(-hold, 0f), Offset(0f, hold), Offset(0f, -hold))
        return if (near.any { raw(rows, id, at + it, edgeMax) == previous }) previous else now
    }

    /** The place under the finger; null also where the card may not be ([TodayCards.can]): such a place has no marker. */
    private fun raw(rows: List<RowBox>, id: String, at: Offset, edgeMax: Float): Drop? = place(rows, id, at, edgeMax)?.takeIf { TodayCards.can(rows.map { it.ids }, id, it) }

    private fun place(rows: List<RowBox>, id: String, at: Offset, edgeMax: Float): Drop? {
        val from = rows.indexOfFirst { id in it.ids }
        if (from < 0) return null
        val alone = rows[from].ids.size == 1

        /** The place above row [i] (the number of rows: under the last); null for the card's own place. */
        fun between(i: Int): Drop? = when {
            alone && (i == from || i == from + 1) -> null
            else -> Drop.Between(rows.getOrNull(i)?.ids?.first { it != id })
        }

        val i = rows.indexOfFirst { at.y < it.rect.bottom }
        if (i < 0) return between(rows.size)
        val row = rows[i]
        val edge = (row.cards.minOf { it.height } * EDGE).coerceAtMost(edgeMax)
        if (at.y < row.rect.top + edge) return between(i)
        if (at.y > row.rect.bottom - edge) return between(i + 1)
        val others = row.ids - id
        if (others.isEmpty()) return null
        if (others.size < TodayCards.ROW) {
            val cell = others.count { row.past(row.ids.indexOf(it), at) }
            return when {
                i == from && cell == row.ids.indexOf(id) -> null
                cell == 0 -> Drop.Beside(others[0], after = false)
                else -> Drop.Beside(others[cell - 1], after = true)
            }
        }
        // No room in it: the card under the finger changes places with this one, else above or below the row.
        if (row.ids.size > 1) {
            val with = row.ids.getOrNull(row.cards.indexOfFirst { it.contains(at) })
            if (with != null) return Drop.Swap(with)
        }
        return between(if (at.y < row.rect.center.y) i else i + 1)
    }

    /** The cells of row [ids] while card [id] is over it at [drop]: null is the free place for it. The row as it is when [drop] is not in it. */
    fun cells(ids: List<String>, id: String, drop: Drop?): List<String?> {
        if (drop is Drop.Beside && drop.anchor in ids) {
            val others = ids - id
            val i = others.indexOf(drop.anchor) + if (drop.after) 1 else 0
            return others.take(i) + null + others.drop(i)
        }
        return ids.map { c -> c.takeIf { it != id } }
    }
}
