package io.github.excusemi.pulsesquared.ui.design

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.theme.SwType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Today's three small tiles on a small phone (360 dp, 16 dp page margins): a number is whole at every font size. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-420dpi")
class StatTilesFitTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val tiles = listOf(StatTile("Distance", "12.34", "km"), StatTile("Energy", "12,345", "kJ"), StatTile("Active", "125", "min"))

    private fun show(scale: Float) = rule.setContent {
        PulseSquaredTheme(darkTheme = false) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                Column(Modifier.padding(horizontal = 16.dp)) { StatTiles(tiles) }
            }
        }
    }

    private fun layout(text: String): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        // The last one: each tile is measured as a probe first, never placed.
        rule.onAllNodesWithText(text, useUnmergedTree = true).onLast().fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
        return out.single()
    }

    /** What of each number is not shown, by its layout; empty: every number is whole. */
    private fun cut(): List<String> = tiles.mapNotNull { t ->
        val l = layout(t.value)
        val shown = l.getLineEnd(0, visibleEnd = true)
        val wide = l.getLineRight(0)
        if (l.lineCount == 1 && shown == t.value.length && wide <= l.size.width + 1f) null
        else "${t.value}: $shown of ${t.value.length} characters, $wide px in ${l.size.width}"
    }

    @Test fun numbersAreWholeAtNormalSize() {
        show(1f)
        assertEquals(emptyList<String>(), cut())
        tiles.forEach { assertEquals("${it.value} keeps its size", SwType.medium.fontSize, layout(it.value).layoutInput.style.fontSize) }
    }

    @Test fun numbersAreWholeAtLargeSize() { show(1.3f); assertEquals(emptyList<String>(), cut()) }

    @Test fun numbersAreWholeAtTheLargestSize() { show(2f); assertEquals(emptyList<String>(), cut()) }
}
