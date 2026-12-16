package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

/** Why the sound test plays a phone tone instead of the chosen sound, or nothing. */
enum class SoundTestFallback { FOLDER_EMPTY, FOLDER_GONE, FOLDER_NOT_ALLOWED, CHOSEN_FAILED, NOTHING }

/**
 * What the sound test shows: [playing], the [song] (the file of a folder, the file or the tone) and why a phone tone
 * plays instead ([fallback]). After [SoundTestFallback.NOTHING] it no longer plays but stays shown.
 */
data class SoundTest(val playing: Boolean, val song: String?, val fallback: SoundTestFallback? = null)

/** The App log line of one sound test; no Android in here. */
object SoundTestLine {
    /**
     * [folder]: the folder's name when a folder is the sound; [file]: a file is the sound; [name]: the song, file or
     * tone picked; [problem]: why no file of the folder could be picked; [failed]: the picked sound could not play;
     * [played]: some tone plays; [defaultTone]: no sound is chosen, the phone's alarm tone plays (its title is
     * localized, so it is not logged). A picked tone's title is quoted as data.
     */
    fun of(folder: String?, file: Boolean, name: String?, order: FolderOrder, problem: WakeUpFolder.Problem?,
           failed: Boolean, played: Boolean, volumeZero: Boolean, defaultTone: Boolean = false): String {
        val instead = if (played) "a phone tone plays instead" else "no tone either, a wake-up would only vibrate"
        val what = when {
            problem != null -> "the folder $folder " + when (problem) {
                WakeUpFolder.Problem.EMPTY -> "holds no audio files"
                WakeUpFolder.Problem.GONE -> "cannot be read (moved or deleted)"
                WakeUpFolder.Problem.NO_PERMISSION -> "is no longer allowed"
            } + ", " + instead
            failed && folder != null -> "'$name' from the folder $folder could not be played, $instead"
            failed -> "the chosen " + (if (file) "file '$name'" else "tone '$name'") + " could not be played (deleted or no longer allowed), $instead"
            !played -> "no tone could play, a wake-up would only vibrate"
            folder != null -> "plays '$name' from the folder $folder (" + (if (order == FolderOrder.IN_ORDER) "in order" else "random") + ")"
            file -> "plays the file '$name'"
            defaultTone -> "plays the phone's alarm tone"
            else -> "plays the tone '$name'"
        }
        return "Wake-up sound test: $what" + if (volumeZero) "; the alarm volume is 0, so the test is silent" else ""
    }
}

/**
 * The "Test sound" action of the Wake-up settings: the chosen sound plays as a ringing would ([WakeUpAudio],
 * [WakeUpFolder]) at the alarm volume, at once, for at most [LIMIT_MILLIS]. A folder's file is picked as a ringing
 * picks it, but the folder's last played file is not changed. Call on the main thread.
 */
object WakeUpSoundTest {
    const val LIMIT_MILLIS = 30_000L

    /** How long a folder may take to list its files before the test treats it as unreadable. */
    private const val FOLDER_MILLIS = 4_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var audio: WakeUpAudio? = null
    private var job: Job? = null
    private val _state = MutableStateFlow<SoundTest?>(null)
    val state: StateFlow<SoundTest?> = _state

    /** The alarm stream is at 0: the test is silent (a ringing raises it to half). */
    fun volumeZero(context: Context): Boolean = runCatching {
        context.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_ALARM) == 0
    }.getOrDefault(false)

    /** Plays the sound of [settings], named [soundName] (the tone's or file's name). */
    fun start(context: Context, settings: WakeUpSettings, soundName: String) {
        stop()
        val app = context.applicationContext
        val tree = settings.sound?.takeIf { settings.soundFolder != null }
        _state.value = SoundTest(playing = true, song = if (tree == null) soundName else null)
        job = scope.launch {
            var problem: WakeUpFolder.Problem? = null
            var song: String? = soundName
            val uri = if (tree == null) settings.sound else {
                val last = WakeUpStore(app).folderLast(tree)?.first
                val r = withTimeoutOrNull(FOLDER_MILLIS) {
                    runInterruptible(Dispatchers.IO) { WakeUpFolder.pick(app, Uri.parse(tree), settings.folderOrder, last) }
                } ?: WakeUpFolder.Result.Failed(WakeUpFolder.Problem.GONE)
                when (r) {
                    is WakeUpFolder.Result.Picked -> { song = r.entry.name; r.entry.uri }
                    is WakeUpFolder.Result.Failed -> { problem = r.problem; song = null; null }
                }
            }
            val player = WakeUpAudio(app).also { audio = it }
            val played = player.start(uri, test = true)
            val failed = player.soundFailed
            AppLog.log(LogSource.App, SoundTestLine.of(settings.soundFolder.takeIf { tree != null }, settings.soundFile != null && tree == null,
                song, settings.folderOrder, problem, failed, played, volumeZero(app), defaultTone = tree == null && settings.sound == null))
            val fallback = when {
                !played -> SoundTestFallback.NOTHING
                problem == WakeUpFolder.Problem.EMPTY -> SoundTestFallback.FOLDER_EMPTY
                problem == WakeUpFolder.Problem.GONE -> SoundTestFallback.FOLDER_GONE
                problem == WakeUpFolder.Problem.NO_PERMISSION -> SoundTestFallback.FOLDER_NOT_ALLOWED
                failed -> SoundTestFallback.CHOSEN_FAILED
                else -> null
            }
            if (!played) {
                player.stop()
                audio = null
                _state.value = SoundTest(playing = false, song = song, fallback = fallback)
                return@launch
            }
            _state.value = SoundTest(playing = true, song = song, fallback = fallback)
            delay(LIMIT_MILLIS)
            stop()
        }
    }

    /** Stops the test (a tap on Stop, the page left, a wake-up starting); nothing when none plays. */
    fun stop() {
        job?.cancel()
        job = null
        audio?.stop()
        audio = null
        _state.value = null
    }
}
