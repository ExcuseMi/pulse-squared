package io.github.excusemi.pulsesquared.ui.devices

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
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

    /** The line round the display at the app's sizes and the densities of phones: even, on whole pixels, the same left and right. */
    @Test fun theFrameLineIsEvenAndSymmetric() {
        for (round in listOf(false, true)) for (density in listOf(2f, 2.625f, 2.75f, 3f, 3.5f, 4f)) for (dp in listOf(60, 64, 72, 96, 120, 186, 200)) {
            val width = Math.round(dp * density).toFloat()
            val u = width / 100f
            val at = "$dp dp at $density, round $round"
            val sw = FrameLine.stroke(u)
            assertTrue("$at: a stroke of $sw px", sw >= 1f && sw == Math.round(sw).toFloat())
            val p = FrameLine.points(u, width, round)
            assertEquals(at, 16, p.size)
            val xs = p.filterIndexed { i, _ -> i % 2 == 0 }
            val ys = p.filterIndexed { i, _ -> i % 2 == 1 }
            // Each corner has its mirror across the middle of the drawing, so left and right are the same.
            for (i in p.indices step 2) assertTrue("$at: no mirror of ${p[i]}, ${p[i + 1]}", (p.indices step 2).any { p[it] == width - p[i] && p[it + 1] == p[i + 1] })
            // The four straight sides lie on whole pixels: both edges of the stroke are pixel edges.
            for (v in listOf(xs.min(), xs.max(), ys.min(), ys.max())) assertEquals("$at: $v is off the pixel grid", 0f, (v - sw / 2) % 1f, 1e-3f)
            // The four corners are cut alike.
            val cut = p[0] - xs.min()
            assertTrue("$at: corner cut $cut", cut >= 1f)
            assertEquals(at, cut, xs.max() - p[2], 1e-3f)
            assertEquals(at, cut, p[5] - ys.min(), 1e-3f)
            assertEquals(at, cut, ys.max() - p[7], 1e-3f)
            // The cut is the measured share of the line's height, and a bend leaves most of each straight part straight.
            val height = ys.max() - ys.min()
            assertEquals(at, (if (round) FrameLine.CUT_ROUND else FrameLine.CUT) * height, cut, 0.51f)
            val bend = FrameLine.bend(p, round)
            assertTrue("$at: bend $bend", bend >= 0.5f && bend * 2 < cut * 1.41f * 0.75f && bend * 2 < (height - 2 * cut) * 0.75f)
            // The cut corner stays clear of the LCD window's corner.
            val lcd = FrameLine.lcd
            val clear = ((lcd.left * u - xs.min()) + (lcd.top * u - ys.min()) - cut) / 1.4142f
            assertTrue("$at: the cut is $clear px from the LCD", clear > sw + 1f)
            // As far from the recess above as below and at the sides, within a pixel.
            val r = FrameLine.recess
            val gaps = listOf(xs.min() - r.left * u, r.right * u - xs.max(), ys.min() - r.top * u, r.bottom * u - ys.max())
            assertTrue("$at: gaps to the bezel $gaps", gaps.max() - gaps.min() <= 1.01f && gaps.min() > sw)
            // And clear of the LCD window.
            val sx = WatchShapes.SCREEN.filterIndexed { i, _ -> i % 2 == 0 }
            val sy = WatchShapes.SCREEN.filterIndexed { i, _ -> i % 2 == 1 }
            assertTrue("$at: the line touches the LCD", xs.min() + sw < sx.min() * u && ys.min() + sw < sy.min() * u && ys.max() - sw > sy.max() * u)
        }
    }

    /** The two metal bezel versions of the pictures have the larger cut and the round bends, the others the soft ones. */
    @Test fun twoVersionsHaveRoundBends() {
        assertTrue(FrameLine.CUT_ROUND > FrameLine.CUT && FrameLine.BEND_ROUND > 2 * FrameLine.BEND)
        val versions = io.github.excusemi.pulsesquared.catalog.FamilyProfiles.parse(java.io.File("src/main/assets/definitions/watch-families.json").readText()).flatMap { it.variants }
        assertEquals(listOf("DW-H5600MB-1A4", "DW-H5600MB-8A9"), versions.filter { WatchColors.of(it.colors).roundFrame }.map { it.code })
    }

    /** Every version of the definitions has the family's inverted display (light digits on a dark dial) and a frame line colour. */
    @Test fun everyVersionHasAnInvertedDisplay() {
        val versions = io.github.excusemi.pulsesquared.catalog.FamilyProfiles.parse(java.io.File("src/main/assets/definitions/watch-families.json").readText()).flatMap { it.variants }
        assertTrue(versions.size >= 14)
        for (v in versions) {
            val c = WatchColors.of(v.colors)
            assertTrue("${v.code}: dial ${v.colors.dial}", c.dial.luminance() < 0.05f)
            assertTrue("${v.code}: digits", c.digits.luminance() > 0.6f)
            assertTrue("${v.code}: no frame colour", v.colors.frame.isNotEmpty())
        }
        for (c in listOf(H5600Looks.Neutral, H5600Looks.NeutralMetal, WatchColors.Earth, WatchColors.Black, WatchForms.H5600.colors)) {
            assertTrue(c.dial.luminance() < 0.05f && c.digits.luminance() > 0.6f)
        }
    }
}
