package io.github.excusemi.pulsesquared.wakeup

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** A folder as the wake-up sound: which of its files a wake-up plays. */
class WakeUpFolderTest {
    private fun audio(name: String) = FolderEntry("content://tree/doc/$name", name, "audio/mpeg")
    private val folder = listOf(audio("c.mp3"), audio("A.mp3"), audio("b.ogg"))

    @Test fun inOrderTakesTheNextByNameAndWraps() {
        assertEquals("A.mp3", FolderPick.choose(folder, FolderOrder.IN_ORDER, null)?.name)
        assertEquals("b.ogg", FolderPick.choose(folder, FolderOrder.IN_ORDER, "A.mp3")?.name)
        assertEquals("c.mp3", FolderPick.choose(folder, FolderOrder.IN_ORDER, "b.ogg")?.name)
        assertEquals("A.mp3", FolderPick.choose(folder, FolderOrder.IN_ORDER, "c.mp3")?.name)
    }

    @Test fun inOrderGoesOnAfterAFileThatWasRemoved() {
        assertEquals("c.mp3", FolderPick.choose(folder, FolderOrder.IN_ORDER, "bb.mp3")?.name)
        assertEquals("A.mp3", FolderPick.choose(folder, FolderOrder.IN_ORDER, "zz.mp3")?.name)
    }

    @Test fun randomNeverRepeatsTheLastOne() {
        val random = Random(7)
        repeat(200) { assertNotEquals("b.ogg", FolderPick.choose(folder, FolderOrder.RANDOM, "b.ogg", random)?.name) }
        val seen = (1..200).mapNotNull { FolderPick.choose(folder, FolderOrder.RANDOM, "b.ogg", random)?.name }.toSet()
        assertEquals(setOf("A.mp3", "c.mp3"), seen)
    }

    @Test fun oneFileIsPlayedEveryTime() {
        val one = listOf(audio("only.mp3"))
        assertEquals("only.mp3", FolderPick.choose(one, FolderOrder.RANDOM, "only.mp3")?.name)
        assertEquals("only.mp3", FolderPick.choose(one, FolderOrder.IN_ORDER, "only.mp3")?.name)
    }

    @Test fun anEmptyFolderGivesNothing() {
        assertNull(FolderPick.choose(emptyList(), FolderOrder.RANDOM, null))
        assertNull(FolderPick.choose(emptyList(), FolderOrder.IN_ORDER, "A.mp3"))
    }

    @Test fun onlyAudioFilesCount() {
        val mixed = listOf(FolderEntry("content://tree/doc/1", "cover.jpg", "image/jpeg"),
            FolderEntry("content://tree/doc/2", "notes.txt", "text/plain"),
            FolderEntry("content://tree/doc/3", "Sub", "vnd.android.document/directory"),
            FolderEntry("content://tree/doc/4", "unknown", null),
            audio("song.mp3"))
        assertEquals(listOf("song.mp3"), FolderPick.audio(mixed).map { it.name })
        assertEquals("song.mp3", FolderPick.choose(mixed, FolderOrder.IN_ORDER, "song.mp3")?.name)
        assertNull(FolderPick.choose(mixed.dropLast(1), FolderOrder.RANDOM, null))
    }

    @Test fun aFolderIsNotPlayedBeforeTheFirstUnlockAndRandomIsTheDefault() {
        val s = WakeUpSettings(sound = "content://tree/primary%3AMusic", soundFolder = "Music")
        assertNull(s.lockedSound)
        assertEquals(FolderOrder.RANDOM, WakeUpSettings().folderOrder)
        assertNull(WakeUpSettings().soundFolder)
    }

    /** One ring as the service does it: pick after the last played, remember it, log the line. */
    private fun ring(entries: List<FolderEntry>?, order: FolderOrder, last: String?, random: Random): Pair<String?, String> =
        when (val r = FolderRing.pick(entries, allowed = true, order, last, random)) {
            is WakeUpFolder.Result.Picked -> r.entry.name to FolderRing.playsLine(r.entry.name, "Alarms", order)
            is WakeUpFolder.Result.Failed -> null to FolderRing.problemLine("Alarms", r.problem)
        }

    @Test fun everyRingAfterTheAwakeCheckPicksFromTheFolderAndLogsIt() {
        val random = Random(3)
        // The first ring, then the rings again of the same alarm after unanswered "Are you awake?" questions.
        var last: String? = null
        repeat(20) {
            val (name, line) = ring(folder, FolderOrder.RANDOM, last, random)
            assertNotNull(name)
            if (last != null) assertNotEquals("a re-ring repeats the last song", last, name)
            assertEquals("Wake-up: the phone plays '$name' from the folder Alarms (random)", line)
            last = name
        }
        // In order: each ring advances.
        val played = generateSequence(ring(folder, FolderOrder.IN_ORDER, null, random).first) { ring(folder, FolderOrder.IN_ORDER, it, random).first }
            .take(4).toList()
        assertEquals(listOf("A.mp3", "b.ogg", "c.mp3", "A.mp3"), played)
        assertEquals("Wake-up: the phone plays 'b.ogg' from the folder Alarms (in order)", ring(folder, FolderOrder.IN_ORDER, "A.mp3", random).second)
    }

    @Test fun aSingleFileRingsAgainAndProblemsAreLoggedOnEveryRing() {
        val one = listOf(audio("only.mp3"))
        assertEquals("only.mp3", ring(one, FolderOrder.RANDOM, "only.mp3", Random(1)).first)
        assertEquals(null to "Wake-up: the folder Alarms holds no audio files, a phone tone plays instead", ring(emptyList(), FolderOrder.RANDOM, "x.mp3", Random(1)))
        assertEquals(WakeUpFolder.Result.Failed(WakeUpFolder.Problem.GONE), FolderRing.pick(null, allowed = true, FolderOrder.RANDOM, null))
        assertEquals(WakeUpFolder.Result.Failed(WakeUpFolder.Problem.NO_PERMISSION), FolderRing.pick(null, allowed = false, FolderOrder.RANDOM, null))
        assertEquals(WakeUpFolder.Result.Failed(WakeUpFolder.Problem.SLOW), FolderRing.pick(null, allowed = true, FolderOrder.RANDOM, null, slow = true))
        assertEquals("Wake-up: the folder Alarms gave no answer within 4 s, a phone tone plays instead", FolderRing.problemLine("Alarms", WakeUpFolder.Problem.SLOW))
        assertEquals("Wake-up: 'b.ogg' from the folder Alarms could not be played (IOException), nor the 2 other files of it, a phone tone plays instead",
            FolderRing.failedLine("b.ogg", "IOException", 2, "Alarms", played = true))
        assertEquals("Wake-up: 'only.mp3' from the folder Alarms could not be played (IOException), no tone either",
            FolderRing.failedLine("only.mp3", "IOException", 0, "Alarms", played = false))
    }
}
