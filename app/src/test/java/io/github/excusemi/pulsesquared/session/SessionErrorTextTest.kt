package io.github.excusemi.pulsesquared.session

import io.github.excusemi.pulsesquared.wakeup.WakeUpReceiver
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionErrorTextTest {
    @Test
    fun anErrorNamesItsMessageElseItsClass() {
        assertEquals("Timed out waiting for 0x1F", errorText(IllegalStateException("Timed out waiting for 0x1F")))
        assertEquals("link gone", errorText(RuntimeException(null, java.io.IOException("link gone"))))
        assertEquals("IllegalStateException", errorText(IllegalStateException()))
        assertEquals("IllegalStateException", errorText(IllegalStateException(" ")))
        assertEquals("", errorText(null))
    }

    @Test
    fun theEndedLineNeverHasAnEmptyReason() {
        assertEquals("no reason given", closeWhy("", ""))
        assertEquals("IllegalStateException", closeWhy("", "IllegalStateException"))
        assertEquals("Connection Failed", closeWhy("Connection Failed"))
        assertEquals("Connection Failed: socket closed", closeWhy("Connection Failed", "socket closed"))
        assertEquals("same", closeWhy("same", "same"))
    }

    @Test
    fun aReplanBroadcastNamesWhatChanged() {
        assertEquals("the app was updated", WakeUpReceiver.causeOf(android.content.Intent.ACTION_MY_PACKAGE_REPLACED))
        assertEquals("the time zone changed", WakeUpReceiver.causeOf(android.content.Intent.ACTION_TIMEZONE_CHANGED))
    }
}
