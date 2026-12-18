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

/**
 * Review 12-18 slice 01 M2: companion presence needs no location; with Location Services off a paired watch's
 * presence is still observed (only the fallback scans wait for location).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = android.app.Application::class)
class PresenceWithoutLocationTest {
    private val address = "AA:BB:CC:DD:EE:07"

    @Test fun presenceIsObservedWithLocationOff() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        shadowOf(context.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        shadowOf(context.getSystemService(android.companion.CompanionDeviceManager::class.java)).addAssociation(address)
        val repository = mockk<GShockRepository>(relaxed = true)
        every { repository.getAssociationsWithNames(any()) } returns listOf(IGShockAPI.Association(address, "CASIO GBX-H5600"))
        CompanionDeviceCoordinator(context, repository).syncAssociations()
        verify { repository.startObservingDevicePresence(any(), address) }
    }
}
