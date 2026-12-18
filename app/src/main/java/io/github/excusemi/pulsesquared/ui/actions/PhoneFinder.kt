package io.github.excusemi.pulsesquared.ui.actions

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.session.Session
import io.github.excusemi.pulsesquared.ui.common.AppSnackbar
import timber.log.Timber
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.abs

object PhoneFinder {
    private const val NOTIFICATION_ID = 1001
    private const val CHANNEL_ID = "phone_finder_channel"
    private const val WAKE_LOCK_TAG = "pulsesquared:PhoneFinderWakeLock"
    private const val WAKE_LOCK_TIMEOUT_MS = 35_000L
    private const val RING_MS = 30_000L

    private data class State(
        val mediaPlayer: MediaPlayer? = null,
        val sensorHandler: SensorHandler? = null,
        val wakeLock: PowerManager.WakeLock? = null,
        val audioFocusRequest: AudioFocusRequest? = null,
        val resetVolume: () -> Unit = {},
        val sessionHook: AutoCloseable? = null
    )

    private var state = State()

    private val _ringing = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** True while the phone rings (a short-link watch's find phone visit lets the watch go when it stops). */
    val ringing: kotlinx.coroutines.flow.StateFlow<Boolean> = _ringing

    /** The id of the last ring started (a ring that joins one that runs keeps its id). */
    private var ringId = 0L

    private val _endedRing = kotlinx.coroutines.flow.MutableStateFlow(0L)

    /**
     * The id of the last ring that ended, by any path (lifted, Stop, 30 seconds, the link, a failed start). A state, so
     * an end before anyone looks is not lost: compare it with the id [ring] gave.
     */
    val endedRing: kotlinx.coroutines.flow.StateFlow<Long> = _endedRing

    /**
     * Rings the phone until it is lifted, 30 seconds pass, or [session] closes.
     *
     * @param session the live watch connection to tie the ring to, or null when the watch is not
     * connected (e.g. started by voice), in which case only lifting and the timeout stop it.
     * @param onRing told the id of the ring this call started or joined, before it can fail: that ring has ended once
     * [endedRing] reaches it.
     */
    @Synchronized
    fun ring(context: Context, session: Session? = null, onRing: (Long) -> Unit = {}): Result<Unit> = runCatching {
        Timber.d("PhoneFinder: ring() called")
        // Already ringing (the watch button again, a routine, both): the ring that runs goes on, with its own player and
        // the alarm volume it found; only its 30 seconds start again and it follows the newest link.
        if (_ringing.value && state.mediaPlayer != null) {
            Timber.i("PhoneFinder: already ringing, the ring goes on")
            onRing(ringId)
            state.wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS)
            RingCanceler.schedule(RING_MS) { stopRing(context, StopReason.TIMEOUT) }
            bindToSession(context, session)
            return@runCatching
        }
        ringId++
        onRing(ringId)
        acquireWakeLock(context)
        alarmUri(context)?.let { uri ->
            startAudio(context, uri)
            detectPhoneLifting(context, session)
            _ringing.value = true
        } ?: throw IllegalStateException(context.getString(R.string.unable_to_get_default_sound_uri))
    }.onFailure { e ->
        Timber.e(e, "Failed to ring phone")
        AppSnackbar(context.getString(R.string.unable_to_get_default_sound_uri))
        stopRing(context, StopReason.FAILURE)
    }

