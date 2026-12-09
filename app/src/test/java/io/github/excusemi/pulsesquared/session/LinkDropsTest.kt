package io.github.excusemi.pulsesquared.session

import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.services.ConnectionProblems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Repeated drops while the connection notification is off: below 3 in 24 h nothing, at 3 one question, not again
 * for 7 days after Not now; drops with the notification on or the watch away do not count; Keep connected turns the
 * notification on, so the foreground service holds the link.
 */
@RunWith(RobolectricTestRunner::class)
class LinkDropsTest {
    private class Mem : LinkDropStore {
        override var drops: List<Long> = emptyList()
        override var lastAskedMs = 0L
        override var declinedMs = 0L
    }

    private var now = 1_000_000_000L
    private val store = Mem()
    private val d = LinkDrops(store) { now }
    private val hour = 60 * 60_000L

    private fun drop(on: Boolean = false, near: Boolean = true): Boolean { now += hour; return d.onDrop(on, near) }

    @Test fun belowTheThresholdNothingAtItOneQuestion() {
        assertFalse(drop()); assertFalse(drop()); assertFalse(d.problem(false))
        assertTrue(drop())
        assertTrue(d.problem(false))
        assertFalse("asked once", drop())
    }

    @Test fun dropsAWeekApartOrWhileOnOrAwayDoNotCount() {
        drop(); now += 25 * hour; drop()
        assertFalse(drop(on = true)); assertFalse(drop(near = false))
        assertFalse(d.problem(false))
        assertEquals(1, d.recent().size)
    }

    @Test fun notNowIsQuietForAWeek() {
        drop(); drop(); assertTrue(drop())
        d.notNow()
        assertFalse(d.problem(false))
        now += 8 * 24 * hour
        assertFalse(drop()); assertFalse(drop())
        assertTrue("asked again after a week", drop())
    }

    @Test fun keepConnectedTurnsTheNotificationOnAndTheForegroundServiceHolds() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        ConnectionNotificationSetting.resetForTest(on = false)
        LinkDrops.showBanner(3)
        ConnectionProblems.keepConnected(context)
        assertTrue(ConnectionNotificationSetting.on.value)
        assertEquals(LinkHolder.FOREGROUND_SERVICE, LinkHolders.holder(ConnectionNotificationSetting.on.value, CompanionPresence.Available))
        assertNull("the banner goes", LinkDrops.banner.value)
        // The stored setting is shared by the tests of this run: back to the default.
        ConnectionNotificationSetting.set(context, false)
    }
}
