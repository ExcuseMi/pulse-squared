package io.github.excusemi.pulsesquared.ui.watchhealth

import org.avmedia.gshockapi.io.NotificationSoundCodec

/**
 * Per-event alerts as the one model of the watch's sound and vibration (0x42). The page never shows the sound and
 * vibration modes: it shows each event's part as the watch acts on it (On: every event has that part, Off: none,
 * Custom: the mask) and writes masks with both modes Custom. "Watch alerts" off writes both modes Off and keeps the
 * masks, so on again is Custom with the same masks. A part the watch cannot do ([canSound], [canVibrate] false) counts
 * as Off and is never written. Pure: frames in, frames out.
 */
object WatchAlerts {
    const val OFF = 0
    const val CUSTOM = NotificationSoundCodec.CUSTOM
    const val ON = 2

    /** Every event's bit. */
    val ALL: Int = (1 shl NotificationSoundCodec.EVENTS.size) - 1

    /** The bytes one write of this page touches: both modes and both masks. */
    val TOUCHED: Set<Int> = NotificationSoundCodec.MODE_BYTES + NotificationSoundCodec.SOUND_MASK_BYTES + NotificationSoundCodec.VIBRATION_MASK_BYTES

    /** The events that have a part as the watch acts on it: On is all, Off none, Custom the mask. */
    fun effective(mode: Int, mask: Int): Int = when (mode) {
        OFF -> 0
        CUSTOM -> mask and ALL
        else -> ALL
    }

    /** What the page shows: per part, the events that have it; [on] is the Watch alerts switch. */
    data class Shown(val sound: Int, val vibration: Int, val on: Boolean) {
        fun soundOn(event: Int) = sound shr event and 1 != 0
        fun vibrationOn(event: Int) = vibration shr event and 1 != 0
    }

    fun shown(s: NotificationSoundCodec.Setting, canSound: Boolean = true, canVibrate: Boolean = true) = Shown(
        sound = if (canSound) effective(s.soundMode, s.soundMask) else 0,
        vibration = if (canVibrate) effective(s.vibrationMode, s.vibrationMask) else 0,
        on = (canSound && s.soundMode != OFF) || (canVibrate && s.vibrationMode != OFF),
    )

    /**
     * One event's pick: the masks as shown are written (a part in On or Off becomes its mask), the event's parts set,
     * and the modes Custom; null leaves that part of the event. A part the watch cannot do keeps its mode and mask.
     * A part that is Off because the app holds it so ([soundHeldOff], [vibrationHeldOff]: vibrate only during Do Not
     * Disturb) or because Watch alerts are off (every part it can do Off) keeps its mode Off and gets the pick in its
     * kept mask: a pick then silences nothing else, and whatever puts it back later finds every kept choice.
     */
    fun withEvent(frame: ByteArray, event: Int, sound: Boolean?, vibration: Boolean?, canSound: Boolean = true, canVibrate: Boolean = true,
        soundHeldOff: Boolean = false, vibrationHeldOff: Boolean = false): ByteArray? {
        val s = NotificationSoundCodec.parse(frame) ?: return null
        if (event !in NotificationSoundCodec.EVENTS.indices) return null
        val allOff = !shown(s, canSound, canVibrate).on
        // A part's mask and mode after the pick (mode null: left as it is).
        fun part(mode: Int, mask: Int, pick: Boolean?, held: Boolean): Pair<Int, Int?> {
            if (mode == OFF && (allOff || held)) return (pick?.let { bit(mask and ALL, event, it) } ?: (mask and ALL)) to null
            val m = effective(mode, mask)
            return (pick?.let { bit(m, event, it) } ?: m) to CUSTOM
        }
        val (soundMask, soundMode) = part(s.soundMode, s.soundMask, sound, soundHeldOff)
        val (vibrationMask, vibrationMode) = part(s.vibrationMode, s.vibrationMask, vibration, vibrationHeldOff)
        return withParts(frame, soundMask.takeIf { canSound }, vibrationMask.takeIf { canVibrate },
            soundMode.takeIf { canSound }, vibrationMode.takeIf { canVibrate })
    }

    /**
     * The Watch alerts switch. Off: both modes Off, the masks as shown kept (so on again shows the same); a part already
     * Off keeps its mask as it is (vibrate only during Do Not Disturb puts it back later). On: the parts the watch can
     * do in Custom with their kept masks, but a part the app holds Off stays Off; when none of them has any event, every
     * event gets them.
     */
    fun withAlerts(frame: ByteArray, on: Boolean, canSound: Boolean = true, canVibrate: Boolean = true,
        soundHeldOff: Boolean = false, vibrationHeldOff: Boolean = false): ByteArray? {
        val s = NotificationSoundCodec.parse(frame) ?: return null
        if (!on) {
            // Kept as shown: a part in On keeps every event, one in Custom or Off keeps its mask.
            val sound = if (s.soundMode == ON) ALL else s.soundMask
            val vibration = if (s.vibrationMode == ON) ALL else s.vibrationMask
            val masks = withParts(frame, sound, vibration, null, null) ?: return null
            return NotificationSoundCodec.withVibrationMode(NotificationSoundCodec.withSoundMode(masks, OFF) ?: return null, OFF)
        }
        val empty = (!canSound || s.soundMask and ALL == 0) && (!canVibrate || s.vibrationMask and ALL == 0)
        fun mode(held: Boolean) = if (held) null else CUSTOM
        return withParts(frame,
            if (canSound) (if (empty) ALL else s.soundMask) else null,
            if (canVibrate) (if (empty) ALL else s.vibrationMask) else null,
            if (canSound) mode(soundHeldOff) else null, if (canVibrate) mode(vibrationHeldOff) else null)
    }

    /** [sound] and [vibration] as the masks (null: left), each part's mode set to [soundMode] or [vibrationMode] (null: left). */
    private fun withParts(frame: ByteArray, sound: Int?, vibration: Int?, soundMode: Int?, vibrationMode: Int?): ByteArray? {
        var f = frame
        for (e in NotificationSoundCodec.EVENTS.indices) {
            if (sound != null) f = NotificationSoundCodec.withSoundEvent(f, e, sound shr e and 1 != 0) ?: return null
            if (vibration != null) f = NotificationSoundCodec.withVibrationEvent(f, e, vibration shr e and 1 != 0) ?: return null
        }
        if (soundMode != null) f = NotificationSoundCodec.withSoundMode(f, soundMode) ?: return null
        if (vibrationMode != null) f = NotificationSoundCodec.withVibrationMode(f, vibrationMode) ?: return null
        return f
    }

    private fun bit(mask: Int, event: Int, on: Boolean) = if (on) mask or (1 shl event) else mask and (1 shl event).inv()

    /** The modes as the catalog's values ("off", "custom_per_event", "on"), for the catalog settings of the same frame. */
    fun modeValues(s: NotificationSoundCodec.Setting): Map<String, Any?> {
        val word = { m: Int -> io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry.word(NotificationSoundCodec.MODES[m]) }
        return mapOf("notification_sound_mode" to word(s.soundMode), "notification_vibration_mode" to word(s.vibrationMode))
    }

    /** "Call sound on, vibration off" for the App log. */
    fun logEvent(event: Int, sound: Boolean?, vibration: Boolean?): String =
        NotificationSoundCodec.EVENTS[event] + " " + listOfNotNull(sound?.let { "sound " + onOff(it) }, vibration?.let { "vibration " + onOff(it) }).joinToString(", ")

    private fun onOff(b: Boolean) = if (b) "on" else "off"}
