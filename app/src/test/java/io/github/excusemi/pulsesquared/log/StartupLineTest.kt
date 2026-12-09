package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.phoneevents.PhoneStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class StartupLineTest {
    @Test
    fun theLineSaysVersionPermissionsAndTheKeptPhoneState() {
        assertEquals(
            "Start: version 0.1.252 (before it 0.1.251); full-screen alarm not allowed; companion association 1 watch; " +
                "phone state as kept: driving, awake, not known, in 1 area, activity in a vehicle",
            StartupLine.line("0.1.252", "0.1.251", false, 1, PhoneStatus(driving = true, asleep = false, areas = listOf("Work"), activity = "in a vehicle")),
        )
        assertEquals(
            "Start: version 0.1.252 (same version as the start before); full-screen alarm allowed; companion association none; " +
                "phone state as kept: not known, not known, at home, in 0 areas, activity not known",
            StartupLine.line("0.1.252", "0.1.252", true, 0, PhoneStatus(atHome = true)),
        )
        assertEquals(
            "Start: version 0.1.252 (first start with this line); full-screen alarm not known; companion association not known; phone state as kept: not read",
            StartupLine.line("0.1.252", null, null, null, null),
        )
    }

    @Test
    fun theProcessBeforeSaysWhyItEnded() {
        assertEquals(
            "Start: the process before ended at 21:58:16: low memory (lmk), it was foreground service, memory 312 MB",
            StartupLine.exitLine(3, "lmk", 125, 312L * 1024, java.time.LocalTime.of(21, 58, 16, 5)),
        )
        assertEquals(
            "Start: the process before ended at 09:00: not known, it was cached",
            StartupLine.exitLine(99, " ", 400, 0, java.time.LocalTime.of(9, 0)),
        )
    }
}
