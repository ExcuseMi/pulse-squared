package io.github.excusemi.pulsesquared.autoface

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A face change held while the watch is busy waits in the queue: the next step's line said "no change" as if the
 * watch showed it already. It now says the face is not on the watch yet.
 */
class FaceWaitLineTest {
    @Test fun nothingWaitingIsNoChange() {
        assertEquals("no change", FaceFacts.noChange(null, null, busy = true))
    }

    @Test fun aFaceWaitingBehindTheBusyWatchIsSaid() {
        assertEquals(
            "no change in the rules, time_only not on the watch yet: it waits while the watch is busy (0x28 b8 bit 04)",
            FaceFacts.noChange("time_only", null, busy = true),
        )
        assertEquals(
            "no change in the rules, steps item 3 not on the watch yet: it waits for the watch",
            FaceFacts.noChange("steps", 3, busy = false),
        )
    }

    @Test fun aFaceTheWatchDidNotTakeIsNoNoChange() {
        assertEquals("no change in the rules, custom steps not on the watch yet: tried again in 1 min", FaceFacts.notTaken("custom steps", "tried again in 1 min"))
    }

    @Test fun aQueuedWriteIsNotCalledSet() {
        assertEquals(
            "Automatic watch face: time_only not written yet, it waits (queued until the watch allows changes)",
            FaceFacts.waitsLine("time_only", null, "queued until the watch allows changes"),
        )
    }
}
