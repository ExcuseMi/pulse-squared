package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator

/** The gain starts quietly and reaches full volume after one minute. */
internal fun wakeUpGain(elapsedMillis: Long): Float =
    0.1f + 0.9f * (elapsedMillis.coerceIn(0, 60_000).toFloat() / 60_000f)

/**
 * The phone's Do Not Disturb at total silence: Android mutes every sound and vibration then, alarms too, and the app
 * cannot ring through it. The wake-up is never held for it: the watch buzz is sent as always and is the signal left.
 * Pure.
 */
object PhoneSilence {
    fun muted(filter: Int): Boolean = filter == io.github.excusemi.pulsesquared.notifications.PhoneDnd.NONE

    /** The App log line when the phone would ring at [clock] while muted; null when it is not muted. */
    fun line(filter: Int, clock: String, watchReachable: Boolean): String? = if (!muted(filter)) null else
        "Wake-up: $clock, the phone is on Do Not Disturb (total silence): Android mutes its alarm sound and vibration, " +
            if (watchReachable) "the watch buzz goes on" else "and no watch is connected: nothing can be heard"
}

/** Owns the phone sound and vibration for one ringing session. Call on the main thread. */
class WakeUpAudio(context: Context) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val vibrator = app.getSystemService(Vibrator::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var oldVolume: Int? = null
    private var raisedVolume: Int? = null
    private var startedAt = 0L
    private var gainLimit = 1f
    private var hushed = false
    private var hushedAt = 0L
    private val ramp = object : Runnable {
        override fun run() {
            val active = player ?: return
            if (hushed) return
            val gain = wakeUpGain(SystemClock.elapsedRealtime() - startedAt) * gainLimit
            runCatching { active.setVolume(gain, gain) }
            if (gain < gainLimit) handler.postDelayed(this, 1_000)
        }
    }

    /**
     * Returns false when no available alarm tone could be played. Vibration can still work. [full]: at full volume at
     * once, the alarm stream too (a heavy sleeper's ringing after its first stretch).
     */
    fun start(sound: String?, gentle: Boolean = false, full: Boolean = false): Boolean {
        stop()
        hushed = false
        gainLimit = if (gentle) GENTLE else 1f
        runCatching { vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 500, 600, 1300), 0), attributes) }
        val candidates = listOfNotNull(sound?.let(Uri::parse),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)).distinct()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes).setOnAudioFocusChangeListener { }.build()
        runCatching { audio.requestAudioFocus(request) }
        focus = request
        // The person's alarm volume, but never so low that the alarm cannot be heard: at least half.
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        val floor = if (full) max else (max + 1) / 2
        val current = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        if (current < floor) {
            oldVolume = current
            raisedVolume = floor
            runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, floor, 0) }
        }
        for (uri in candidates) {
            val candidate = MediaPlayer()
            try {
                candidate.setAudioAttributes(attributes)
                candidate.setDataSource(app, uri)
                candidate.isLooping = true
                candidate.setWakeMode(app, PowerManager.PARTIAL_WAKE_LOCK)
                candidate.prepare()
                val first = if (full) gainLimit else 0.1f * gainLimit
                candidate.setVolume(first, first)
                candidate.start()
                player = candidate
                // At full volume the ramp is already at its end.
                startedAt = SystemClock.elapsedRealtime() - if (full) 60_000 else 0
                handler.postDelayed(ramp, 1_000)
                return true
            } catch (_: Exception) {
                candidate.release()
            }
        }
        restoreAudio()
        return false
    }

    companion object {
        /** The "Still in bed?" ring stays at this part of the volume. */
        const val GENTLE = 0.35f
    }

    /**
     * [on]: the tone plays on silently (vibration goes on); off: it returns at the volume it had, the ramp going on
     * from there.
     */
    fun hush(on: Boolean) {
        val active = player ?: return
        if (on == hushed) return
        hushed = on
        if (on) {
            handler.removeCallbacks(ramp)
            hushedAt = SystemClock.elapsedRealtime()
            runCatching { active.setVolume(0f, 0f) }
        } else {
            startedAt += SystemClock.elapsedRealtime() - hushedAt
            handler.removeCallbacks(ramp)
            handler.post(ramp)
        }
    }

    fun stop() {
        hushed = false
        handler.removeCallbacks(ramp)
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        runCatching { vibrator.cancel() }
        restoreAudio()
    }

    private fun restoreAudio() {
        // Do not overwrite a volume change made by the person while the alarm was sounding.
        val previous = oldVolume
        if (previous != null && audio.getStreamVolume(AudioManager.STREAM_ALARM) == raisedVolume) {
            runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, previous, 0) }
        }
        oldVolume = null
        raisedVolume = null
        focus?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
        focus = null
    }
}
