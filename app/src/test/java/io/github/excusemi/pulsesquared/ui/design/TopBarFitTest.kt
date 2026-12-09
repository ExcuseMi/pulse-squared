package io.github.excusemi.pulsesquared.ui.design

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import io.github.excusemi.pulsesquared.MainTopActions
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.devices.WatchChip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The top bar of every tab on a small phone (360 dp) at a large font size (1.3): the title is never cut and the
 * status and every action sit on screen, none over another, and each answers a tap.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-420dpi", fontScale = 1.3f)
class TopBarFitTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val titles = listOf("Today", "Workouts", "Sleep", "Routines", "CASIO GBX-H5600")
    /** The row's buttons, by content description, each one tap. */
    private val row = listOf("Sync now", "Watch controls", "Search", "App settings")

    private var title by mutableStateOf("")
    private var status by mutableStateOf(WatchStatus.CONNECTED)
    private val opened = mutableListOf<String>()
    private var scale = 0f

    private fun show() = rule.setContent {
        scale = LocalDensity.current.fontScale
        PulseSquaredTheme(darkTheme = false) {
            CompositionLocalProvider(LocalHostedBack provides true, LocalTopStatus provides { WatchChip(status, onClick = { opened += "chip" }) }) {
                SwScreen(title, onRefresh = { opened += "Sync now" }, actions = {
                    MainTopActions(onControls = { opened += "Watch controls" }) { route ->
                        opened += when (route) {
                            Screens.Search.route -> "Search"
                            Screens.Settings.route -> "App settings"
                            else -> route
                        }
                    }
                }) {}
            }
        }
    }

    private fun SemanticsNodeInteraction.layout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
        return out.single()
    }

    /** Every character shown: none left out or ellipsized, no line wider than the text's box, none below it. */
    private fun whole(t: TextLayoutResult): Boolean {
        val last = t.lineCount - 1
        return t.getLineEnd(last, visibleEnd = true) == t.layoutInput.text.length &&
            (0..last).none { t.isLineEllipsized(it) || t.getLineRight(it) > t.size.width + 0.5f } &&
            !t.didOverflowHeight
    }

    private fun node(name: String) =
        if (name == "chip") rule.onNodeWithTag("watch_chip", useUnmergedTree = true) else rule.onNodeWithContentDescription(name)

    @Test fun theTitleIsWholeAndEveryActionIsOnScreen() {
        show()
        for (st in WatchStatus.entries) for (tt in titles) {
            status = st
            title = tt
            opened.clear()
            rule.waitForIdle()
            assertEquals("the test runs at the large font size", 1.3f, scale, 0.01f)
            val width: Dp = rule.onRoot().getBoundsInRoot().right

            val t = rule.onNodeWithTag("top_bar_title").layout()
            assertTrue("\"$tt\" ($st) is cut or ellipsized", whole(t))

            val shown = listOf("chip") + row
            val bounds = shown.map { node(it).getBoundsInRoot() }
            for ((i, b) in bounds.withIndex()) {
                assertTrue("${shown[i]} ($st, $tt) is off screen: $b in $width", b.left >= Dp(0f) && b.right <= width && b.width > Dp(0f))
                // Each button keeps a 48 dp touch target, not a smaller one to fit.
                if (shown[i] != "chip") {
                    val touch = node(shown[i]).fetchSemanticsNode().touchBoundsInRoot
                    val (tw, th) = with(rule.density) { touch.width.toDp() to touch.height.toDp() }
                    assertTrue("${shown[i]}'s touch target is smaller than 48 dp: $tw x $th", tw >= Dp(47.5f) && th >= Dp(47.5f))
                }
                if (i > 0) assertTrue("${shown[i]} overlaps ${shown[i - 1]} ($st, $tt)", b.left >= bounds[i - 1].right)
            }
            val chipText = rule.onNodeWithTag("watch_status_text", useUnmergedTree = true).layout()
            assertTrue("the status word is cut ($st)", whole(chipText))

            shown.forEach { node(it).performClick() }
            rule.waitForIdle()
            assertEquals(shown, opened)
        }
    }
}