    private fun acquireWakeLock(context: Context) {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        @Suppress("DEPRECATION")
        val wakeLock = powerManager.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE,
            WAKE_LOCK_TAG
        ).apply {
            setReferenceCounted(false)
            acquire(WAKE_LOCK_TIMEOUT_MS)
        }
        Timber.d("PhoneFinder: wake lock acquired (Screen Bright + Wakeup)")
        state = state.copy(wakeLock = wakeLock)
    }

    private fun startAudio(context: Context, alarmUri: android.net.Uri) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val previousVolume = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .setFlags(AudioAttributes.FLAG_AUDIBILITY_ENFORCED)
            .build()

        val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(audioAttributes)
            .setAcceptsDelayedFocusGain(true)
            .setOnAudioFocusChangeListener { } // Required for delayed focus gain
            .build()

        // What undoes the ring is kept before anything changes: any failure below (the sound that does not load) puts
        // the volume back and lets the focus go ([stopRing]). The volume is also kept on the phone, for a ring cut by
        // the app's process ending ([restoreIfCut]).
        KeptVolume.save(context, previousVolume)
        state = state.copy(audioFocusRequest = focusRequest, resetVolume = {
            runCatching { audioManager.setStreamVolume(AudioManager.STREAM_ALARM, previousVolume, 0) }
            runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
            KeptVolume.clear(context)
        })

        audioManager.setStreamVolume(
            AudioManager.STREAM_ALARM,
            audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM),
            AudioManager.FLAG_PLAY_SOUND
        )
        val focusResult = audioManager.requestAudioFocus(focusRequest)
        Timber.d("PhoneFinder: Audio focus request result: $focusResult")

        // Kept before it is set up, so a failed setup still releases it.
        val mediaPlayer = newPlayer()
        state = state.copy(mediaPlayer = mediaPlayer)
        mediaPlayer.apply {
            setAudioAttributes(audioAttributes)
            setDataSource(context, alarmUri)
            isLooping = true
            setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK)
            prepare()
            start()
        }
        Timber.d("PhoneFinder: MediaPlayer started. isPlaying=${mediaPlayer.isPlaying}")
    }

    /**
     * App start: a ring cut by the process ending (killed while ringing) left the alarm volume at its maximum; the
     * volume it found is put back. Nothing when no ring was cut.
     */
    @Synchronized
    fun restoreIfCut(context: Context) {
        if (_ringing.value) return
        val before = KeptVolume.get(context) ?: return
        runCatching {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, before, 0)
            Timber.i("PhoneFinder: the alarm volume of a ring that was cut is back")
        }
        KeptVolume.clear(context)
    }

    /** The alarm volume before a ring, kept on the phone while it rings. */
    private object KeptVolume {
        private const val PREFS = "phone_finder"
        private const val KEY = "alarm_volume_before"
        private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fun save(c: Context, v: Int) = prefs(c).edit().putInt(KEY, v).commit()
        fun get(c: Context): Int? = prefs(c).takeIf { it.contains(KEY) }?.getInt(KEY, 0)
        fun clear(c: Context) { prefs(c).edit().remove(KEY).commit() }
    }

    /** Test seams: the sound to ring and the player. */
    internal var alarmUri: (Context) -> android.net.Uri? = ::getAlarmUri
    internal var newPlayer: () -> MediaPlayer = ::MediaPlayer

    private fun getAlarmUri(context: Context): android.net.Uri? {
        val candidates = listOf(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        ).filterNotNull()

        for (uri in candidates) {
            if (isPlayable(context, uri)) return uri
        }

        // Fallback: search for any available ringtone
        return try {
            val manager = RingtoneManager(context).apply { setType(RingtoneManager.TYPE_ALARM) }
            val cursor = manager.cursor
            if (cursor.moveToFirst()) {
                manager.getRingtoneUri(cursor.position)
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun isPlayable(context: Context, uri: android.net.Uri): Boolean {
        return try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (e: Exception) {
            false
        }
    }

    private fun detectPhoneLifting(context: Context, session: Session?) {
        state = state.copy(sensorHandler = SensorHandler(context) { stopRing(context, StopReason.LIFTED) })
        state.sensorHandler?.startListening()

        // Auto-stop ringing after 30 seconds
        RingCanceler.schedule(RING_MS) {
            stopRing(context, StopReason.TIMEOUT)
        }

        bindToSession(context, session)
    }

    /**
     * Stops the ring when [session] closes. Replaces the hook of an earlier link; a trigger without a link (by voice, a
     * routine) keeps the hook the ring has.
     */
    private fun bindToSession(context: Context, session: Session?) {
        if (session == null) return
        state.sessionHook?.close()
        val hook = session?.registerCloseHook { stopRing(context, StopReason.DISCONNECTED) }
        state = state.copy(sessionHook = hook)
    }

    /** Why the ring stopped, for the log. */
    private enum class StopReason { FAILURE, LIFTED, TIMEOUT, DISCONNECTED, STOP_TAPPED }

    /** The Find phone screen's Stop: the ring ends and the alarm volume is what it was before. */
    fun stop(context: Context) = stopRing(context, StopReason.STOP_TAPPED)

    /** Whether a player is kept now, and a link's close hook (for tests). */
    internal val hasPlayer: Boolean get() = state.mediaPlayer != null
    internal val hasSessionHook: Boolean get() = state.sessionHook != null

    // From the sensor thread, the timer thread, the session's close hook and the screen: one at a time.
    @Synchronized
    private fun stopRing(context: Context, reason: StopReason) {
        Timber.d("PhoneFinder: stopRing() called. Reason: $reason")
        // The 30 seconds' timer is not needed any more (it is the one that runs this at TIMEOUT: left to end by itself).
        if (reason != StopReason.TIMEOUT) RingCanceler.cancel()
        state.sessionHook?.close()
        state.mediaPlayer?.let {
            try {
                if (it.isPlaying) it.stop()
                it.release()
            } catch (e: Exception) {
                Timber.e(e, "Error stopping MediaPlayer")
            }
        }
        state.resetVolume()
        state.sensorHandler?.stopListening()
        state.wakeLock?.let {
            if (it.isHeld) {
                it.release()
                Timber.d("PhoneFinder: wake lock released")
            }
        }

        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancel(NOTIFICATION_ID)

        state = State() // Reset state
        _ringing.value = false
        _endedRing.value = ringId
        Timber.d("PhoneFinder: Ringing stopped and state reset")
    }

    private object RingCanceler {
        private var executor: ScheduledExecutorService? = null

        fun schedule(delay: Long, action: () -> Unit) {
            executor?.shutdownNow()
            executor = Executors.newSingleThreadScheduledExecutor().apply {
                schedule(action, delay, TimeUnit.MILLISECONDS)
            }
        }

        fun cancel() {
            executor?.shutdownNow()
            executor = null
        }
    }

    private class SensorHandler(
        context: Context,
        private val onPhoneLifted: () -> Unit
    ) : SensorEventListener {
        private val sensorManager =
            context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        private var startTime = System.currentTimeMillis()

        fun startListening() {
            startTime = System.currentTimeMillis()
            accelerometer?.let { sensor ->
                sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            }
        }

        fun stopListening() {
            sensorManager.unregisterListener(this)
        }

        override fun onSensorChanged(event: SensorEvent?) {
            // Ignore first 2 seconds to allow user to put phone down or avoid false triggers
            if (System.currentTimeMillis() - startTime < 2000) return

            event?.takeIf { it.sensor.type == Sensor.TYPE_ACCELEROMETER }?.let { e ->
                val x = e.values[0]
                val y = e.values[1]
                val z = e.values[2]

                val magnitude = kotlin.math.sqrt(x * x + y * y + z * z)
                val deviation = abs(magnitude - SensorManager.GRAVITY_EARTH)

                // Increased threshold to 3.0f to avoid false triggers from vibration
                if (deviation > 3.0f) {
                    Timber.d("Phone picked up: deviation=$deviation")
                    stopListening()
                    onPhoneLifted()
                }
            }
        }

        override fun onAccuracyChanged(p0: Sensor?, p1: Int) {}
    }
}