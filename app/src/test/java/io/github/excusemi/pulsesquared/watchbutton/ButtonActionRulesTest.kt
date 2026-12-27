package io.github.excusemi.pulsesquared.watchbutton

import android.hardware.camera2.CameraAccessException
import io.github.excusemi.pulsesquared.photo.PhotoPress
import io.github.excusemi.pulsesquared.photo.PhotoRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Robolectric: CameraAccessException is Android's. */
@RunWith(RobolectricTestRunner::class)
class ButtonActionRulesTest {
    @Test fun playPauseAlwaysGoesSkippingNeedsSomethingToSkip() {
        assertNull(MediaKeyRule.whyNot(MediaKey.PLAY_PAUSE, MediaNow(playing = false, sessions = 0)))
        assertNull(MediaKeyRule.whyNot(MediaKey.NEXT, MediaNow(playing = true, sessions = null)))
        assertNull(MediaKeyRule.whyNot(MediaKey.PREVIOUS, MediaNow(playing = false, sessions = 1)))
        assertEquals("nothing is playing", MediaKeyRule.whyNot(MediaKey.NEXT, MediaNow(playing = false, sessions = null)))
        assertEquals("nothing is playing", MediaKeyRule.whyNot(MediaKey.PREVIOUS, MediaNow(playing = false, sessions = 0)))
    }

    @Test fun aPhotoPressOpensTheScreenThenShoots() {
        assertEquals(PhotoPress.NO_PERMISSION, PhotoRule.of(granted = false, screenOpen = true))
        assertEquals(PhotoPress.OPEN, PhotoRule.of(granted = true, screenOpen = false))
        assertEquals(PhotoPress.SHOOT, PhotoRule.of(granted = true, screenOpen = true))
    }

    @Test fun theFlashlightSaysWhyItCannotSwitch() {
        assertNull(TorchRule.whyNot(true, TorchNow(on = true, available = true)))
        assertEquals("this phone has no flashlight", TorchRule.whyNot(false, TorchNow(on = false, available = true)))
        assertEquals("the camera is in use", TorchRule.whyNot(true, TorchNow(on = false, available = false)))
        assertEquals("the camera is in use", TorchRule.whyOf(CameraAccessException(CameraAccessException.CAMERA_IN_USE)))
    }
}
