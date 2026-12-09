package io.github.excusemi.pulsesquared.data.repository

import org.avmedia.gshockapi.casio.NotificationSender.Outcome
import org.avmedia.gshockapi.driver.DriverResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** A notification sent through the driver ends with the same outcome the library's call gives. */
class NotificationOutcomeTest {
    @Test fun eachDriverResultIsTheSendersOutcome() {
        assertEquals(Outcome.SENT, GShockRepository.outcomeOf(DriverResult.Ok(Unit)))
        for (o in listOf(Outcome.HELD_TOO_LONG, Outcome.WRITE_FAILED, Outcome.EMPTY)) {
            assertEquals(o, GShockRepository.outcomeOf(DriverResult.Failed("notifications.text", o.name)))
        }
        assertEquals(Outcome.WRITE_FAILED, GShockRepository.outcomeOf(DriverResult.Unconfirmed("notifications.text")))
        // Not the driver's: the library's own call.
        assertNull(GShockRepository.outcomeOf(DriverResult.Unsupported("notifications.text", "needs the link engine")))
        // The sender threw: thrown again with its text.
        assertEquals("gone", assertThrows(IllegalStateException::class.java) { GShockRepository.outcomeOf(DriverResult.Failed("notifications.text", "gone")) }.message)
    }
}
