package io.github.excusemi.pulsesquared.session

import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.core.app.NotificationCompat
import io.github.excusemi.pulsesquared.services.ConnectionNotification
import io.github.excusemi.pulsesquared.services.LinkForegroundService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The connection notification: off by default, so a watch with companion presence is held by the bound companion
 * service without any foreground service; on, or without presence, the foreground service with a silent, minimal
 * notification on a channel of the lowest importance.
 */
@RunWith(RobolectricTestRunner::class)
class LinkHolderTest {
    private val app = RuntimeEnvironment.getApplication()
    private val nm = app.getSystemService(NotificationManager::class.java)
    private val watch = "AA:BB:CC:DD:EE:FF"

    @Before fun setUp() {
        // A connected watch: Bluetooth connect is allowed (the fallback service needs it from Android 14).
        shadowOf(app).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT)
        LinkHolders.resetForTest()
        LinkKeeper.resetForTest()
        KeepConnected.resetForTest()
        ConnectionNotificationSetting.resetForTest(on = false)
    }

    @After fun tearDown() = LinkForegroundService.stop()

    private fun service() = Robolectric.buildService(LinkForegroundService::class.java).create().get()

    @Test fun theChannelIsOfTheLowestImportance() {
        ConnectionNotification.ensureChannel(app)
        assertEquals(NotificationManager.IMPORTANCE_MIN, nm.getNotificationChannel(ConnectionNotification.CHANNEL_ID).importance)
    }

    @Test fun theNotificationIsOneSilentLineThatOnlyOpensTheApp() {
        val n = ConnectionNotification.build(app, ConnectionNotification.text(app, "GBX-H5600", connected = true))
        assertEquals("GBX-H5600 connected", n.extras.getCharSequence(NotificationCompat.EXTRA_TITLE).toString())
        assertNull(n.extras.getCharSequence(NotificationCompat.EXTRA_TEXT))
        assertTrue("no actions", n.actions.isNullOrEmpty())
        assertEquals(ConnectionNotification.CHANNEL_ID, n.channelId)
        assertEquals("Waiting for the watch", ConnectionNotification.text(app, null, connected = false))
    }

    @Test fun offWithPresenceStartsNoForegroundService() {
        val s = service()
        assertFalse(LinkKeeper.onCompanionPresent(s, watch))
        assertNull("no foreground notification", shadowOf(s).lastForegroundNotification)
        // A watch with presence that connects gets no fallback service either.
        LinkHolders.record(watch, CompanionPresence.Available)
        LinkKeeper.onConnected(app, watch)
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test fun onWithPresenceStartsTheForegroundServiceOnTheQuietChannel() {
        ConnectionNotificationSetting.resetForTest(on = true)
        val s = service()
        assertTrue(LinkKeeper.onCompanionPresent(s, watch))
        assertEquals(ConnectionNotification.CHANNEL_ID, shadowOf(s).lastForegroundNotification!!.channelId)
    }

    @Test fun turningItOnAndOffWhileBoundStartsAndEndsTheForegroundState() {
        val s = service()
        LinkKeeper.onSettingChanged(s, on = true)
        assertNotNull(shadowOf(s).lastForegroundNotification)
        LinkKeeper.onSettingChanged(s, on = false)
        assertTrue(shadowOf(s).isForegroundStopped)
    }

    @Test fun offWithoutPresenceFallsBackToTheForegroundService() {
        LinkHolders.record(watch, CompanionPresence.Unavailable(CompanionPresence.Why.OLD_ANDROID))
        LinkKeeper.onConnected(app, watch)
        assertEquals(LinkForegroundService::class.java.name, shadowOf(app).nextStartedService?.component?.className)
        assertEquals(LinkHolder.FOREGROUND_SERVICE, LinkKeeper.holderOf(watch))
    }

    @Test fun aDropEndsTheFallbackUnlessTheWatchIsKeptConnected() {
        LinkHolders.record(watch, CompanionPresence.Unavailable(CompanionPresence.Why.NOT_ASSOCIATED))
        LinkKeeper.onConnected(app, watch)
        LinkKeeper.onDropped(app, watch)
        assertFalse(LinkForegroundService.running)

        KeepConnected.resetForTest(watch)
        LinkKeeper.onConnected(app, watch)
        LinkKeeper.onDropped(app, watch)
        assertTrue("a kept watch is waited for", LinkForegroundService.running)
    }

    @Test fun anUnknownWatchHasNoPresenceAndTheSettingSaysWhy() {
        assertEquals(CompanionPresence.Unavailable(CompanionPresence.Why.NOT_ASSOCIATED), LinkHolders.presenceOf(watch, Build.VERSION_CODES.S))
        assertEquals(CompanionPresence.Unavailable(CompanionPresence.Why.OLD_ANDROID), LinkHolders.presenceOf(watch, Build.VERSION_CODES.R))
        fun reason(on: Boolean, p: List<CompanionPresence>, sdk: Int) = app.getString(LinkHolders.settingReason(on, p, sdk))
        assertTrue(reason(false, emptyList(), Build.VERSION_CODES.R).contains("this Android version"))
        assertTrue(reason(false, listOf(CompanionPresence.Unavailable(CompanionPresence.Why.NOT_ASSOCIATED)), 35).contains("Pair it again"))
        assertTrue(reason(false, listOf(CompanionPresence.Available), 35).contains("Turn it on"))
        assertTrue(reason(true, listOf(CompanionPresence.Available), 35).contains("while the watch is connected"))
        val dutch = app.createConfigurationContext(android.content.res.Configuration(app.resources.configuration).apply { setLocale(java.util.Locale("nl")) })
        assertTrue(dutch.getString(LinkHolders.settingReason(false, listOf(CompanionPresence.Available), 35)).contains("Zet ze aan"))
        assertTrue("without presence it is shown even when off", LinkHolders.shownWhileConnected(false, listOf(CompanionPresence.Unavailable(CompanionPresence.Why.NOT_ASSOCIATED)), 35))
        assertFalse(LinkHolders.shownWhileConnected(false, listOf(CompanionPresence.Available), 35))
    }

    @Test fun offIsTheDefault() {
        // The stored value outlives a test in the same JVM: start from nothing stored, as a fresh install does.
        io.github.excusemi.pulsesquared.utils.LocalDataStorage.delete(app, "connection_notification")
        ConnectionNotificationSetting.load(app)
        assertFalse(ConnectionNotificationSetting.on.value)
    }

    @Test fun durationsReadShort() {
        assertEquals("5m", LinkKeeper.duration(5 * 60_000L))
        assertEquals("3h 12m", LinkKeeper.duration((3 * 60 + 12) * 60_000L))
    }

    private fun assertNotEquals(a: Any, b: Any) = org.junit.Assert.assertNotEquals(a, b)
}
