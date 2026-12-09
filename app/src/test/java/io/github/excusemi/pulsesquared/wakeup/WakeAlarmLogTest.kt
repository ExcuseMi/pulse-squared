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
        assertEquals(listOf("Wake-up alarm changed by a routine: Opstaan 08:00 Mon-Fri, on (changed: window 45 min)"),
            WakeAlarmLog.lines(listOf(wake), listOf(wake.copy(window = 45)), WakeAlarmBy.ROUTINE))
    }

    @Test fun removedByRemoteHelp() {
        assertEquals(listOf("Wake-up alarm removed by remote help: Opstaan 08:00 Mon-Fri, on"),
            WakeAlarmLog.lines(listOf(wake), emptyList(), WakeAlarmBy.REMOTE_HELP))
    }

    @Test fun nothingChangedNoLine() {
        assertEquals(emptyList<String>(), WakeAlarmLog.lines(listOf(wake), listOf(wake), WakeAlarmBy.HAND))
    }
}
