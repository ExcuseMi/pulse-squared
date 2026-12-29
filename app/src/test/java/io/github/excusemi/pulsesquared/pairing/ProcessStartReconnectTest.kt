package io.github.excusemi.pulsesquared.pairing

import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.BLUETOOTH_SCAN
import android.app.AlarmManager
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.companion.CompanionDeviceManager
import android.content.Context
import android.location.LocationManager
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.multiwatch.harness.FakeClock
import io.github.excusemi.pulsesquared.session.CompanionPresence
import io.github.excusemi.pulsesquared.session.ConnectionNotificationSetting
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.LinkHolders
import io.github.excusemi.pulsesquared.session.LinkKeeper
import io.github.excusemi.pulsesquared.session.LinkOutages
import io.github.excusemi.pulsesquared.session.Outage
import io.github.excusemi.pulsesquared.session.WatchPaired
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.IGShockAPI
import org.avmedia.gshockapi.ProgressEvents
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Emulator round of 0.1.514: after a reboot the app was not opened and its process ended. The new process made no try and
 * registered no scan: the watch stayed away until the app was opened. A process start alone now sets both up.
 * Made-up watches; none answers a dial.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class ProcessStartReconnectTest {
    private val a = "AA:BB:CC:DD:EE:51"
    private val b = "AA:BB:CC:DD:EE:52"
    private val gbx = "CASIO GBX-H5600"
    private val min = 60_000L
    private val clock = FakeClock()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val app get() = shadowOf(context as Application)
    private val location get() = shadowOf(context.getSystemService(LocationManager::class.java))
    private val adapter get() = shadowOf(context.getSystemService(BluetoothManager::class.java).adapter)
    private val linked = mutableSetOf<String>()
    /** Each attempt: its watch and when it started. */
    private val attempts = mutableListOf<Pair<String, Long>>()
    private val repository = mockk<GShockRepository>(relaxed = true)
    private lateinit var c: CompanionDeviceCoordinator

    @Before fun setUp() {
        clock.install()
        LinkKeeper.resetForTest()
        LinkHolders.resetForTest()
        CompanionDeviceEventGate.resetForTest()
        ConnectionNotificationSetting.resetForTest(on = false)
        LinkOutages.showForTest(emptyList())
        runBlocking { LocalDataStorage.deleteMatching(context) { true } }
        KeepConnected.resetForTest()
        adapter.setState(BluetoothAdapter.STATE_ON)
        location.setLocationEnabled(true)
        app.grantPermissions(BLUETOOTH_SCAN, BLUETOOTH_CONNECT, ACCESS_FINE_LOCATION)
        every { repository.isConnectedTo(any()) } answers { firstArg<String>() in linked }
        coEvery { repository.waitForConnection(any()) } coAnswers {
            attempts += firstArg<String>() to clock.now()
            delay(20_000)
            throw IllegalStateException("no connection in time")
        }
        c = newProcess()
    }

    private fun newProcess() = CompanionDeviceCoordinator(context, repository).also {
        it.coordinatorScope = CoroutineScope(SupervisorJob() + clock.dispatcher)
        it.clock = clock::now
    }

    /** The process ends (what it held is gone, its alarm stays as it was) and another starts. */
    private fun restart() {
        val left = alarms().firstOrNull()?.triggerAtTime
        c.coordinatorScope.cancel()
        clock.advance(0)
        left?.let { RedialAlarm.set(context, a, it) }
        attempts.clear()
        c = newProcess()
        start()
    }
    private fun alarmInMin() = alarms().map { (it.triggerAtTime - clock.now()) / min }
    private val awaySince get() = LinkOutages.awaySince(context, WatchIds.of(a), clock.now())

    @After fun tearDown() {
        c.coordinatorScope.cancel()
        for (w in listOf(a, b)) { RedialAlarm.cancel(context, w); RedialAlarm.release(w) }
        runBlocking { LocalDataStorage.deleteMatching(context) { true } }
        LinkOutages.showForTest(emptyList())
        WatchPaired.state = { WatchPaired.State.UNKNOWN }
        KeepConnected.resetForTest()
        LinkKeeper.resetForTest()
        LinkHolders.resetForTest()
        CompanionDeviceEventGate.resetForTest()
        clock.uninstall()
    }

    /** Paired watches as the process before left them stored. */
    private fun paired(vararg watches: String) {
        every { repository.getAssociationsWithNames(any()) } returns watches.map { IGShockAPI.Association(it.lowercase(), gbx) }
        val cdm = if (android.os.Build.VERSION.SDK_INT >= 31) shadowOf(context.getSystemService(CompanionDeviceManager::class.java)) else null
        runBlocking {
            for (w in watches) {
                cdm?.addAssociation(w)
                LocalDataStorage.addDeviceAddress(context, w)
                LocalDataStorage.setDeviceName(context, w, gbx)
            }
        }
        KeepConnected.load(context)
    }

    /** The process starts and what it sets up is done (its storage writes run in real time), before any wait. */
    private fun start(meanwhile: suspend () -> Unit = {}) {
        val job = c.onProcessStart()
        val other = CoroutineScope(Dispatchers.IO).launch { meanwhile() }
        await("the start ended") { job?.isCompleted != false && other.isCompleted }
        clock.advance(0)
    }

    private fun await(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done() && System.currentTimeMillis() < end) { clock.advance(0); Thread.sleep(1) }
        assertTrue(what, done())
    }
    private fun alarms() = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms
        .filter { shadowOf(it.operation).savedIntent.action == RedialAlarm.ACTION }
    private fun scans(n: Int) = verify(exactly = n) { repository.startFallbackScan(any(), any(), any()) }

    @Test fun aKeptWatchNotLinkedIsLookedForAndTried() {
        paired(a)
        val at = clock.now()
        start()
        scans(1)
        verify { repository.startObservingDevicePresence(any(), a) }
        assertEquals(CompanionPresence.Available, LinkHolders.presenceOf(a))
        assertEquals("a sleeping phone wakes for it", listOf(at + min), alarms().map { it.triggerAtTime })
        assertEquals("nothing at once: the scan comes first", 0, attempts.size)
        clock.advance(min)
        assertEquals(listOf(a to at + min), attempts)
    }

    /** Presence is known, so the later tries are one attempt, as in a process whose app was opened. */
    @Test fun fromTheThirdTryOnATryIsOneAttempt() {
        paired(a)
        start()
        clock.advance(12 * min)
        // Tries of 2, 2 and 1 attempts, 1, 2 and 5 min apart.
        assertEquals(5, attempts.size)
    }

    @Test fun aLinkedWatchGetsNoTryAndNoAlarm() {
        paired(a)
        linked += a
        start()
        assertEquals(0, alarms().size)
        clock.advance(30 * min)
        assertEquals(0, attempts.size)
    }

    @Test fun aLinkBackInTheFirstMinuteEndsTheRedial() {
        paired(a)
        start()
        assertEquals(1, alarms().size)
        linked += a
        clock.advance(30 * min)
        assertEquals(0, alarms().size)
        assertEquals(0, attempts.size)
    }

    @Test fun withoutAPairedWatchNothingRuns() {
        start()
        clock.advance(30 * min)
        assertEquals(0, alarms().size)
        scans(0)
        verify(exactly = 0) { repository.getAssociationsWithNames(any()) }
        assertNull(app.nextStartedService)
    }

    @Test fun ofTwoWatchesOnlyTheOneNotLinkedIsTried() {
        paired(a, b)
        linked += a
        start()
        verify(exactly = 1) { repository.startFallbackScan(any(), match { it.toSet() == setOf(a, b) }, any()) }
        assertEquals(1, alarms().size)
        clock.advance(2 * min)
        assertEquals(setOf(b), attempts.map { it.first }.toSet())
    }

    @Test fun aWatchLetGoNotKeptOrNoLongerAssociatedIsNotTried() {
        for (case in listOf<() -> Unit>(
            { LinkKeeper.intendedDisconnect(a) },
            { runBlocking { LocalDataStorage.setDeviceName(context, a, "CASIO GW-B5600") } },
            { WatchPaired.state = { WatchPaired.State.NOT_ASSOCIATED } },
        )) {
            LinkKeeper.resetForTest()
            paired(a)
            case()
            every { repository.getAssociationsWithNames(any()) } returns listOf(IGShockAPI.Association(a, null))
            start()
            assertEquals(0, alarms().size)
            clock.advance(5 * min)
            assertEquals(0, attempts.size)
        }
    }

    /** Its name comes with the sync of the start: only then the app knows it keeps this watch. */
    @Test fun aWatchStoredWithoutItsNameIsLookedForToo() {
        paired(a)
        every { repository.getAssociationsWithNames(any()) } returns listOf(IGShockAPI.Association(a, gbx))
        runBlocking { LocalDataStorage.deleteMatching(context) { it.startsWith("DeviceName_") || it.startsWith("KeepConnected_") } }
        KeepConnected.load(context)
        assertTrue(KeepConnected.kept.value.isEmpty())
        start()
        assertEquals(1, alarms().size)
    }

    @Test fun withBluetoothOffItWaitsForBluetooth() {
        paired(a)
        adapter.setState(BluetoothAdapter.STATE_OFF)
        start()
        scans(0)
        assertEquals("no wakeups for nothing", 0, alarms().size)
        clock.advance(30 * min)
        adapter.setState(BluetoothAdapter.STATE_ON)
        c.onBluetoothOn()
        await("connected at once") { attempts.size == 1 }
        scans(1)
    }

    @Test fun theScreensInitRegistersNoSecondScanAndStartsNoSecondRedial() {
        paired(a)
        every { repository.getAssociations(any()) } returns listOf(a)
        // Both at once, as when the person opens the app.
        start { c.init() }
        runBlocking { c.init() }
        start()
        clock.advance(min)
        scans(1)
        assertEquals(1, alarms().size)
        assertEquals(1, attempts.size)
    }

    /** What the start could not register, the screen's init does once the permission is there; the redial runs meanwhile. */
    @Test @Config(sdk = [28]) fun withoutTheScanPermissionTheScanIsLeftToTheScreen() {
        paired(a)
        app.denyPermissions(ACCESS_FINE_LOCATION)
        start()
        scans(0)
        assertEquals(1, alarms().size)
        app.grantPermissions(ACCESS_FINE_LOCATION)
        runBlocking { c.syncAssociations() }
        scans(1)
    }

    @Test fun locationOffIsToldByTheScreenOnly() {
        paired(a)
        io.mockk.mockkObject(ProgressEvents)
        fun told(n: Int) = verify(exactly = n) { ProgressEvents.onNext("LocationServicesDisabled", any(), any()) }
        try {
            location.setLocationEnabled(false)
            start()
            told(0)
            assertEquals("presence and the redial need no location", 1, alarms().size)
            runBlocking { c.syncAssociations() }
            told(1)
        } finally { io.mockk.unmockkObject(ProgressEvents) }
    }

    /** Down for 5 h: with presence the long gaps go on; with nothing that reports the watch it is tried soon. */
    @Test fun aLongOutageGoesOnAtItsLongGaps() {
        paired(a)
        LinkOutages.showForTest(listOf(Outage(clock.now() - 300 * min)))
        val at = clock.now()
        start()
        assertEquals(listOf(at + 30 * min), alarms().map { it.triggerAtTime })
    }

    @Test @Config(sdk = [28]) fun aLongOutageWithNothingThatReportsTheWatchIsTriedSoon() {
        paired(a)
        location.setLocationEnabled(false)
        LinkOutages.showForTest(listOf(Outage(clock.now() - 300 * min)))
        val at = clock.now()
        start()
        assertEquals(listOf(at + min), alarms().map { it.triggerAtTime })
    }

    @Test @Config(sdk = [28]) fun anOldAndroidGetsItsScanAndNoPresence() {
        paired(a)
        start()
        scans(1)
        verify(exactly = 0) { repository.startObservingDevicePresence(any(), any()) }
        assertEquals(1, alarms().size)
    }

    /** Android 10 and 11: a scan without the background location finds nothing, so only the redial runs. */
    @Test @Config(sdk = [29, 30]) fun withoutTheBackgroundLocationOnlyTheRedialRuns() {
        paired(a)
        start()
        scans(0)
        assertEquals(1, alarms().size)
    }

    /** "Nearby devices" taken away: Android ends the process, the new one dials nothing until it is allowed again. */
    @Test fun withoutTheBluetoothPermissionNothingIsDialledUntilItIsBack() {
        paired(a)
        every { repository.getAssociations(any()) } returns listOf(a)
        app.denyPermissions(BLUETOOTH_SCAN, BLUETOOTH_CONNECT)
        start()
        assertEquals(0, alarms().size)
        // An alarm left by the process before, and the check after a boot.
        RedialAlarm.set(context, a, clock.now() + min)
        c.onRedialAlarm(a)
        assertEquals(0, alarms().size)
        c.connectNow(a)
        c.relinkNow(a)
        clock.advance(10 * min)
        assertEquals(0, attempts.size)
        assertEquals(0, alarms().size)
        // Allowed again: the screen goes on to its init.
        app.grantPermissions(BLUETOOTH_SCAN, BLUETOOTH_CONNECT)
        runBlocking { c.init() }
        clock.advance(0)
        scans(1)
        assertEquals(1, alarms().size)
        clock.advance(min)
        assertEquals(1, attempts.size)
    }

    /** The process died with the link up and ends again and again while the watch is away: one outage, its gaps grow. */
    @Test fun startsWithNoKnownDropGoOnWithOneOutage() {
        paired(a)
        val first = clock.now()
        start()
        assertEquals(first, awaySince)
        clock.advance(15 * min)
        restart()
        assertEquals("not a new outage", first, awaySince)
        clock.advance(6 * min)
        assertEquals("one try, not those at 1, 3 and 8 min again", 2, attempts.size)
        clock.advance(4 * 60 * min)
        RedialAlarm.cancel(context, a)
        restart()
        assertEquals("away for hours: its return is reported", listOf(30L), alarmInMin())
        assertTrue("no outage for the Watch page", LinkOutages.all.value.isEmpty())
    }

    @Test fun theLinkBackAWatchRemovedOrLetGoEndsTheOutage() {
        paired(a)
        for (end in listOf<() -> Unit>(
            { LinkKeeper.onConnected(context, a) },
            { c.forget(a, "removed") },
            { LinkKeeper.intendedDisconnect(a); clock.advance(2 * min) },
        )) {
            LinkKeeper.resetForTest()
            restart()
            assertEquals(clock.now(), awaySince)
            end()
            assertNull(awaySince)
            RedialAlarm.cancel(context, a)
        }
    }

    @Test fun aStartTimeFromTheFutureHoldsNothingBack() {
        paired(a)
        LinkOutages.markAway(context, WatchIds.of(a), clock.now() + 24 * 60 * min)
        start()
        assertEquals(listOf(1L), alarmInMin())
        assertEquals(clock.now(), awaySince)
        LinkOutages.showForTest(listOf(Outage(clock.now() + 24 * 60 * min)))
        restart()
        assertEquals(listOf(1L), alarmInMin())
        clock.advance(min)
        assertEquals(1, attempts.size)
    }

    /** Starts closer together than the long gap: the alarm of the first process stays where it was, and tries. */
    @Test fun aLongOutagesAlarmIsNotPutOffByAnotherStart() {
        paired(a)
        LinkOutages.showForTest(listOf(Outage(clock.now() - 300 * min)))
        start()
        clock.advance(20 * min)
        restart()
        assertEquals("not 30 min from now", listOf(10L), alarmInMin())
        clock.advance(5 * min)
        restart()
        assertEquals(listOf(5L), alarmInMin())
        c.onRedialAlarm(a)
        clock.advance(1_000)
        assertEquals(1, attempts.size)
    }

    /** The alarm that started the process comes as the start looks at the redials: it waits, then its try is made at once. */
    @Test fun theAlarmDuringTheStartMakesOneRedialThatTriesNow() {
        paired(a)
        var alarm: Thread? = null
        var inside = true
        every { repository.isConnectedTo(any()) } answers {
            if (alarm == null) {
                alarm = kotlin.concurrent.thread { c.onRedialAlarm(a) }
                alarm!!.join(500)
                inside = !alarm!!.isAlive
            }
            false
        }
        start { }
        alarm!!.join(5_000)
        assertFalse("the alarm waits until the start has its redial", inside)
        clock.advance(1_000)
        assertEquals(1, attempts.size)
        assertEquals(1, alarms().size)
        clock.advance(30_000)
        assertEquals("one redial: its two attempts", 2, attempts.size)
    }

    /** The alarm comes before the redial reached its first wait. */
    @Test fun anAlarmBeforeTheFirstWaitIsNotLost() {
        paired(a)
        c.startRedial(a, io.github.excusemi.pulsesquared.session.LinkRedial.Plan(clock.now()), now = false)
        c.onRedialAlarm(a)
        clock.advance(1_000)
        assertEquals(1, attempts.size)
    }

    /** An alarm of the process before starts this one: one redial, which tries now. */
    @Test fun theAlarmThatStartedTheProcessMakesOneRedial() {
        paired(a)
        start()
        c.onRedialAlarm(a)
        clock.advance(1_000)
        assertEquals(1, attempts.size)
        assertEquals(1, alarms().size)
    }

    /** Presence is known before the link comes up: no backup service, so no notification that stays. */
    @Test fun theLinkThatComesBackNeedsNoBackupService() {
        paired(a)
        start()
        LinkKeeper.onConnected(context, a)
        assertNull(app.nextStartedService)
    }
}
