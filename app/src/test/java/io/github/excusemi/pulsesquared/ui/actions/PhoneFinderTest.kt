package io.github.excusemi.pulsesquared.ui.actions

import android.content.Context
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlinx.coroutines.launch
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource

/** Find phone: a second trigger while the phone rings starts no second player; Stop ends it and gives the volume back. */
@RunWith(RobolectricTestRunner::class)
class PhoneFinderTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val sound = Uri.parse("content://media/internal/audio/media/7")
    private val players = mutableListOf<MediaPlayer>()

    @Before fun setUp() {
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(context, sound), ShadowMediaPlayer.MediaInfo(60_000, 0))
        PhoneFinder.alarmUri = { sound }
        PhoneFinder.newPlayer = { MediaPlayer().also { players += it } }
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 2, 0)
    }

    @After fun tearDown() {
        PhoneFinder.stop(context)
    }

    @Test fun aSecondRingKeepsTheFirstPlayerAndStopRestoresTheVolume() {
        assertTrue(PhoneFinder.ring(context).isSuccess)
        assertTrue(PhoneFinder.ringing.value)
        assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), audio.getStreamVolume(AudioManager.STREAM_ALARM))
        // The watch button again, or a routine: the same ring goes on.
        assertTrue(PhoneFinder.ring(context).isSuccess)
        assertEquals(1, players.size)
        assertTrue(players.single().isPlaying)

        PhoneFinder.stop(context)
        assertFalse(PhoneFinder.ringing.value)
        assertFalse(PhoneFinder.hasPlayer)
        // The volume the phone had before the first ring, not the maximum the second one would have found.
        assertEquals(2, audio.getStreamVolume(AudioManager.STREAM_ALARM))
    }

    /** Every end of a ring is kept (the Find phone screen leaves on it): Stop, and a failed start; a joined ring keeps its id. */
    @Test fun theEndOfARingIsKept() {
        val ids = mutableListOf<Long>()
        PhoneFinder.ring(context) { ids += it }
        PhoneFinder.ring(context) { ids += it }
        assertEquals("the second call joins the first ring", ids[0], ids[1])
        assertTrue(PhoneFinder.endedRing.value < ids[0])
        PhoneFinder.stop(context)
        assertEquals(ids[0], PhoneFinder.endedRing.value)
        PhoneFinder.newPlayer = { object : MediaPlayer() { override fun prepare() { throw java.io.IOException("no sound") } } }
        assertTrue(PhoneFinder.ring(context) { ids += it }.isFailure)
        assertEquals(ids[0] + 1, ids[2])
        assertEquals(ids[2], PhoneFinder.endedRing.value)
    }

    /**
     * The real ring of the watch's find phone button fails at once (no sound): the Find phone screen still leaves, and
     * no waiter is left for a later ring.
     */
    @Test fun aRingThatFailsAtOnceLeavesTheScreen() = kotlinx.coroutines.runBlocking {
        val m = io.github.excusemi.pulsesquared.session.SessionManager(io.mockk.mockk<io.github.excusemi.pulsesquared.data.repository.GShockRepository>(relaxed = true))
        val s = m.onConnecting(io.mockk.mockk<android.bluetooth.BluetoothDevice> { io.mockk.every { address } returns "AA:BB" })
        s.setReady(button = io.github.excusemi.pulsesquared.session.ConnectionButton.FIND)
        fun shown(): io.github.excusemi.pulsesquared.AppScreen = m.sessionState.value.let {
            io.github.excusemi.pulsesquared.mainOrScreen(io.github.excusemi.pulsesquared.AppScreenState.navigationFor(it).screen, it.button)
        }
        assertEquals(io.github.excusemi.pulsesquared.AppScreen.FIND_PHONE, shown())
        PhoneFinder.alarmUri = { null }
        // As the action runner does: the ring hands its id (and fails at once), then the waiter looks.
        var ring = -1L
        assertTrue(PhoneFinder.ring(context) { ring = it }.isFailure)
        val job = launch { leaveFindPhoneWhenRingEnds(s, ring) }
        kotlinx.coroutines.withTimeout(5_000) { job.join() }
        assertEquals(io.github.excusemi.pulsesquared.AppScreen.MAIN_NAVIGATION, shown())
    }

    @Test fun afterAStopANewRingStartsAgain() {
        PhoneFinder.ring(context)
        PhoneFinder.stop(context)
        PhoneFinder.ring(context)
        assertEquals(2, players.size)
        assertTrue(PhoneFinder.ringing.value)
    }

    /** The sound does not load (prepare throws): the volume is back, the focus let go, the player released. */
    @Test fun aRingThatFailsToStartUndoesEverything() {
        var released = false
        PhoneFinder.newPlayer = {
            object : MediaPlayer() {
                override fun prepare() { throw java.io.IOException("no sound") }
                override fun release() { released = true; super.release() }
            }
        }
        assertTrue(PhoneFinder.ring(context).isFailure)
        assertFalse(PhoneFinder.ringing.value)
        assertEquals(2, audio.getStreamVolume(AudioManager.STREAM_ALARM))
        assertTrue(released)
        assertNotNull(org.robolectric.Shadows.shadowOf(audio).lastAbandonedAudioFocusRequest)
        assertFalse(PhoneFinder.hasPlayer)
    }

    /** Killed while ringing at full volume: the next start puts the volume it found back, once. */
    @Test fun theNextStartRestoresTheVolumeOfACutRing() {
        PhoneFinder.ring(context)
        val kept = context.getSharedPreferences("phone_finder", Context.MODE_PRIVATE)
        assertEquals(2, kept.getInt("alarm_volume_before", -1))
        PhoneFinder.stop(context)
        assertFalse("a ring that ended keeps nothing", kept.contains("alarm_volume_before"))
        // As a ring cut by the process ending leaves it.
        kept.edit().putInt("alarm_volume_before", 3).commit()
        audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        PhoneFinder.restoreIfCut(context)
        assertEquals(3, audio.getStreamVolume(AudioManager.STREAM_ALARM))
        assertFalse(kept.contains("alarm_volume_before"))
    }

    /** The watch's ring, then a routine's (no link): the ring still stops when the watch's link closes. */
    @Test fun aSecondTriggerWithoutALinkKeepsTheFirstRingsHook() {
        val hook = io.mockk.mockk<AutoCloseable>(relaxed = true)
        val session = io.mockk.mockk<io.github.excusemi.pulsesquared.session.Session>(relaxed = true)
        io.mockk.every { session.registerCloseHook(any()) } returns hook
        PhoneFinder.ring(context, session)
        PhoneFinder.ring(context, null)
        assertTrue(PhoneFinder.hasSessionHook)
        io.mockk.verify(exactly = 0) { hook.close() }
    }
}
