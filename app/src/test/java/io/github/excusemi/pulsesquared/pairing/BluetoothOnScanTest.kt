package io.github.excusemi.pulsesquared.pairing

import android.content.Context
import android.location.LocationManager
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.IGShockAPI
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The registered scan of the paired watches: the only one, also before Android 12, and there again after Bluetooth was off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class BluetoothOnScanTest {
    private val address = "AA:BB:CC:DD:EE:08"
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val repository = mockk<GShockRepository>(relaxed = true).also {
        every { it.getAssociationsWithNames(any()) } returns listOf(IGShockAPI.Association(address, "CASIO DW-H5600"))
    }

    private fun coordinator(): CompanionDeviceCoordinator {
        shadowOf(context.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
        return CompanionDeviceCoordinator(context, repository)
    }

    @Test fun oldAndroidHasNoSecondScan() = runBlocking {
        coordinator().syncAssociations()
        verify(exactly = 1) { repository.startFallbackScan(any(), listOf(address), any()) }
        verify(exactly = 0) { repository.scan(any(), any(), any()) }
    }

    @Test fun bluetoothOnRegistersTheScanAgain() = runBlocking {
        val c = coordinator()
        c.syncAssociations()
        c.syncAssociations()
        verify(exactly = 1) { repository.startFallbackScan(any(), listOf(address), any()) }
        c.onBluetoothOn()
        verify(timeout = 5_000, exactly = 2) { repository.startFallbackScan(any(), listOf(address), any()) }
    }
}
