package io.github.excusemi.pulsesquared.session

import org.avmedia.gshockapi.io.LifeLogEnding
import org.junit.Assert.assertEquals
import org.junit.Test

/** How a transfer ends: the build's way unless Remote help set one. */
class TransferEndingTest {
    @Test fun theBuildDecidesUntilRemoteHelpDoes() {
        assertEquals(LifeLogEnding.CLOSE_AND_OFF, TransferEnding.of("default", fullClose = true))
        assertEquals(LifeLogEnding.ECHO, TransferEnding.of("default", fullClose = false))
        assertEquals(LifeLogEnding.ECHO, TransferEnding.of("echo", fullClose = true))
        assertEquals("a build without it ignores what a testing build kept", LifeLogEnding.ECHO, TransferEnding.of("close", fullClose = false))
    }
}
