package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every phone ring of the alarm starts the player with a pick of the chosen folder, and every stop stops it. */
class WakeUpRingTest {
    private val alarm = Instant.parse("2026-12-02T07:00:00Z")
    private fun min(n: Long) = alarm + Duration.ofMinutes(n)
    private val sum = WakeUpProof.Sum(20, 22)

    private fun song(name: String) = FolderEntry("content://tree/songs/$name", name, "audio/mpeg")
    private val songs = listOf(song("Alpha.mp3"), song("Bravo.mp3"), song("Charlie.mp3"), song("Delta.mp3"))
    private val tone = "content://settings/system/alarm_alert"

    /** The player without sound: what it was asked to play, and which uris cannot be played. */
    private class FakePlayer(val broken: Set<String> = emptySet(), val toneWorks: Boolean = true) : RingPlayer {
        val calls = mutableListOf<String>()
        var playing: String? = null
        var gentle = false
        var full = false
        override suspend fun start(sounds: List<String>, gentle: Boolean, full: Boolean, fadeMillis: Long): RingPlayer.Started {
            stop()
            this.gentle = gentle
            this.full = full
            val failed = sounds.takeWhile { it in broken }.associateWith { "IOException: Prepare failed" }
            playing = sounds.firstOrNull { it !in broken } ?: "content://settings/system/alarm_alert".takeIf { toneWorks }
            calls += "start ${sounds.joinToString { it.substringAfterLast('/') }}"
            return RingPlayer.Started(playing, failed)
        }
        override fun stop() { if (playing != null) calls += "stop"; playing = null }
    }

    /** The service's part: a new key stops what sounds and starts the new ring with the folder as read now. */
    private inner class Service(val player: FakePlayer, val entries: List<FolderEntry>? = songs, order: FolderOrder = FolderOrder.RANDOM) {
        val lines = mutableListOf<String>()
        val ring = WakeUpRing(player, { lines += it }, Random(5))
        var last: String? = null
        private var key: Any? = null
        private val order = order
        fun render(s: WakeState) {
            val k = WakeUpRing.key(s)
            if (k == key) return
            ring.stop()
            if (s is WakeState.Ringing) {
                val r = runBlocking { ring.start(s, WakeUpRing.Sound("content://tree/songs", false, WakeUpRing.Folder("Songs", order, entries, true, last), 0)) }
                r.folderFile?.let { last = it }
            }
            key = k
        }
    }

    @Test fun afterAStopAndAnUnansweredAwakeCheckTheLoudRingPlaysAFolderSong() {
        val m = WakeUpMachine(snoozes = 2, watchFirst = true, watchConnected = true, awakeCheck = true) { sum }
        val player = FakePlayer()
        val service = Service(player)
        var w = m.fire(Wake(), alarm, alarm).wake.also { service.render(it.state) }
        assertTrue(w.state is WakeState.Buzzing)
        assertEquals(null, player.playing)
        w = m.tick(w, min(5)).wake.also { service.render(it.state) }
        val first = player.playing
        assertTrue("the first loud ring plays a folder song", first in songs.map { it.uri })
        assertTrue(player.full)
        // Turned off by holding the button: the awake check, the player stopped.
        w = m.turnOff(w, min(7)).wake.also { service.render(it.state) }
        assertTrue(w.state is WakeState.AwakeCheck)
        assertEquals(null, player.playing)
        assertEquals("stop", player.calls.last())
        var played = listOf(first)
        repeat(3) {
            val stopped = (w.state as WakeState.AwakeCheck).lastSign
            // "Are you awake?", no answer in 2 min: the watch buzzes again, 5 min later the phone rings loud.
            w = m.tick(w, stopped + WakeUpMachine.QUIET).wake.also { service.render(it.state) }
            assertTrue((w.state as WakeState.AwakeCheck).asked != null)
            assertEquals(null, player.playing)
            val asked = (w.state as WakeState.AwakeCheck).asked!!
            w = m.tick(w, asked + WakeUpMachine.ANSWER).wake.also { service.render(it.state) }
            val buzz = w.state as WakeState.Buzzing
            assertEquals(null, player.playing)
            w = m.tick(w, buzz.since + buzz.phoneAfter).wake.also { service.render(it.state) }
            val loud = w.state as WakeState.Ringing
            assertTrue(loud.loud && loud.awakeUntil != null)
            val now = player.playing
            assertTrue("the ring again plays a folder song, not a phone tone", now in songs.map { it.uri })
            assertNotEquals("a new pick, not the last song again", played.last(), now)
            assertTrue(player.full)
            assertEquals("Wake-up: the phone plays '${now!!.substringAfterLast('/')}' from the folder Songs (random)",
                service.lines.last())
            played = played + now
            w = m.turnOff(w, loud.since + Duration.ofMinutes(1)).wake.also { service.render(it.state) }
            assertEquals(null, player.playing)
        }
        assertEquals(4, service.lines.count { it.startsWith("Wake-up: the phone plays") })
        assertEquals(4, player.calls.count { it.startsWith("start Alpha") || it.startsWith("start Bravo") || it.startsWith("start Charlie") || it.startsWith("start Delta") })
    }

