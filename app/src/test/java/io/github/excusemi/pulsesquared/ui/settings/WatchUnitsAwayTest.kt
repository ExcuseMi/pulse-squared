package io.github.excusemi.pulsesquared.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Units switched to miles while the watch is in another room: the watch gets miles at its next connection. */
@RunWith(RobolectricTestRunner::class)
class WatchUnitsAwayTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var connected = false
    private val sent = mutableListOf<Boolean>()
    private val liveBefore = WatchUnits.live
    private val sendBefore = WatchUnits.send

    private fun install() {
        WatchUnits.live = { connected }
        WatchUnits.send = { _, miles -> sent += miles }
    }

    @After fun reset() = runBlocking {
        connected = true
        WatchUnits.followNow(context)
        WatchUnits.live = liveBefore
        WatchUnits.send = sendBefore
    }

    @Test fun aChangeWhileAwayFollowsAtTheNextConnection() = runBlocking {
        install()
        WatchUnits.writeOrKeep(context, true)
        assertEquals(emptyList<Boolean>(), sent)
        assertEquals(true, WatchUnits.waiting)
        // Still away: nothing.
        WatchUnits.followNow(context)
        assertEquals(emptyList<Boolean>(), sent)
        connected = true
        WatchUnits.followNow(context)
        assertEquals(listOf(true), sent)
        assertNull(WatchUnits.waiting)
        // Once only: the next connection writes nothing (a unit changed on the watch meanwhile stays).
        WatchUnits.followNow(context)
        assertEquals(listOf(true), sent)
    }

    @Test fun aChangeWithTheWatchThereGoesAtOnceAndLeavesNothingWaiting() = runBlocking {
        install()
        connected = true
        WatchUnits.writeOrKeep(context, false)
        assertEquals(listOf(false), sent)
        assertNull(WatchUnits.waiting)
    }
}
