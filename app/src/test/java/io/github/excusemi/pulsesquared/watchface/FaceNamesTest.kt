package io.github.excusemi.pulsesquared.watchface

import org.junit.Assert.assertEquals
import org.junit.Test

/** A face's name: the Custom face with what it shows, in the watch's order; nothing guessed while its items are not read. */
class FaceNamesTest {
    @Test fun theCustomFaceSaysItsItems() {
        assertEquals("Custom (Heart rate)", FaceNames.name("custom", "Custom", listOf("Heart rate")))
        assertEquals("Custom (Steps, heart rate)", FaceNames.name("custom", "Custom", listOf("Steps", "Heart rate")))
        assertEquals("Dutch pattern and words", "Custom (Stappen, hartslag)", FaceNames.name("custom", "Custom", listOf("Stappen", "Hartslag"), "%1\$s (%2\$s)"))
    }

    @Test fun itemsNotReadSayTheFaceAlone() {
        assertEquals("Custom", FaceNames.name("custom", "Custom", emptyList()))
        assertEquals("Custom", FaceNames.name("custom", "Custom", listOf(" ")))
    }

    @Test fun anotherFaceNeverSaysAnItem() {
        assertEquals("Steps", FaceNames.name("steps", "Steps", listOf("Heart rate")))
        assertEquals("Time only", FaceNames.name("time_only", "Time only", listOf("Steps")))
    }
}
