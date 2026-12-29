package io.github.excusemi.pulsesquared.pairing

import android.app.AlarmManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.os.UserManager
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.GShockApplication
import io.github.excusemi.pulsesquared.backup.RestoreCleanup
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.LinkHolders
import io.github.excusemi.pulsesquared.session.LinkKeeper
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import timber.log.Timber

/** The app's own start, with no screen, looks for a paired watch that is not linked ([ProcessStartReconnectTest] has the cases). */
@RunWith(RobolectricTestRunner::class)
@Config(application = ProcessStartWiringTest.StartedApp::class)
class ProcessStartWiringTest {
    private val app get() = ApplicationProvider.getApplicationContext<StartedApp>()

    @After fun tearDown() {
        app.companionDeviceCoordinator.forget(WATCH, "test")
        app.companionDeviceCoordinator.coordinatorScope.cancel()
        runBlocking { LocalDataStorage.deleteMatching(app) { true } }
        KeepConnected.resetForTest()
        LinkKeeper.resetForTest()
        LinkHolders.resetForTest()
    }

    @Test fun theProcessStartSetsUpTheRedial() {
        awaitRedial()
    }

    /** Before the first unlock after a reboot nothing runs; the unlock starts it. */
    @Test @Config(application = LockedApp::class) fun theUnlockSetsUpTheRedial() {
        Thread.sleep(300)
        assertEquals(emptyList<String>(), watches())
        shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(true)
        app.sendBroadcast(Intent(Intent.ACTION_USER_UNLOCKED))
        shadowOf(android.os.Looper.getMainLooper()).idle()
        awaitRedial()
    }

    private fun watches() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
        .map { shadowOf(it.operation).savedIntent }.filter { it.action == RedialAlarm.ACTION }.map { it.getStringExtra(RedialAlarm.EXTRA_ADDRESS) }

    private fun awaitRedial() {
        val end = System.currentTimeMillis() + 10_000
        while (watches().isEmpty() && System.currentTimeMillis() < end) Thread.sleep(20)
        assertEquals(listOf(WATCH), watches())
    }

    /** The app started with a paired watch stored by the process before. */
    open class StartedApp : GShockApplication() {
        override fun onCreate() {
            Timber.uprootAll()
            shadowOf(this).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT, android.Manifest.permission.BLUETOOTH_SCAN)
            shadowOf(getSystemService(BluetoothManager::class.java).adapter).setState(BluetoothAdapter.STATE_ON)
            runBlocking {
                LocalDataStorage.addDeviceAddress(this@StartedApp, WATCH)
                LocalDataStorage.setDeviceName(this@StartedApp, WATCH, "CASIO GBX-H5600")
            }
            // This phone's own data, not a restored copy.
            java.io.File(noBackupFilesDir, RestoreCleanup.MARKER).writeText("1")
            super.onCreate()
        }
    }

    /** The phone restarted and is not unlocked yet. */
    class LockedApp : StartedApp() {
        override fun onCreate() {
            shadowOf(getSystemService(UserManager::class.java)).setUserUnlocked(false)
            super.onCreate()
        }
    }

    private companion object { const val WATCH = "AA:BB:CC:DD:EE:53" }
}
