package io.github.excusemi.pulsesquared.pairing

import io.github.excusemi.pulsesquared.session.KeepConnected
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Review 12-18 slice 01 M1: a kept watch that comes back inside an armed background window is a normal return, not
 * "a background read"; only a watch Keep connected does not hold uses the window.
 */
@RunWith(RobolectricTestRunner::class)
class BackgroundReadKeptTest {
    @After fun tearDown() = KeepConnected.resetForTest()

    @Test fun aKeptH5600InsideTheWindowIsNoBackgroundRead() {
        KeepConnected.resetForTest()
        assertFalse(CompanionDeviceCoordinator.backgroundRead(true, "CASIO GBX-H5600", "AA:00:00:00:00:01"))
        assertFalse(CompanionDeviceCoordinator.backgroundRead(true, "CASIO DW-H5600", "AA:00:00:00:00:02"))
    }

    @Test fun aWatchNotKeptUsesTheWindow() {
        KeepConnected.resetForTest()
        assertTrue(CompanionDeviceCoordinator.backgroundRead(true, "CASIO GW-B5600", "AA:00:00:00:00:03"))
        assertFalse(CompanionDeviceCoordinator.backgroundRead(false, "CASIO GW-B5600", "AA:00:00:00:00:03"))
    }
}
