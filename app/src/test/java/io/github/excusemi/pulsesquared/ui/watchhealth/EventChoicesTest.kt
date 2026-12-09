package io.github.excusemi.pulsesquared.ui.watchhealth

import org.junit.Assert.assertEquals
import org.junit.Test

class EventChoicesTest {
    @Test fun bothCustomOffersAllFour() =
        assertEquals(listOf(EventAlert.BOTH, EventAlert.VIBRATION, EventAlert.SOUND, EventAlert.OFF), eventChoices(null, null))

    @Test fun aModeOnOrOffFixesItsPart() {
        assertEquals(listOf(EventAlert.BOTH, EventAlert.VIBRATION), eventChoices(null, true))
        assertEquals(listOf(EventAlert.SOUND, EventAlert.OFF), eventChoices(null, false))
        assertEquals(listOf(EventAlert.BOTH, EventAlert.SOUND), eventChoices(true, null))
        assertEquals(listOf(EventAlert.VIBRATION, EventAlert.OFF), eventChoices(false, null))
    }

    @Test fun ofMatchesBothParts() {
        assertEquals(EventAlert.SOUND, EventAlert.of(sound = true, vibration = false))
        assertEquals(EventAlert.OFF, EventAlert.of(sound = false, vibration = false))
    }
}
