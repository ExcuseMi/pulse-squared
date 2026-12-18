package io.github.excusemi.pulsesquared.ui.watchhealth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** emu476b: the Watch sound page opened while the session ended showed "Geluid" (Sound) as its title. */
class WatchSoundTitleTest {
    @Test fun theModelNotKnownTakesNothingAway() {
        assertTrue("the link ends and its info is cleared: the full title, both parts", vibrateOffered("", vibrate = false))
        assertTrue(vibrateOffered("CASIO GBX-H5600", vibrate = true))
        assertFalse("a known model without vibration: sound only", vibrateOffered("CASIO GW-B5600", vibrate = false))
    }
}
