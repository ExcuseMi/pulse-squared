package io.github.excusemi.pulsesquared.utils

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Field 0.1.520: the settings file was written whole 120 times an idle hour, in bursts of 15 to 25 around each health
 * read. Changes that wait in the queue go into one write, and the count of today's syncs waits a second for the next.
 */
@RunWith(RobolectricTestRunner::class)
class LocalDataStorageBundleTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun mark() = runBlocking { LocalDataStorage.putAndWait(context, "bundle.mark", "${System.nanoTime()}") }

    @Test fun whatAHealthReadNotesAboutItselfIsOneWriteWithTheNextOne() {
        mark()
        val sizes = java.util.concurrent.CopyOnWriteArrayList<Int>()
        LocalDataStorage.wrote = { sizes += it }
        try {
            for (i in 1..10) {
                LocalDataStorage.put(context, "SyncsToday", "read $i ${System.nanoTime()}")
                LocalDataStorage.put(context, "SyncsToday_gshock-aabbccddeeff", "$i ${System.nanoTime()}")
            }
            // A change that may not wait takes all of them along, in order.
            mark()
        } finally {
            LocalDataStorage.wrote = null
        }
        // Each was a write of its own before. (Another part of the app may write meanwhile: a few writes, never 21.)
        assertTrue("21 changes in a few writes of the file: $sizes", sizes.sum() >= 21 && sizes.size <= 4)
        LocalDataStorage.put(context, "SyncsToday", "read 10")
        LocalDataStorage.put(context, "SyncsToday_gshock-aabbccddeeff", "10")
        mark()
        LocalDataStorage.forgetCopy()
        assertEquals("read 10", LocalDataStorage.get(context, "SyncsToday"))
        assertEquals("10", LocalDataStorage.get(context, "SyncsToday_gshock-aabbccddeeff"))
    }

    @Test fun aNoteAloneIsWrittenWithinItsSecond() = runBlocking {
        mark()
        val value = "${System.nanoTime()}"
        LocalDataStorage.put(context, "SyncsToday", value)
        val until = System.currentTimeMillis() + 5 * LocalDataStorage.LINGER_MS
        while (LocalDataStorage.onDisk(context, "SyncsToday") != value && System.currentTimeMillis() < until) delay(20)
        assertEquals("written by itself when no other write came", value, LocalDataStorage.onDisk(context, "SyncsToday"))
    }

    /** What must survive a killed process does not wait: it is on the disk as fast as before. */
    @Test fun everyOtherChangeIsWrittenAtOnce() = runBlocking {
        mark()
        val note = "${System.nanoTime()}"
        val state = "${System.nanoTime()}"
        // Behind a note that waits: it does not wait with it, and takes the note along.
        LocalDataStorage.put(context, "SyncsToday", note)
        val written = LocalDataStorage.putQueued(context, "wake_watch.state@gshock-aabbccddeeff", state)
        kotlinx.coroutines.withTimeout(LocalDataStorage.LINGER_MS / 2) { written.await() }
        assertEquals(state, LocalDataStorage.onDisk(context, "wake_watch.state@gshock-aabbccddeeff"))
        assertEquals(note, LocalDataStorage.onDisk(context, "SyncsToday"))
    }

    @Test fun onlyTheSyncCountMayWait() {
        for (key in listOf("SyncsToday", "SyncsToday_gshock-aabbccddeeff")) assertTrue(key, LocalDataStorage.bundled(key))
        for (key in listOf("wake_watch.state@gshock-aabbccddeeff", "quiet_night", "sleep.keep", "while.state", "trig.fired", "watch_notifications.sent", "content.sent",
            "auto_face.state", "health_bg_interval_min", "health.last_read.recovered", "plugin.health_connect.cursor", "awake.last_active", "settings.queue", "DeviceAddresses", "",
            "health_bg_last_line", "health_bg_last_ok_ms", "health.last_read.at@gshock-aabbccddeeff", "app.lastSync", "last_seen@gshock-aabbccddeeff", "home.snapshot.gshock-aabbccddeeff"))
            assertFalse(key, LocalDataStorage.bundled(key))
    }
}