    @Test fun aSnoozeAndStillInBedRingAFolderSongToo() {
        val m = WakeUpMachine(snoozes = 1, watchFirst = true) { sum }
        val player = FakePlayer()
        val service = Service(player, order = FolderOrder.IN_ORDER)
        var w = m.fire(Wake(), alarm, alarm).wake.also { service.render(it.state) }
        assertEquals(songs[0].uri, player.playing)
        w = m.snooze(w, min(1)).wake.also { service.render(it.state) }
        assertEquals(null, player.playing)
        w = m.tick(w, (w.state as WakeState.Snoozed).until).wake.also { service.render(it.state) }
        assertEquals(songs[1].uri, player.playing)
        w = m.proof(w, sum.submit(42), min(12)).wake.also { service.render(it.state) }
        assertEquals(null, player.playing)
        w = m.tick(w, min(17)).wake.also { service.render(it.state) }
        assertTrue((w.state as WakeState.Ringing).stillInBed)
        assertEquals(songs[2].uri, player.playing)
        assertTrue(player.gentle)
        assertEquals("Wake-up: the phone plays 'Charlie.mp3' from the folder Songs (in order)", service.lines.last())
    }

    @Test fun aSongThatCannotPlayGivesWayToAnotherOfTheFolder() {
        val player = FakePlayer(broken = setOf(songs[0].uri))
        val service = Service(player, order = FolderOrder.IN_ORDER)
        service.render(WakeState.Ringing(alarm, alarm, sum, 0, loud = true))
        assertEquals(songs[1].uri, player.playing)
        assertEquals("start Alpha.mp3, Bravo.mp3, Charlie.mp3, Delta.mp3", player.calls.last())
        assertEquals("Wake-up: 'Alpha.mp3' from the folder Songs could not be played (IOException: Prepare failed), the phone plays 'Bravo.mp3' from it instead",
            service.lines.single())
        assertEquals("Bravo.mp3", service.last)
    }

    @Test fun noSongThatPlaysFallsBackToAToneAndSaysWhy() {
        val player = FakePlayer(broken = songs.map { it.uri }.toSet())
        val service = Service(player, order = FolderOrder.IN_ORDER)
        service.render(WakeState.Ringing(alarm, alarm, sum, 0))
        assertEquals(tone, player.playing)
        assertEquals("Wake-up: 'Alpha.mp3' from the folder Songs could not be played (IOException: Prepare failed), nor the 3 other files of it, a phone tone plays instead",
            service.lines.single())
        val gone = Service(FakePlayer(toneWorks = false), entries = null)
        gone.render(WakeState.Ringing(alarm, alarm, sum, 0))
        assertEquals(listOf("Wake-up: the folder Songs cannot be read (moved or deleted), a phone tone plays instead", "Wake-up: no tone could play, vibration only"),
            gone.lines)
    }

    @Test fun theFolderTriesStartAtThePickAndWrap() {
        assertEquals(listOf("Charlie.mp3", "Delta.mp3", "Alpha.mp3", "Bravo.mp3"), FolderRing.tries(songs.reversed(), songs[2]).map { it.name })
        assertEquals(listOf("Delta.mp3", "Alpha.mp3", "Bravo.mp3", "Charlie.mp3"), FolderRing.tries(songs, songs[3]).map { it.name })
    }

    @Test fun aChosenToneThatFailsIsLoggedOnEveryRing() {
        val player = FakePlayer(broken = setOf("content://media/tone/7"))
        val lines = mutableListOf<String>()
        val ring = WakeUpRing(player, { lines += it })
        repeat(2) { runBlocking { ring.start(WakeState.Ringing(alarm, min(it.toLong()), sum, 0), WakeUpRing.Sound("content://media/tone/7", false, null, 60)) } }
        assertEquals(List(2) { "Wake-up: the chosen sound tone could not be played (IOException: Prepare failed), a phone tone plays instead" }, lines)
        assertFalse(lines.any { it.contains("no tone") })
    }
}
