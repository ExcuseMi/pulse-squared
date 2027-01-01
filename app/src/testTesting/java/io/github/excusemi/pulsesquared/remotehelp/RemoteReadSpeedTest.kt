package io.github.excusemi.pulsesquared.remotehelp

import org.avmedia.gshockapi.link.LinkSpeedHold
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The read_speed command: the way of before for the settings reads, off unless set. */
class RemoteReadSpeedTest {
    @After fun off() { LinkSpeedHold.everyReadAsks = false }

    @Test fun theKindIsKnown() = assertTrue(RemoteReadSpeed.KIND in RemoteGate.KINDS && RemoteReadSpeed.KIND !in RemoteGate.UI_KINDS)

    @Test fun oldMakesEveryReadAskAndDefaultPutsTheBuildsWayBack() {
        assertFalse("off unless set", LinkSpeedHold.everyReadAsks)
        assertEquals("default", RemoteReadSpeed.now())
        assertTrue(RemoteReadSpeed.apply("old"))
        assertTrue(LinkSpeedHold.everyReadAsks)
        assertFalse("another word changes nothing", RemoteReadSpeed.apply("fast"))
        assertFalse(RemoteReadSpeed.apply(null))
        assertTrue(LinkSpeedHold.everyReadAsks)
        assertTrue(RemoteReadSpeed.apply("default"))
        assertFalse(LinkSpeedHold.everyReadAsks)
    }
}
