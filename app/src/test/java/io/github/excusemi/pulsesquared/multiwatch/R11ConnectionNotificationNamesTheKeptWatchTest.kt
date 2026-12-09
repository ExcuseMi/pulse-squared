package io.github.excusemi.pulsesquared.multiwatch

import android.app.Notification
import android.app.NotificationManager
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.services.ConnectionNotification
import io.github.excusemi.pulsesquared.session.LinkKeeper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Review item 11: a visiting watch's drop gives the connection notification back to the kept watch that stays up. */
@RunWith(RobolectricTestRunner::class)
class R11ConnectionNotificationNamesTheKeptWatchTest {
    private lateinit var w: TwoWatches
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() { w = TwoWatches(H1, G1) }

    @After fun tearDown() = w.close()

    private fun shown(nm: NotificationManager): String? =
        nm.activeNotifications.firstOrNull { it.id == ConnectionNotification.ID }?.notification?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()

    @Test fun theVisitorsDropNamesTheKeptWatchAgain() {
        val nm = context.getSystemService(NotificationManager::class.java)
        ConnectionNotification.ensureChannel(context)
        LinkKeeper.markUpForTest(H1.address)
        LinkKeeper.markUpForTest(G1.address)
        // The visit's link-up named the visitor.
        nm.notify(ConnectionNotification.ID, ConnectionNotification.build(context, "Connected to the GMW-B5000"))
        LinkKeeper.onDropped(context, G1.address)
        assertEquals(ConnectionNotification.text(context, null, connected = true), shown(nm))
    }
}
