package io.github.excusemi.pulsesquared.wakeup

import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** Each wake-up alarm added, changed or removed is one log line with who did it. */
class WakeAlarmLogTest {
    private val wake = WakeAlarm("wake-1", "Opstaan", time = LocalTime.of(8, 0), days = WakeAlarm.WORK_DAYS)

    @Test fun addedByHand() {
        val new = WakeAlarm("wake-2", time = LocalTime.of(7, 0), days = WakeAlarm.WORK_DAYS)
        assertEquals(listOf("Wake-up alarm added by hand: wake-2 07:00 Mon-Fri, on"),
            WakeAlarmLog.lines(listOf(wake), listOf(wake, new), WakeAlarmBy.HAND))
    }

    @Test fun changedShowsWhatItWas() {
        assertEquals(listOf("Wake-up alarm changed by hand: Opstaan 07:00 Mon-Fri, on (was Opstaan 08:00 Mon-Fri, on)"),
            WakeAlarmLog.lines(listOf(wake), listOf(wake.copy(time = LocalTime.of(7, 0))), WakeAlarmBy.HAND))
        assertEquals(listOf("Wake-up alarm changed by a routine: Opstaan 08:00 Mon-Fri, on (changed: window from 30 min to 45 min)"),
            WakeAlarmLog.lines(listOf(wake), listOf(wake.copy(window = 45)), WakeAlarmBy.ROUTINE))
    }

    @Test fun daysOffShowsOldAndNew() {
        val tenOff = wake.copy(free = io.github.excusemi.pulsesquared.smartalarm.FreeRule(io.github.excusemi.pulsesquared.smartalarm.Mode.OTHER, 10 * 60))
        val elevenOff = tenOff.copy(free = io.github.excusemi.pulsesquared.smartalarm.FreeRule(io.github.excusemi.pulsesquared.smartalarm.Mode.OTHER, 11 * 60))
        assertEquals(listOf("Wake-up alarm changed by hand: Opstaan 08:00 Mon-Fri, on (changed: days off from 10:00 to 11:00)"),
            WakeAlarmLog.lines(listOf(tenOff), listOf(elevenOff), WakeAlarmBy.HAND))
        // With the time too: both are said.
        assertEquals(listOf("Wake-up alarm changed by hand: Opstaan 07:00 Mon-Fri, on (was Opstaan 08:00 Mon-Fri, on; changed: days off from 10:00 to off)"),
            WakeAlarmLog.lines(listOf(tenOff), listOf(tenOff.copy(time = LocalTime.of(7, 0), free = io.github.excusemi.pulsesquared.smartalarm.FreeRule(io.github.excusemi.pulsesquared.smartalarm.Mode.OFF))), WakeAlarmBy.HAND))
    }

    @Test fun removedByRemoteHelp() {
        assertEquals(listOf("Wake-up alarm removed by remote help: Opstaan 08:00 Mon-Fri, on"),
            WakeAlarmLog.lines(listOf(wake), emptyList(), WakeAlarmBy.REMOTE_HELP))
    }

    @Test fun nothingChangedNoLine() {
        assertEquals(emptyList<String>(), WakeAlarmLog.lines(listOf(wake), listOf(wake), WakeAlarmBy.HAND))
    }
}
