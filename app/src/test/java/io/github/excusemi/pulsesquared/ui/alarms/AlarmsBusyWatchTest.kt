package io.github.excusemi.pulsesquared.ui.alarms

import android.bluetooth.BluetoothDevice
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.catalog.WatchBusyGate
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.data.repository.Watches
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.testutil.FakeWatch
import io.github.excusemi.pulsesquared.ui.common.IWatchFeatureManager
import io.github.excusemi.pulsesquared.ui.watchhealth.NotificationSettingsViewModel
import io.github.excusemi.pulsesquared.ui.watchhealth.ReadKeptBack
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.avmedia.gshockapi.GShockAPI
import org.avmedia.gshockapi.io.WatchQuiet
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 2027-01-01 12:17:38: the Watch sound page opened while the watch said busy (0x28 b8 bit 04). Its reads were not sent,
 * and the alarms' one ended the session and its good link as an error. A read a busy watch kept back leaves both alone
 * and runs when the watch is free.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AlarmsBusyWatchTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val a = "AA:00:00:00:00:01"
    private val key = "gshock-aaaaaaaaaa01"
    private val device = mockk<BluetoothDevice> { every { address } returns a }
    private val gate = WatchBusyGate.shared
    private val links = FakeWatch.links()
    private val api = GShockAPI(mockk(relaxed = true), links)
    private val access = WatchSettingsAccess()
    private val repository = GShockRepository(api, access)
    private val watch = FakeWatch(a, "CASIO GBX-H5600", FakeWatch.H5600_FRAMES + mapOf(
        0x15 to byteArrayOf(0x15, 0x40, 0, 6, 30),
        0x16 to byteArrayOf(0x16, 0, 0, 7, 0, 0, 0, 8, 0, 0, 0, 9, 0, 0, 0, 10, 0),
        0x42 to byteArrayOf(0x42, 5, 0, 0x7F, 0, 0x7F),
    ))
    private val savedBusy = WatchQuiet.busy
    private val sessions by lazy { SessionManager(mockk<GShockRepository>(relaxed = true)) }

    private fun frame(b8: Int) = byteArrayOf(0x28, 0x05, 0x20, 0, 0, 0xFA.toByte(), 0, 0, b8.toByte(), 0)
    private fun busy(on: Boolean) = gate.onCondition(key, a, frame(if (on) 0x04 else 0x00))

    private fun viewModel() = AlarmViewModel(repository, mockk(relaxed = true),
        mockk<IWatchFeatureManager>(relaxed = true) { every { getAlarmCount() } returns 5; every { isFeatureSupported(any()) } returns false },
        mockk(relaxed = true), mockk(relaxed = true), sessions, context, mockk(relaxed = true))

    private suspend fun until(what: String, ok: () -> Boolean) =
        try { withTimeout(10_000) { while (!ok()) delay(10) } } catch (e: kotlinx.coroutines.TimeoutCancellationException) { fail("not in time: $what") }

    private fun asked(code: String) = watch.writes.count { it == code }

    @Before fun setUp(): Unit = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        OpenedWatch.close()
        KeepConnected.resetForTest(a)
        WatchQuiet.busy = { gate.measuringAt(it) }
        Watches.install(api)
        watch.connect(links)
    }

    @After fun tearDown() {
        busy(false)
        WatchQuiet.busy = savedBusy
        Watches.reset()
        OpenedWatch.close()
        KeepConnected.resetForTest()
        Dispatchers.resetMain()
    }

    @Test fun aReadKeptBackKeepsTheSessionAndRunsWhenTheWatchIsFree(): Unit = runBlocking {
        sessions.onConnecting(device, a); sessions.onSetupComplete(device, a)
        val session = sessions.onConnected(address = a)
        until("the session's setup") { session.state.value.readsReady }
        busy(true)
        val vm = viewModel()
        vm.reads.shown(true)
        until("the read ended") { !vm.loading.value }
        assertEquals("nothing was asked of the busy watch", 0, asked("15"))
        assertTrue("the session stays", session.isActive)
        delay(200)
        assertEquals("not tried again while busy", 0, asked("15"))
        busy(false)
        until("the alarms are read") { vm.alarms.value.isNotEmpty() }
        assertEquals(6 to 30, vm.alarms.value.first().let { it.hour to it.minute })
        assertTrue(session.isActive)
    }

    /** The watch is connected for the app itself: this view model asks the app's own sessions. */
    private suspend fun appConnected() {
        val app = context.appEntry().sessions()
        app.onConnecting(device, a); app.onSetupComplete(device, a); app.onConnected(address = a)
        until("the app's session is ready") { app.sessionState.value.readsReady }
    }

    @Test fun theWatchSoundPageReadsWhenTheWatchIsFree(): Unit = runBlocking {
        appConnected()
        busy(true)
        val vm = NotificationSettingsViewModel(access, context)
        vm.reads.shown(true)
        until("the read ended") { !vm.ui.value.working }
        assertNull(vm.ui.value.sounds)
        assertEquals(0, asked("42"))
        busy(false)
        until("the sounds are read") { vm.ui.value.sounds != null }
        assertNull("the note of the kept back read is gone", vm.ui.value.message)
    }

    /** A hidden page reads nothing at the end of the hold, but when it shows again. */
    @Test fun aHiddenPageReadsWhenItShows(): Unit = runBlocking {
        appConnected()
        busy(true)
        val vm = NotificationSettingsViewModel(access, context)
        vm.reads.shown(true)
        until("the read ended") { !vm.ui.value.working }
        vm.reads.shown(false)
        busy(false)
        delay(200)
        assertEquals(0, asked("42"))
        vm.reads.shown(true)
        until("the sounds are read") { vm.ui.value.sounds != null }
    }

    @Test fun onlyAReadTheBusyWatchKeptBackIsOne(): Unit = runBlocking {
        busy(true)
        try { repository.getAlarms(); fail("read from a busy watch") } catch (e: ReadKeptBack) { assertEquals(WatchQuiet.BUSY, e.message) }
        assertNotNull(access.keptBack(0x15, 0x16))
        busy(false)
        repository.getAlarms()
        assertNull(access.keptBack(0x15, 0x16))
        // A transfer that did not end in time kept it back too.
        access.busyCheck = { true }
        access.waitMaxMs = 50
        try { repository.getAlarms(); fail("read during a transfer") } catch (e: ReadKeptBack) { assertFalse(e.message.isNullOrBlank()) }
    }
}
