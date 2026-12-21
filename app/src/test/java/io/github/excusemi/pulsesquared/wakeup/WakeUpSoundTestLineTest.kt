package io.github.excusemi.pulsesquared.wakeup

import org.junit.Assert.assertEquals
import org.junit.Test

class WakeUpSoundTestLineTest {
    private fun line(folder: String? = null, file: Boolean = false, name: String? = "Bright", problem: WakeUpFolder.Problem? = null,
                     failed: Boolean = false, played: Boolean = true, zero: Boolean = false, order: FolderOrder = FolderOrder.RANDOM,
                     default: Boolean = false) =
        SoundTestLine.of(folder, file, name, order, problem, failed, played, zero, default)

    @Test fun folderSong() = assertEquals("Wake-up sound test: plays 'a.mp3' from the folder Songs (in order)",
        line(folder = "Songs", name = "a.mp3", order = FolderOrder.IN_ORDER))

    @Test fun tone() = assertEquals("Wake-up sound test: plays the tone 'Bright'", line())

    @Test fun defaultToneIsNotNamed() = assertEquals("Wake-up sound test: plays the phone's alarm tone", line(name = "Wekker", default = true))

    @Test fun toneFailed() = assertEquals(
        "Wake-up sound test: the chosen tone 'Bright' could not be played (deleted or no longer allowed), a phone tone plays instead",
        line(failed = true))

    @Test fun file() = assertEquals("Wake-up sound test: plays the file 'x.mp3'", line(file = true, name = "x.mp3"))

    @Test fun emptyFolder() = assertEquals("Wake-up sound test: the folder Songs holds no audio files, a phone tone plays instead",
        line(folder = "Songs", name = null, problem = WakeUpFolder.Problem.EMPTY))

    @Test fun slowFolder() = assertEquals("Wake-up sound test: the folder Songs gave no answer within 4 s, a phone tone plays instead",
        line(folder = "Songs", name = null, problem = WakeUpFolder.Problem.SLOW))

    @Test fun fileFailed() = assertEquals(
        "Wake-up sound test: the chosen file 'x.mp3' could not be played (deleted or no longer allowed), a phone tone plays instead",
        line(file = true, name = "x.mp3", failed = true))

    @Test fun songFailedNothingPlays() = assertEquals(
        "Wake-up sound test: 'a.mp3' from the folder Songs could not be played, no tone either, a wake-up would only vibrate",
        line(folder = "Songs", name = "a.mp3", failed = true, played = false))

    @Test fun silentVolume() = assertEquals("Wake-up sound test: plays the tone 'Bright'; the alarm volume is 0, so the test is silent",
        line(zero = true))
}
