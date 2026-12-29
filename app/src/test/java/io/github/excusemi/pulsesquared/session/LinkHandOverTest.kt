package io.github.excusemi.pulsesquared.session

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
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/**
 * After a process restart the link can come up before presence is known: the fallback foreground service holds it. Once
 * the companion service reports the watch present it holds the link, and the fallback ends; never sooner.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class LinkHandOverTest {
    private val app = RuntimeEnvironment.getApplication()
    private val a = "AA:BB:CC:DD:EE:01"
    private val b = "AA:BB:CC:DD:EE:02"
    private val opened = mutableListOf<ServiceController<LinkForegroundService>>()

    /** The bound companion service; only a service to run on. */
    private val companion by lazy { Robolectric.buildService(LinkForegroundService::class.java).get() }

    @Before fun setUp() {
        shadowOf(app).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT)
        LinkHolders.resetForTest()
        LinkKeeper.resetForTest()
        KeepConnected.resetForTest(a)
        ConnectionNotificationSetting.resetForTest(on = false)
    }

    @After fun tearDown() {
        opened.forEach { it.destroy() }
        LinkForegroundService.stop()
        LinkKeeper.resetForTest()
        KeepConnected.resetForTest()
        ConnectionNotificationSetting.resetForTest(on = false)
    }

    /** Android delivers the start asked for. */
    private fun deliverStart(): LinkForegroundService {
        val intent = shadowOf(app).nextStartedService
        assertEquals(LinkForegroundService::class.java.name, intent?.component?.className)
        return Robolectric.buildService(LinkForegroundService::class.java, intent).also { opened += it }.create().startCommand(0, 1).get()
    }

    private fun appears(address: String) {
        LinkKeeper.companionBound = true
        LinkHolders.record(address, CompanionPresence.Available)
        LinkKeeper.onCompanionPresent(companion, address)
    }

    @Test fun afterARestartTheFallbackEndsOnceTheCompanionServiceReportsTheWatch() {
        LinkKeeper.onConnected(app, a)
        val fallback = deliverStart()
        assertTrue(LinkForegroundService.running)
        // The watch hangs up after its transfer: a kept watch is waited for.
        LinkKeeper.onDropped(app, a)
        assertFalse(shadowOf(fallback).isStoppedBySelf)
        appears(a)
        assertTrue("the companion service holds it now", shadowOf(fallback).isStoppedBySelf)
        assertFalse(LinkForegroundService.running)
        LinkKeeper.onConnected(app, a)
        assertNull("not started again", shadowOf(app).nextStartedService)
    }

    @Test fun itEndsAlsoWhileTheLinkIsUp() {
        LinkKeeper.onConnected(app, a)
        val fallback = deliverStart()
        appears(a.lowercase())
        assertTrue(shadowOf(fallback).isStoppedBySelf)
    }

    @Test fun presenceKnownFromTheAssociationsAloneIsNoHolder() {
        LinkKeeper.onConnected(app, a)
        val fallback = deliverStart()
        // The association sync ran; the companion service said nothing yet.
        LinkHolders.record(a, CompanionPresence.Available)
        LinkKeeper.onDropped(app, a)
        LinkKeeper.onConnected(app, a)
        assertFalse(shadowOf(fallback).isStoppedBySelf)
        assertTrue(LinkForegroundService.running)
    }

    @Test fun aStartNotYetInTheForegroundIsEndedOnlyAfterIt() {
        LinkKeeper.onConnected(app, a)
        appears(a)
        assertNull("no stop before startForeground: Android would end the app", shadowOf(app).nextStoppedService)
        val fallback = deliverStart()
        assertNotNull("startForeground first", shadowOf(fallback).lastForegroundNotification)
        assertTrue(shadowOf(fallback).isStoppedBySelf)
    }

    @Test fun aStopIsForgottenByANewStart() {
        LinkKeeper.onConnected(app, a)
        appears(a)
        shadowOf(app).nextStartedService
        LinkForegroundService.start(app, "x")
        val fallback = deliverStart()
        assertFalse(shadowOf(fallback).isStoppedBySelf)
        assertTrue(LinkForegroundService.running)
    }

    @Test fun withTheNotificationOnItStaysUntilItIsTurnedOff() {
        ConnectionNotificationSetting.resetForTest(on = true)
        LinkKeeper.onConnected(app, a)
        val fallback = deliverStart()
        appears(a)
        assertFalse(shadowOf(fallback).isStoppedBySelf)
        assertTrue(LinkForegroundService.running)
        ConnectionNotificationSetting.resetForTest(on = false)
        LinkKeeper.onSettingChanged(companion, on = false)
        assertTrue(shadowOf(fallback).isStoppedBySelf)
    }

    @Test fun turnedOffBeforeTheCompanionServiceReportedTheWatchItStays() {
        ConnectionNotificationSetting.resetForTest(on = true)
        LinkKeeper.onConnected(app, a)
        val fallback = deliverStart()
        ConnectionNotificationSetting.resetForTest(on = false)
        LinkKeeper.onSettingChanged(companion, on = false)
        assertFalse(shadowOf(fallback).isStoppedBySelf)
    }

    @Test fun anotherWatchWithoutPresenceKeepsIt() {
        LinkKeeper.onConnected(app, a)
        val fallback = deliverStart()
        LinkKeeper.onConnected(app, b)
        appears(a)
        assertFalse("B is held by it alone", shadowOf(fallback).isStoppedBySelf)
        // B, not a kept watch, goes with the companion service not bound: A is up, so it stays until A is reported again.
        LinkKeeper.companionBound = false
        LinkKeeper.onDropped(app, b)
        assertFalse(shadowOf(fallback).isStoppedBySelf)
        appears(a)
        assertTrue(shadowOf(fallback).isStoppedBySelf)
    }

    @Test fun bothWatchesReportedEndIt() {
        LinkKeeper.onConnected(app, a)
        val fallback = deliverStart()
        LinkKeeper.onConnected(app, b)
        appears(b)
        assertFalse(shadowOf(fallback).isStoppedBySelf)
        appears(a)
        assertTrue(shadowOf(fallback).isStoppedBySelf)
    }

    @Test fun theOtherWatchsDropEndsItWhileTheCompanionServiceHoldsTheKeptOne() {
        LinkKeeper.onConnected(app, a)
        val fallback = deliverStart()
        LinkKeeper.onConnected(app, b)
        appears(a)
        LinkKeeper.onDropped(app, b)
        assertTrue(shadowOf(fallback).isStoppedBySelf)
    }

    @Test fun withTheNotificationOnTheOtherWatchsDropLeavesIt() {
        ConnectionNotificationSetting.resetForTest(on = true)
        LinkKeeper.onConnected(app, a)
        val fallback = deliverStart()
        LinkKeeper.onConnected(app, b)
        appears(a)
        LinkKeeper.onDropped(app, b)
        assertFalse(shadowOf(fallback).isStoppedBySelf)
    }

    @Test fun aKeptWatchRemovedWhileItsLinkIsDownEndsIt() {
        LinkKeeper.onConnected(app, a)
        val fallback = deliverStart()
        LinkKeeper.onDropped(app, a)
        KeepConnected.resetForTest()
        LinkKeeper.onRemoved(a.lowercase())
        assertTrue(shadowOf(fallback).isStoppedBySelf)
    }

    @Test fun aWatchRemovedLeavesItForAnotherThatNeedsIt() {
        KeepConnected.resetForTest(a, b)
        LinkKeeper.onConnected(app, a)
        val fallback = deliverStart()
        LinkKeeper.onConnected(app, b)
        LinkKeeper.onDropped(app, a)
        KeepConnected.resetForTest(b)
        LinkKeeper.onRemoved(a)
        assertFalse("B is up", shadowOf(fallback).isStoppedBySelf)
        LinkKeeper.onDropped(app, b)
        LinkKeeper.onRemoved(a)
        assertFalse("B is waited for", shadowOf(fallback).isStoppedBySelf)
    }

    /** The real companion service, attached but not created (Hilt); its plugins are a stand-in. */
    private fun realCompanion() = Robolectric.buildService(io.github.excusemi.pulsesquared.pairing.GShockCompanionDeviceService::class.java).get()
        .apply { pluginHub = io.mockk.mockk(relaxed = true) }

    private fun nameWatches() = kotlinx.coroutines.runBlocking { listOf(a, b).forEach { io.github.excusemi.pulsesquared.utils.LocalDataStorage.setDeviceName(app, it, "CASIO GBX-H5600") } }

    @Suppress("DEPRECATION")
    @Test fun aScanThatSawTheWatchFirstDoesNotKeepTheFallback() {
        nameWatches()
        io.github.excusemi.pulsesquared.pairing.CompanionDeviceEventGate.resetForTest()
        LinkKeeper.onConnected(app, a)
        val fallback = deliverStart()
        assertTrue(io.github.excusemi.pulsesquared.pairing.CompanionDeviceEventGate.recordBleEvent(a, "DeviceAppeared"))
        LinkKeeper.companionBound = true
        realCompanion().onDeviceAppeared(a)
        assertEquals(CompanionPresence.Available, LinkHolders.presenceOf(a))
        assertTrue(shadowOf(fallback).isStoppedBySelf)
        io.github.excusemi.pulsesquared.pairing.CompanionDeviceEventGate.resetForTest()
    }

    @Test fun theCompanionServicesEndLeavesALinkedWatchToTheFallback() {
        LinkHolders.record(b, CompanionPresence.Available)
        LinkKeeper.onConnected(app, b)
        assertNull("the companion service holds it", shadowOf(app).nextStartedService)
        LinkKeeper.companionBound = true
        realCompanion().onDestroy()
        assertFalse(LinkKeeper.companionBound)
        val fallback = deliverStart()
        assertTrue(LinkForegroundService.running)
        // The other watch is back: B is still held by the fallback alone, until it is reported itself.
        appears(a)
        assertFalse(shadowOf(fallback).isStoppedBySelf)
        appears(b)
        assertTrue(shadowOf(fallback).isStoppedBySelf)
    }

    @Test fun theCompanionServicesEndWithoutALinkStartsNothing() {
        LinkHolders.record(a, CompanionPresence.Available)
        LinkKeeper.onConnected(app, a)
        LinkKeeper.onDropped(app, a)
        LinkKeeper.onCompanionGone(app)
        assertNull(shadowOf(app).nextStartedService)
    }

    /** Android refuses a foreground service start from the background. */
    private val refusing = object : android.content.ContextWrapper(app) {
        override fun startForegroundService(service: android.content.Intent?): android.content.ComponentName? = throw IllegalStateException("not allowed")
    }

    @Test fun aRefusedStartAtTheCompanionServicesEndDoesNotCrash() {
        LinkHolders.record(a, CompanionPresence.Available)
        LinkKeeper.onConnected(app, a)
        LinkKeeper.onCompanionGone(refusing)
        assertFalse(LinkForegroundService.running)
    }

    @Test fun aRefusedSecondStartLeavesTheRunningOneStoppable() {
        LinkKeeper.onConnected(app, a)
        val fallback = deliverStart()
        LinkKeeper.onConnected(refusing, a)
        assertTrue("it still runs", LinkForegroundService.running)
        appears(a)
        assertTrue(shadowOf(fallback).isStoppedBySelf)
    }

    /** Android 8 to 11: no companion service ever reports, a kept watch's service stays through drops and links. */
    @Test @Config(sdk = [30]) fun onOldAndroidItStays() {
        LinkKeeper.onConnected(app, a)
        val fallback = deliverStart()
        LinkKeeper.onDropped(app, a)
        LinkKeeper.onConnected(app, a)
        assertFalse(shadowOf(fallback).isStoppedBySelf)
        assertTrue(LinkForegroundService.running)
    }
}
