package io.github.excusemi.pulsesquared.watchbutton

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.KeyEvent
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource

/** A media key the watch button sends, with its Android key code and its name in the log. */
enum class MediaKey(val code: Int, val logName: String) {
    PLAY_PAUSE(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "play/pause"),
    NEXT(KeyEvent.KEYCODE_MEDIA_NEXT, "next track"),
    PREVIOUS(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "previous track");

    companion object {
        fun of(step: ButtonStep): MediaKey? = when (step) {
            ButtonStep.PlayPause -> PLAY_PAUSE
            ButtonStep.NextTrack -> NEXT
            ButtonStep.PreviousTrack -> PREVIOUS
            else -> null
        }
    }
}

/** What the phone's media is doing at a press: [playing] sound now; [sessions] media apps with a session (null: unknown). */
data class MediaNow(val playing: Boolean, val sessions: Int?)

/** Whether a media key is sent. Pure. */
object MediaKeyRule {
    /**
     * Null: send [key]; else why not, in the log's words. Play/pause always goes (it may start the last media app
     * again, like a headset). Next and previous need something to skip: sound now, or a media app with a session
     * (known only with notification access).
     */
    fun whyNot(key: MediaKey, now: MediaNow): String? = when {
        key == MediaKey.PLAY_PAUSE || now.playing -> null
        now.sessions == null || now.sessions == 0 -> "no media playing"
        else -> null
    }
}

/** Sends media keys to the playing media app, like a headset's buttons: a key down and up through [AudioManager]. */
object MediaKeys {
    /** The watch [target] pressed [key]: sent, or one log line why not and the failure buzz. Throws with why for the press's Recent row. */
    suspend fun press(context: Context, key: MediaKey, target: String?) {
        val c = context.applicationContext
        val audio = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val now = MediaNow(runCatching { audio.isMusicActive }.getOrDefault(false), sessions(c))
        val why = MediaKeyRule.whyNot(key, now) ?: runCatching { send(audio, key) }.exceptionOrNull()?.let { "not sent (${it.javaClass.simpleName})" }
        if (why == null) {
            AppLog.log(LogSource.App, "Watch button: ${key.logName} sent" + if (now.playing) "" else " (nothing playing)")
            return
        }
        AppLog.log(LogSource.App, "Watch button: ${key.logName} not sent: $why")
        runCatching {
            io.github.excusemi.pulsesquared.providers.builtin.automations.LiveBindings.buzzResult(c, target, false,
                c.getString(R.string.media_buzz_failed), c.getString(titleOf(key)))
        }
        error(why)
    }

    fun titleOf(key: MediaKey): Int = when (key) {
        MediaKey.PLAY_PAUSE -> R.string.media_play_pause
        MediaKey.NEXT -> R.string.media_next
        MediaKey.PREVIOUS -> R.string.media_previous
    }

    private fun send(audio: AudioManager, key: MediaKey) {
        val t = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, key.code, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, key.code, 0))
    }

    /** The media apps with a session that is playing or paused; null without notification access. */
    private fun sessions(c: Context): Int? = runCatching {
        val m = c.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        m.getActiveSessions(ComponentName(c, io.github.excusemi.pulsesquared.services.NotificationMonitorService::class.java))
            .count { it.playbackState?.state in setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_PAUSED, PlaybackState.STATE_BUFFERING) }
    }.getOrNull()
}
