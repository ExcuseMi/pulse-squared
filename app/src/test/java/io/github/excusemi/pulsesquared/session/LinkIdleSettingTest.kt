package io.github.excusemi.pulsesquared.session

import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import org.avmedia.gshockapi.io.LinkIdleShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The link shape after a transfer as Remote help sets it: "default" or min_ms,max_ms,latency,timeout_ms, in BLE limits. */
class LinkIdleSettingTest {
    @Test fun defaultMeansTheLibraryDefault() {
        assertNull(LinkIdleSetting.parse("default").getOrThrow())
        assertNull(LinkIdleSetting.parse(" Default ").getOrThrow())
        assertEquals("04 01 30 01 40 01 04 00 DC 05", LinkIdleShape.DEFAULT.frame().joinToString(" ") { "%02X".format(it) })
        assertEquals("default", LinkIdleSetting.canonical("DEFAULT"))
    }

    @Test fun msBecomeUnits() {
        assertEquals(LinkIdleShape(240, 240, 0, 1500), LinkIdleSetting.parse("300,300,0,15000").getOrThrow())
        assertEquals(LinkIdleShape(224, 240, 0, 1500), LinkIdleSetting.parse(" 280, 300 ,0,15000").getOrThrow())
        assertEquals(LinkIdleShape(304, 320, 4, 1500), LinkIdleSetting.parse("380,400,4,15000").getOrThrow())
        assertEquals(LinkIdleShape(6, 6, 0, 10), LinkIdleSetting.parse("7.5,7.5,0,100").getOrThrow())
        assertEquals("280,300,0,15000", LinkIdleSetting.canonical(" 280, 300 ,0,15000"))
    }

    @Test fun outsideTheLimitsOrMalformedIsRefused() {
        for (bad in listOf("300,300,0", "a,300,0,15000", "300,300,0.5,15000", "5,300,0,15000", "300,4100,0,15000", "400,300,0,15000",
            "300,300,500,15000", "300,300,0,50", "300,300,0,40000", "400,400,4,4000", "0,0,0,0", "-1,300,0,15000", "NaN,300,0,15000")) {
            assertTrue(bad, LinkIdleSetting.parse(bad).isFailure)
            assertTrue(bad, LinkIdleSetting.problem(bad) != null)
        }
        assertNull(LinkIdleSetting.problem("400,400,4,4010"))
    }
}
