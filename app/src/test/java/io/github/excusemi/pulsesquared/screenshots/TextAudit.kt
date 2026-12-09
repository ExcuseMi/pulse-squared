package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp

/** What a screen shows as text: every text, and the ones cut off ("..." or clipped) where they were laid out. */
internal object TextAudit {
    data class Line(val text: String, val cut: Boolean)

    fun lines(rule: ComposeContentTestRule): List<Line> {
        val out = mutableListOf<Line>()
        fun walk(n: SemanticsNode) {
            val texts = n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            if (texts.isNotEmpty()) {
                val layouts = mutableListOf<TextLayoutResult>()
                n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                // Ellipsized, lines dropped by maxLines without "..." ("Stappen &" of "Stappen & hartslag"), or a line
                // wider than the box or below it (measured on the lines themselves: under Robolectric
                // didOverflowWidth is set for text that fits).
                val cut = layouts.any { l ->
                    l.getLineEnd(l.lineCount - 1) < l.layoutInput.text.length || brokenWord(l) ||
                    (0 until l.lineCount).any { i -> l.isLineEllipsized(i) || l.getLineRight(i) - l.getLineLeft(i) > l.size.width + 1f } ||
                        l.getLineBottom(l.lineCount - 1) - l.size.height > (l.getLineBottom(l.lineCount - 1) - l.getLineTop(l.lineCount - 1)) / 2
                }
                texts.forEach { out += Line(it, cut) }
            }
            n.children.forEach(::walk)
        }
        // A dialog is a second root.
        rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::walk)
        return out
    }

    /**
     * The switches a long label pushed out of their card: squeezed to less than their own width (they then draw over
     * the card's edge, as the Dutch Home Assistant page once did), or reaching into the page's side gutter or past the
     * screen. By the texts beside them; every card keeps 16 dp from the screen edge.
     */
    fun switchesOutside(rule: ComposeContentTestRule): List<String> {
        val root = rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().first()
        val limit = root.size.width - with(rule.density) { 12.dp.toPx() }
        val narrowest = with(rule.density) { 24.dp.toPx() }
        return rule.onAllNodes(isToggleable(), useUnmergedTree = true).fetchSemanticsNodes()
            // Layout size and position, not the visible bounds: a switch scrolled out of view has empty bounds.
            .filter { it.positionInRoot.x + it.size.width > limit || it.size.width < narrowest }
            .map { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: "switch at x ${n.positionInRoot.x}, ${n.size.width} px wide" }
    }

    /** A word split over two lines without a hyphen ("Activitie" / "s"): the box is narrower than one word. */
    fun brokenWord(l: TextLayoutResult): Boolean {
        val t = l.layoutInput.text.text
        return (0 until l.lineCount - 1).any { i ->
            val end = l.getLineEnd(i)
            end in 1 until t.length && t[end - 1].isLetterOrDigit() && t[end].isLetterOrDigit()
        }
    }

    /** The texts that do not fit where they are shown. */
    fun cut(rule: ComposeContentTestRule): List<String> = lines(rule).filter { it.cut }.map { it.text }
}
