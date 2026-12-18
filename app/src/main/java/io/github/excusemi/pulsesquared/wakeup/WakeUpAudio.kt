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

/** The gain starts quietly and reaches full volume after [fadeMillis] (one minute by default); 0: full at once. */
internal fun wakeUpGain(elapsedMillis: Long, fadeMillis: Long = WakeUpAudio.FADE_MILLIS): Float =
    if (fadeMillis <= 0) 1f else 0.1f + 0.9f * (elapsedMillis.coerceIn(0, fadeMillis).toFloat() / fadeMillis.toFloat())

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

/**
 * Owns the phone sound and vibration for one ringing session. Call on the main thread; the sound itself is opened off
 * it ([RingOpen]), the vibration starts before.
 */
class WakeUpAudio(context: Context) : RingPlayer {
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
    private var fadeMillis = FADE_MILLIS
    private var gainLimit = 1f
    private var hushed = false
    /** Counts the starts and stops: a start whose sound opened after a later stop leaves it silent. */
    private var sessions = 0
    /** The alarm vibration runs ([vibrate]). */
    private var vibrating = false
    private var hushedAt = 0L
    private val ramp = object : Runnable {
        override fun run() {
            val active = player ?: return
            if (hushed) return
            val gain = wakeUpGain(SystemClock.elapsedRealtime() - startedAt, fadeMillis) * gainLimit
            runCatching { active.setVolume(gain, gain) }
            if (gain < gainLimit) handler.postDelayed(this, 1_000)
        }
    }

    /**
     * The [sound] passed to the last [start] could not be played (a file deleted or no longer allowed, a tone gone):
     * a tone of the fallback chain plays instead, or none.
     */
    var soundFailed = false
        private set

    /**
     * Returns false when no available alarm tone could be played. Vibration can still work. [full]: at full volume at
     * once, the alarm stream too (a heavy sleeper's ringing after its first stretch). [fadeMillis]: how long it takes
     * to reach full volume otherwise; 0: at once (the alarm stream stays at the person's volume, at least half).
     * [test]: the sound test on the settings page, the same sound and fallbacks at the alarm volume as it is set, at
     * once, without vibration and without raising the volume.
     */
    suspend fun start(sound: String?, gentle: Boolean = false, full: Boolean = false, fadeMillis: Long = FADE_MILLIS, test: Boolean = false): Boolean {
        val started = play(listOfNotNull(sound), gentle, full, fadeMillis, test)
        soundFailed = sound != null && started.sound != sound
        return started.sound != null
    }

    /** A ring: the first of [sounds] that can be played (a folder's files in turn), else the phone's alarm tones. */
    override suspend fun start(sounds: List<String>, gentle: Boolean, full: Boolean, fadeMillis: Long): RingPlayer.Started {
        val started = play(sounds, gentle, full, fadeMillis, test = false)
        soundFailed = sounds.isNotEmpty() && started.sound !in sounds
        return started
    }

    /**
     * Starts the alarm vibration now, before any sound is opened; nothing when it runs already. [stop] ends it; a hush
     * does not.
     */
    fun vibrate() {
        if (vibrating) return
        vibrating = true
        runCatching { vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 500, 600, 1300), 0), attributes) }
    }

    private suspend fun play(sounds: List<String>, gentle: Boolean, full: Boolean, fadeMillis: Long, test: Boolean): RingPlayer.Started {
        // What sounded stops; a vibration started for this ring ([vibrate]) goes on, the sound test has none.
        halt(vibration = test)
        val session = ++sessions
        hushed = false
        soundFailed = false
        this.fadeMillis = if (full || test) 0 else fadeMillis.coerceAtLeast(0)
        gainLimit = if (gentle && !test) GENTLE else 1f
        if (!test) vibrate()
        val tones = listOfNotNull(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)).map { it.toString() }
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes).setOnAudioFocusChangeListener { }.build()
        runCatching { audio.requestAudioFocus(request) }
        focus = request
        // The person's alarm volume, but never so low that the alarm cannot be heard: at least half.
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        val floor = if (full) max else (max + 1) / 2
        val current = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        if (current < floor && !test) {
            oldVolume = current
            raisedVolume = floor
            runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, floor, 0) }
        }
        // The sounds open off the main thread, each within a deadline, so a slow or cloud file falls back quickly.
        val opened = RingOpen.first(sounds, tones - sounds.toSet(), open = { uri ->
            MediaPlayer().also { candidate ->
                try {
                    candidate.setAudioAttributes(attributes)
                    candidate.setDataSource(app, Uri.parse(uri))
                    candidate.isLooping = true
                    candidate.setWakeMode(app, PowerManager.PARTIAL_WAKE_LOCK)
                    candidate.prepare()
                } catch (e: Exception) {
                    candidate.release()
                    throw e
                }
            }
        }, use = { candidate ->
            if (session != sessions) return@first
            // A hush that came while the sound was opening holds: it starts silent.
            val first = if (hushed) 0f else wakeUpGain(0, this.fadeMillis) * gainLimit
            candidate.setVolume(first, first)
            candidate.start()
        }, release = { it.release() })
        val candidate = opened.player
        if (session != sessions) {
            // Stopped while the sound was opening: it must not play on.
            candidate?.let { runCatching { it.stop() }; it.release() }
            return RingPlayer.Started(null, opened.failed)
        }
        if (candidate != null && opened.uri != null) {
            player = candidate
            startedAt = SystemClock.elapsedRealtime()
            if (hushed) hushedAt = startedAt else handler.postDelayed(ramp, 1_000)
            return RingPlayer.Started(opened.uri, opened.failed)
        }
        restoreAudio()
        return RingPlayer.Started(null, opened.failed)
    }

    companion object {
        /** The "Still in bed?" ring stays at this part of the volume. */
        const val GENTLE = 0.35f
        /** How long the ringing takes to reach full volume unless set otherwise ([WakeUpSettings.fadeSeconds]). */
        const val FADE_MILLIS = 60_000L
    }

    /**
     * [on]: the tone plays on silently (vibration goes on); off: it returns at the volume it had, the ramp going on
     * from there.
     */
    fun hush(on: Boolean) {
        if (on == hushed) return
        hushed = on
        // While the sound is still opening, the hush is kept and the sound starts silent.
        val active = player
        if (on) {
            handler.removeCallbacks(ramp)
            hushedAt = SystemClock.elapsedRealtime()
            active?.let { runCatching { it.setVolume(0f, 0f) } }
        } else {
            if (active == null) return
            startedAt += SystemClock.elapsedRealtime() - hushedAt
            handler.removeCallbacks(ramp)
            handler.post(ramp)
        }
    }

    override fun stop() = halt(vibration = true)

    /** Stops the sound, and the vibration when [vibration]. */
    private fun halt(vibration: Boolean) {
        sessions++
        hushed = false
        handler.removeCallbacks(ramp)
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        if (vibration) {
            vibrating = false
            runCatching { vibrator.cancel() }
        }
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
