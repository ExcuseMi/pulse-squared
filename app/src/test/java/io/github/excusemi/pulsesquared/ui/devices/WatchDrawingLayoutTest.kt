package io.github.excusemi.pulsesquared.ui.devices

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The dot matrix screens stay inside the traced LCD window of the illustration, and the traced shapes stay on the
 * 100-unit square and symmetric, so a re-trace from another photo cannot break them.
 */
class WatchDrawingLayoutTest {
    @Test fun theDotScreensFitTheLcd() {
        val xs = WatchShapes.SCREEN.filterIndexed { i, _ -> i % 2 == 0 }
        val ys = WatchShapes.SCREEN.filterIndexed { i, _ -> i % 2 == 1 }
        listOf(LcdScreens.W to LcdScreens.H, LcdScreens.TIME_W to LcdScreens.TIME_H).forEach { (w, h) ->
            val r = lcdFit(w, h)
            assertTrue("$w x $h at $r leaves the LCD", r.left >= xs.min() + 1f && r.right <= xs.max() - 1f && r.top >= ys.min() + 1f && r.bottom <= ys.max() - 1f)
            // Square dots, and the screen fills the window one way.
            assertTrue("$w x $h dots are not square", kotlin.math.abs(r.width / w - r.height / h) < 1e-4f)
        }
    }

    @Test fun theTracedShapesAreSymmetricAndOnTheSquare() {
        listOf(
            "SILHOUETTE" to WatchShapes.SILHOUETTE, "CASE" to WatchShapes.CASE, "BEZEL" to WatchShapes.BEZEL,
            "BEZEL_INNER" to WatchShapes.BEZEL_INNER, "RING" to WatchShapes.RING, "SCREEN" to WatchShapes.SCREEN,
            "PLATE_TOP" to WatchShapes.PLATE_TOP, "PLATE_BOTTOM" to WatchShapes.PLATE_BOTTOM,
        ).forEach { (name, pts) ->
            assertTrue("$name has ${pts.size / 2} points", pts.size >= 6 && pts.size % 2 == 0)
            assertTrue("$name leaves the square", pts.all { it in 0f..100f })
            val xs = pts.filterIndexed { i, _ -> i % 2 == 0 }
            assertTrue("$name is not centred on x = 50", kotlin.math.abs(xs.min() + xs.max() - 100f) < 0.3f)
        }
        assertTrue("the buttons sit on the case edge", WatchShapes.BUTTON_EDGE_X in 0f..15f)
        assertTrue("the upper buttons are above the lower", WatchShapes.UPPER_BUTTON_Y < WatchShapes.LOWER_BUTTON_Y)
    }
}
