package io.github.excusemi.pulsesquared.ui.watchhealth

import org.avmedia.gshockapi.io.NotificationSoundCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Per event as the one model: the modes shown as masks, a pick writes Custom, the Watch alerts switch keeps the masks. */
class WatchAlertsTest {
    /** A 0x42 frame: code, flags (sound mode bits 0-1, vibration mode bits 2-3), sound mask, vibration mask, pattern. */
    private fun frame(sound: Int, vibration: Int, soundMask: Int, vibrationMask: Int) = byteArrayOf(
        0x42, (sound or (vibration shl 2)).toByte(), (soundMask and 0xFF).toByte(), (soundMask shr 8).toByte(),
        (vibrationMask and 0xFF).toByte(), (vibrationMask shr 8).toByte(), 2,
    )
    private fun parse(f: ByteArray?) = NotificationSoundCodec.parse(f!!)!!
    private val noOtherSound = 0x7FFD // Other notifications without sound

    @Test fun customShowsTheMasks() {
        val s = WatchAlerts.shown(parse(frame(1, 1, noOtherSound, 0x0003)))
        assertTrue(s.on)
        assertTrue(s.soundOn(0)); assertFalse(s.soundOn(1))
        assertTrue(s.vibrationOn(1)); assertFalse(s.vibrationOn(2))
    }

    @Test fun onShowsEveryEventAndOffNone() {
        val s = WatchAlerts.shown(parse(frame(2, 0, 0x0000, 0x7FFF)))
        assertTrue(s.on)
        assertEquals(WatchAlerts.ALL, s.sound)
        assertEquals(0, s.vibration)
        val off = WatchAlerts.shown(parse(frame(0, 0, noOtherSound, noOtherSound)))
        assertFalse(off.on)
        assertEquals(0, off.sound or off.vibration)
    }

    @Test fun aPartTheWatchCannotDoCountsAsOff() {
        val s = WatchAlerts.shown(parse(frame(0, 2, 0, 0)), canVibrate = false)
        assertFalse(s.on)
        assertEquals(0, s.vibration)
    }

    @Test fun anEventPickSetsCustomAndKeepsWhatWasShown() {
        // Sound On, vibration Off: after the pick both are Custom, every other event as it was shown.
        val after = parse(WatchAlerts.withEvent(frame(2, 0, 0x0001, 0x7FFF), 1, sound = false, vibration = true))
        assertEquals(WatchAlerts.CUSTOM, after.soundMode)
        assertEquals(WatchAlerts.CUSTOM, after.vibrationMode)
        assertEquals(WatchAlerts.ALL and 0x0002.inv(), after.soundMask)
        assertEquals(0x0002, after.vibrationMask)
    }

    @Test fun anEventPickInCustomChangesOnlyThatBit() {
        val after = parse(WatchAlerts.withEvent(frame(1, 1, noOtherSound, 0x0003), 1, sound = true, vibration = null))
        assertEquals(0x7FFF, after.soundMask)
        assertEquals(0x0003, after.vibrationMask)
    }

    @Test fun noVibrationLeavesItsModeAndMask() {
        val after = parse(WatchAlerts.withEvent(frame(1, 2, noOtherSound, 0x1234), 1, sound = true, vibration = null, canVibrate = false))
        assertEquals(WatchAlerts.CUSTOM, after.soundMode)
        assertEquals(2, after.vibrationMode)
        assertEquals(0x1234, after.vibrationMask)
    }

    @Test fun theSwitchKeepsTheMasks() {
        val off = parse(WatchAlerts.withAlerts(frame(1, 1, noOtherSound, 0x0003), false))
        assertEquals(WatchAlerts.OFF, off.soundMode)
        assertEquals(WatchAlerts.OFF, off.vibrationMode)
        assertEquals(noOtherSound, off.soundMask)
        assertEquals(0x0003, off.vibrationMask)
        val on = parse(WatchAlerts.withAlerts(frame(0, 0, noOtherSound, 0x0003), true))
        assertEquals(WatchAlerts.CUSTOM, on.soundMode)
        assertEquals(WatchAlerts.CUSTOM, on.vibrationMode)
        assertEquals(noOtherSound, on.soundMask)
        assertEquals(0x0003, on.vibrationMask)
    }

    @Test fun offFromOnKeepsEveryEventForLater() {
        val off = parse(WatchAlerts.withAlerts(frame(2, 2, 0, 0), false))
        val on = WatchAlerts.shown(parse(WatchAlerts.withAlerts(NotificationSoundBytes.of(off), true)))
        assertEquals(WatchAlerts.ALL, on.sound)
        assertEquals(WatchAlerts.ALL, on.vibration)
    }

    @Test fun onWithNothingChosenTurnsEveryEventOn() {
        val on = parse(WatchAlerts.withAlerts(frame(0, 0, 0, 0), true))
        assertEquals(WatchAlerts.ALL, on.soundMask)
        assertEquals(WatchAlerts.ALL, on.vibrationMask)
    }

    @Test fun thePatternByteIsLeft() {
        val f = WatchAlerts.withEvent(frame(1, 1, noOtherSound, 0x0003), 0, sound = false, vibration = true)!!
        assertEquals(2, parse(f).pattern)
    }

    /** A parsed setting back to frame bytes (the pattern as 2). */
    private object NotificationSoundBytes {
        fun of(s: NotificationSoundCodec.Setting) = byteArrayOf(
            0x42, (s.soundMode or (s.vibrationMode shl 2)).toByte(), (s.soundMask and 0xFF).toByte(), (s.soundMask shr 8).toByte(),
            (s.vibrationMask and 0xFF).toByte(), (s.vibrationMask shr 8).toByte(), 2,
        )
    }
}
