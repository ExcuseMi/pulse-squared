package io.github.excusemi.pulsesquared.history

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The plugins' health read waits until the read is stored, so its new hours are not one read late. */
class HistoryStoreSettledTest {
    @Test fun settledWaitsForTheStoreStillRunning() = runBlocking {
        val go = CompletableDeferred<Unit>()
        var stored = false
        HistoryStore.write { go.await(); Thread.sleep(50); stored = true }
        HistoryStore.settled(timeoutMs = 200)
        assertFalse("still blocked: settled gives up after its timeout", stored)
        go.complete(Unit)
        HistoryStore.settled()
        assertTrue(stored)
    }
}
