package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugin.api.Delivered
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Review 12-18 04-M7: a setting kept for the next connection (or held) counted as the watch's value at once. */
class WrittenNowTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val w = WatchId("gshock-aabbccddeeff")

    @After fun tearDown() = scope.cancel()

    @Test fun onlyAWriteDoneNowIsTheWatchsValue() {
        assertTrue(WatchFacts.writtenNow(PluginResult.Ok(Delivered.NOW)))
        assertFalse(WatchFacts.writtenNow(PluginResult.Ok(Delivered.AT_NEXT_CONNECTION)))
        assertFalse(WatchFacts.writtenNow(CommandScheduler.QUEUED))
        assertFalse(WatchFacts.writtenNow(PluginResult.Failed(FailReason.BUSY, "busy")))
    }

    @Test fun aParkedWriteIsWrittenOnlyWhenItRuns() = runBlocking {
        var connected = false
        val s = CommandScheduler(scope, connected = { connected }, transferRunning = { false })
        val seen = CopyOnWriteArrayList<Boolean>()
        val r = s.submit("p", w, Delivery.NextConnection(), "settings x", after = { res, _ -> seen += WatchFacts.writtenNow(res) }) { CommandScheduler.DONE }
        assertEquals(CommandScheduler.QUEUED, r)
        assertEquals(listOf(false), seen.toList())
        connected = true
        s.onConnected(w)
        withTimeout(2_000) { while (seen.size < 2) delay(10) }
        assertEquals(listOf(false, true), seen.toList())
    }
}
