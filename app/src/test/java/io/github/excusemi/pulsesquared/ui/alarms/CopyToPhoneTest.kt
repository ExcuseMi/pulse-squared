package io.github.excusemi.pulsesquared.ui.alarms

import org.avmedia.gshockapi.model.Alarm
import org.junit.Assert.assertEquals
import org.junit.Test

/** "Copy to the phone's clock": the alarms that are on, without the wake-up alarm's backup slot while it is on. */
class CopyToPhoneTest {
    private val alarms = listOf(Alarm(7, 0, true), Alarm(8, 30, false), Alarm(6, 40, true), Alarm(12, 0, true))

    @Test fun theBackupSlotIsNotCopied() {
        assertEquals(listOf(Alarm(7, 0, true), Alarm(12, 0, true)), AlarmViewModel.toCopy(alarms, backupSlot = 2))
        assertEquals(listOf(Alarm(7, 0, true), Alarm(6, 40, true), Alarm(12, 0, true)), AlarmViewModel.toCopy(alarms, backupSlot = null))
    }

    /** Another time turns an alarm that is off on; the same time again leaves it off, and one that is on stays on. */
    @Test fun anotherTimeTurnsAnAlarmThatIsOffOn() {
        fun set(on: Boolean, h: Int, m: Int) = AlarmViewModel.withTime(Alarm(8, 30, on), h, m)
        assertEquals(Triple(8, 45, true), set(false, 8, 45).let { Triple(it.hour, it.minute, it.enabled) })
        assertEquals(listOf(true, false, true, true), listOf(set(false, 9, 30), set(false, 8, 30), set(true, 8, 30), set(true, 7, 0)).map { it.enabled })
    }
}
