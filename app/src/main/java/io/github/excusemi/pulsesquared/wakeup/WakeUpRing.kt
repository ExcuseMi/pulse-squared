package io.github.excusemi.pulsesquared.wakeup

import kotlin.random.Random

/** The phone's player as a ring uses it ([WakeUpAudio]). */
interface RingPlayer {
    /**
     * What [start] got going: [sound], the one of the sounds asked for that plays, a phone tone's uri when none of them
     * could, null when nothing plays; [failed], why each sound asked for that was tried could not be played.
     */
    data class Started(val sound: String?, val failed: Map<String, String> = emptyMap())

    /** Stops what plays, then plays the first of [sounds] that can be played, else the phone's alarm tones. */
    suspend fun start(sounds: List<String>, gentle: Boolean, full: Boolean, fadeMillis: Long): Started

    fun stop()
}

/**
 * The phone's sound of every ring of the alarm: the first, a snooze's, "Still in bed?", a heavy sleeper's next stretch
 * and a ring again after an unanswered "Are you awake?" alike. Each starts the player with a new pick of the chosen
 * folder (or the chosen tone or file) and logs what plays; every stop stops it. No Android in here.
 */
class WakeUpRing(private val player: RingPlayer, private val log: (String) -> Unit, private val random: Random = Random.Default) {
    /**
     * The chosen folder at the ring: its shown [name], [order], its children as read now (null: unreadable; [allowed]:
     * its read permission is still held) and the [last] file played; [slow]: it gave no answer in time.
     */
    data class Folder(val name: String, val order: FolderOrder, val entries: List<FolderEntry>?, val allowed: Boolean, val last: String?,
                      val slow: Boolean = false)

    /** The chosen sound: [folder], or [tone] (a file when [isFile]; null: the phone's alarm tone). */
    data class Sound(val tone: String?, val isFile: Boolean, val folder: Folder?, val fadeSeconds: Int)

    /** [played]: anything plays; [folderFile]: the folder's file that plays, or was picked when none could (the last one played). */
    data class Rang(val played: Boolean, val folderFile: String?)

    /** Starts the phone's sound of [s]. */
    suspend fun start(s: WakeState.Ringing, sound: Sound): Rang {
        // After the watch did not wake you it is loud at once; a heavy sleeper's next stretch starts at full volume and stays there.
        val gentle = s.stillInBed && s.stretch == 0
        val full = s.loud || s.stretch > 0
        val fade = sound.fadeSeconds * 1_000L
        val folder = sound.folder
        val rang = if (folder == null) {
            val started = player.start(listOfNotNull(sound.tone), gentle, full, fade)
            if (sound.tone != null && started.sound != sound.tone)
                log("Wake-up: the chosen sound " + (if (sound.isFile) "file" else "tone") + " could not be played (" +
                    (started.failed[sound.tone] ?: "deleted or no longer allowed") + "), " +
                    if (started.sound != null) "a phone tone plays instead" else "no tone either")
            Rang(started.sound != null, null)
        } else when (val r = FolderRing.pick(folder.entries, folder.allowed, folder.order, folder.last, random, folder.slow)) {
            is WakeUpFolder.Result.Failed -> {
                log(FolderRing.problemLine(folder.name, r.problem))
                Rang(player.start(emptyList(), gentle, full, fade).sound != null, null)
            }
            is WakeUpFolder.Result.Picked -> {
                val tries = FolderRing.tries(folder.entries.orEmpty(), r.entry)
                val started = player.start(tries.map { it.uri }, gentle, full, fade)
                val plays = tries.firstOrNull { it.uri == started.sound }
                val why = started.failed[r.entry.uri] ?: "unknown"
                log(when (plays) {
                    r.entry -> FolderRing.playsLine(r.entry.name, folder.name, folder.order)
                    null -> FolderRing.failedLine(r.entry.name, why, tries.size - 1, folder.name, started.sound != null)
                    else -> FolderRing.otherLine(r.entry.name, why, plays.name, folder.name)
                })
                Rang(started.sound != null, (plays ?: r.entry).name)
            }
        }
        if (!rang.played) log("Wake-up: no tone could play, vibration only")
        return rang
    }

    fun stop() = player.stop()

    companion object {
        /**
         * What sounds now: a new key starts a new ring (or buzz, or question) after stopping the one before; null when
         * nothing sounds. Each ring of the same alarm has its own start time, so it is a new key.
         */
        fun key(s: WakeState): Any? = when (s) {
            is WakeState.Ringing -> Triple(s.alarm, s.since, s.stillInBed)
            is WakeState.Buzzing -> Triple(s.alarm, s.since, "buzz")
            is WakeState.Asking -> Triple(s.alarm, s.asked, "ask")
            is WakeState.AwakeCheck -> s.asked?.let { Triple(s.alarm, it, "ask") }
            else -> null
        }
    }
}
