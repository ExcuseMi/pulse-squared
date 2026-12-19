package io.github.excusemi.pulsesquared.ui.watchhealth

import io.github.excusemi.pulsesquared.notifications.DndVibrate
import io.github.excusemi.pulsesquared.notifications.DndVibrateState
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

    @Test fun anEventPickSetsCustomAndAPartThePersonTurnedOffStaysOff() {
        // Sound On, vibration turned Off by the person: the sound becomes Custom with every other event as shown; the
        // vibration stays Off, the pick goes into its kept mask.
        val after = parse(WatchAlerts.withEvent(frame(2, 0, 0x0001, 0x0001), 1, sound = false, vibration = true))
        assertEquals(WatchAlerts.CUSTOM, after.soundMode)
        assertEquals(WatchAlerts.ALL and 0x0002.inv(), after.soundMask)
        assertEquals(WatchAlerts.OFF, after.vibrationMode)
        assertEquals(0x0003, after.vibrationMask)
        // "Vibration only" set by the person stays so: the shown vibration is still none.
        assertEquals(0, WatchAlerts.shown(after).vibration)
    }

    @Test fun aPickOnAPartInOnMakesItCustom() {
        val after = parse(WatchAlerts.withEvent(frame(2, 2, 0, 0), 1, sound = false, vibration = null))
        assertEquals(WatchAlerts.CUSTOM, after.soundMode)
        assertEquals(WatchAlerts.ALL and 0x0002.inv(), after.soundMask)
        assertEquals(WatchAlerts.CUSTOM, after.vibrationMode)
        assertEquals(WatchAlerts.ALL, after.vibrationMask)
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

    @Test fun aPickWhileAlertsAreOffKeepsTheModesOffAndTheOtherChoices() {
        // Watch alerts off with kept masks: Calls set to vibration only changes only Calls in the kept masks.
        val after = parse(WatchAlerts.withEvent(frame(0, 0, noOtherSound, 0x0003), 0, sound = false, vibration = true))
        assertEquals(WatchAlerts.OFF, after.soundMode)
        assertEquals(WatchAlerts.OFF, after.vibrationMode)
        assertEquals(noOtherSound and 0x0001.inv(), after.soundMask)
        assertEquals(0x0003, after.vibrationMask)
        // On again: every other event as it was chosen before.
        val on = WatchAlerts.shown(parse(WatchAlerts.withAlerts(NotificationSoundBytes.of(after), true)))
        assertEquals(noOtherSound and 0x0001.inv(), on.sound)
        assertEquals(0x0003, on.vibration)
    }

    /** [writes] of DndVibrate (setting id to mode word) applied to [f]. */
    private fun applyModes(f: ByteArray, writes: Map<String, String>): ByteArray {
        fun mode(word: String) = NotificationSoundCodec.MODES.indices.first { WatchAlerts.modeValues(parse(frame(it, it, 0, 0)))["notification_sound_mode"] == word }
        var out = f
        writes[DndVibrate.SOUND]?.let { out = NotificationSoundCodec.withSoundMode(out, mode(it))!! }
        writes[DndVibrate.VIBRATION]?.let { out = NotificationSoundCodec.withVibrationMode(out, mode(it))!! }
        return out
    }

    @Test fun vibrateOnlyDndThenAlertsOffThenDndEndsBringsTheSoundBackWithItsMask() {
        // Review fix: a part that is Off keeps its mask, so the sound DndVibrate put back still has its events.
        val before = frame(1, 1, noOtherSound, 0x0003)
        val on = DndVibrate.step(true, DndVibrateState(), WatchAlerts.modeValues(parse(before)))
        val quiet = applyModes(before, on.writes)
        assertEquals(WatchAlerts.OFF, parse(quiet).soundMode)
        val off = WatchAlerts.withAlerts(quiet, false, soundHeldOff = DndVibrate.holdsSoundOff(on.state))!!
        assertEquals(noOtherSound, parse(off).soundMask)
        val end = DndVibrate.step(false, on.state, WatchAlerts.modeValues(parse(off)))
        val after = parse(applyModes(off, end.writes))
        assertEquals(WatchAlerts.CUSTOM, after.soundMode)
        assertEquals(noOtherSound, after.soundMask)
    }

    @Test fun aPickDuringVibrateOnlyDndKeepsTheSoundOffAndItsOtherChoices() {
        // Sound held Off by vibrate only during Do Not Disturb, vibration on: Calls set to "Vibration only".
        val before = frame(1, 1, noOtherSound, 0x0003)
        val on = DndVibrate.step(true, DndVibrateState(), WatchAlerts.modeValues(parse(before)))
        val quiet = applyModes(before, on.writes)
        val picked = parse(WatchAlerts.withEvent(quiet, 0, sound = false, vibration = true, soundHeldOff = DndVibrate.holdsSoundOff(on.state)))
        assertEquals(WatchAlerts.OFF, picked.soundMode)
        assertEquals(noOtherSound and 0x0001.inv(), picked.soundMask)
        assertEquals(WatchAlerts.CUSTOM, picked.vibrationMode)
        assertEquals(0x0003, picked.vibrationMask)
        // Do Not Disturb ends: the sound comes back with every other event as chosen, Calls without sound.
        val end = DndVibrate.step(false, on.state, WatchAlerts.modeValues(picked))
        val after = parse(applyModes(NotificationSoundBytes.of(picked), end.writes))
        assertEquals(WatchAlerts.CUSTOM, after.soundMode)
        assertEquals(noOtherSound and 0x0001.inv(), after.soundMask)
    }

    @Test fun alertsOnDuringVibrateOnlyDndLeaveTheHeldSoundOff() {
        val f = frame(0, 0, noOtherSound, 0x0003)
        val on = parse(WatchAlerts.withAlerts(f, true, soundHeldOff = true))
        assertEquals(WatchAlerts.OFF, on.soundMode)
        assertEquals(noOtherSound, on.soundMask)
        assertEquals(WatchAlerts.CUSTOM, on.vibrationMode)
    }

    @Test fun anOffPartKeepsItsMaskWhenAlertsGoOff() {
        val off = parse(WatchAlerts.withAlerts(frame(1, 0, noOtherSound, 0x00F0), false))
        assertEquals(0x00F0, off.vibrationMask)
    }

    /** A parsed setting back to frame bytes (the pattern as 2). */
    private object NotificationSoundBytes {
        fun of(s: NotificationSoundCodec.Setting) = byteArrayOf(
            0x42, (s.soundMode or (s.vibrationMode shl 2)).toByte(), (s.soundMask and 0xFF).toByte(), (s.soundMask shr 8).toByte(),
            (s.vibrationMask and 0xFF).toByte(), (s.vibrationMask shr 8).toByte(), 2,
        )
    }
}
