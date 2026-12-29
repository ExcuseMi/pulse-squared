package io.github.excusemi.pulsesquared.autoface

import org.junit.Assert.assertEquals
import org.junit.Test

/** The log says why a face was skipped as not worn: taken off a while ago is not "no change for 2 hours". */
class FaceNotWornReasonTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L

    @Test fun takenOffIsNamed() = assertEquals("taken off, seen 13 min ago",
        FaceFacts.notWornWhy(AutoFaceState(wornAt = now - 40 * min, offAt = now - 13 * min), now))

    @Test fun nothingSeenForLongKeepsItsReason() = assertEquals("no steps or heart rate change for 2 hours",
        FaceFacts.notWornWhy(AutoFaceState(wornAt = now - 150 * min), now))

    @Test fun neverWorn() = assertEquals("never seen worn", FaceFacts.notWornWhy(AutoFaceState(), now))
}
