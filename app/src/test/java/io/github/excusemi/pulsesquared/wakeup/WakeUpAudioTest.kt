package io.github.excusemi.pulsesquared.wakeup

import org.junit.Assert.assertEquals
import org.junit.Test

class WakeUpAudioTest {
    @Test fun gainRisesAndStaysWithinBounds() {
        assertEquals(0.1f, wakeUpGain(-1), 0.001f)
        assertEquals(0.55f, wakeUpGain(30_000), 0.001f)
        assertEquals(1f, wakeUpGain(60_000), 0.001f)
        assertEquals(1f, wakeUpGain(120_000), 0.001f)
    }

    @Test fun totalSilenceIsSaidAndTheWatchStaysTheSignal() {
        val dnd = io.github.excusemi.pulsesquared.notifications.PhoneDnd
        for (f in listOf(dnd.ALL, dnd.PRIORITY, dnd.ALARMS, dnd.UNKNOWN)) assertEquals("filter $f", null, PhoneSilence.line(f, "07:00", true))
        assertEquals("Wake-up: 07:00, the phone is on Do Not Disturb (total silence): Android mutes its alarm sound and vibration, the watch buzz goes on",
            PhoneSilence.line(dnd.NONE, "07:00", true))
        assertEquals("Wake-up: 07:00, the phone is on Do Not Disturb (total silence): Android mutes its alarm sound and vibration, and no watch is connected: nothing can be heard",
            PhoneSilence.line(dnd.NONE, "07:00", false))
    }
}
