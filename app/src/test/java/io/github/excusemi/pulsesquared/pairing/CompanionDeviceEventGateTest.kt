package io.github.excusemi.pulsesquared.pairing

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The 5 s dedup of presence events: per kind, and a kind starts over when the other one passed. */
class CompanionDeviceEventGateTest {
    private var now = 1_000_000L

    @Before fun setUp() { CompanionDeviceEventGate.resetForTest(); CompanionDeviceEventGate.clock = { now } }
    @After fun tearDown() = CompanionDeviceEventGate.resetForTest()

    @Test fun aDuplicateWithinTheWindowIsDropped() {
        assertTrue(CompanionDeviceEventGate.recordCdmEvent("AA", "DeviceAppeared"))
        now += 1_000
        assertFalse(CompanionDeviceEventGate.recordCdmEvent("AA", "DeviceAppeared"))
        assertFalse("CDM already active", CompanionDeviceEventGate.recordBleEvent("AA", "DeviceAppeared"))
        assertTrue("another watch", CompanionDeviceEventGate.recordCdmEvent("BB", "DeviceAppeared"))
    }

    @Test fun aReturnRightAfterADisappearanceIsLetThrough() {
        assertTrue(CompanionDeviceEventGate.recordCdmEvent("AA", "DeviceAppeared"))
        now += 1_000
        assertTrue(CompanionDeviceEventGate.recordCdmEvent("AA", "DeviceDisappeared"))
        now += 1_000
        assertTrue(CompanionDeviceEventGate.recordCdmEvent("AA", "DeviceAppeared"))
        now += 500
        assertFalse("its duplicate still is not", CompanionDeviceEventGate.recordBleEvent("AA", "DeviceAppeared"))
    }
}
