package io.github.excusemi.pulsesquared.plugin.workoutroutes

import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Places on the map: a dot while the circle is small, names beside their dots without covering each other, taps. */
class FeatureMarksTest {
    private val d = 1f
    private val label = Size(40f, 16f)

    @Test fun smallCircleIsADotLargeOneShows() {
        assertFalse(FeatureMarks.circleShown(PlaceSpot(0f, 0f, 2f), d))
        assertEquals(FeatureMarks.DOT_DP, FeatureMarks.dotRadius(PlaceSpot(0f, 0f, 2f), d))
        assertTrue(FeatureMarks.circleShown(PlaceSpot(0f, 0f, 50f), d))
        assertEquals(FeatureMarks.CENTRE_DP, FeatureMarks.dotRadius(PlaceSpot(0f, 0f, 50f), d))
    }

    @Test fun nameGoesRightElseLeftElseOut() {
        val spots = listOf(PlaceSpot(100f, 100f, 1f), PlaceSpot(100f, 104f, 1f), PlaceSpot(190f, 50f, 1f))
        val boxes = FeatureMarks.labels(spots, List(3) { label }, 200f, 200f, d)
        assertTrue(boxes[0]!!.left > 100f)
        // The second sits just under the first: its right side is the first's name, so it goes left.
        assertTrue(boxes[1]!!.right < 100f)
        // At the right edge the name goes left of its dot.
        assertTrue(boxes[2]!!.right < 190f)
    }

    @Test fun nameLeftOutWhenBothSidesTaken() {
        val spots = listOf(PlaceSpot(100f, 100f, 1f), PlaceSpot(40f, 100f, 1f), PlaceSpot(100f, 104f, 1f))
        assertNull(FeatureMarks.labels(spots, List(3) { label }, 200f, 200f, d)[2])
    }

    @Test fun tapOpensNearestDotThenName() {
        val spots = listOf(PlaceSpot(50f, 50f, 1f), PlaceSpot(150f, 50f, 1f))
        val boxes = FeatureMarks.labels(spots, List(2) { label }, 300f, 200f, d)
        assertEquals(1, FeatureMarks.hit(spots, boxes, 145f, 52f, d))
        assertEquals(0, FeatureMarks.hit(spots, boxes, boxes[0]!!.right - 2f, 50f, d))
        assertNull(FeatureMarks.hit(spots, boxes, 10f, 190f, d))
    }

    @Test fun muteLightensOrDims() {
        val white = 0xFFFFFFFF.toInt()
        val red = 0xFFFF0000.toInt()
        val light = FeatureMarks.filter(red, FeatureMarks.muteMatrix(false))
        // Lighter and greyer than red, white stays white.
        assertTrue((light shr 8 and 0xFF) > 100)
        assertEquals(white, FeatureMarks.filter(white, FeatureMarks.muteMatrix(false)))
        assertTrue((FeatureMarks.filter(white, FeatureMarks.muteMatrix(true)) and 0xFF) in 90..120)
        assertNotNull(light)
    }
}
