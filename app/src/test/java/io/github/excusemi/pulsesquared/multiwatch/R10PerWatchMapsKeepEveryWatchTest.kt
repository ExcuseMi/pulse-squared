package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.time.TimeSource
import io.github.excusemi.pulsesquared.time.TimeSyncRecord
import io.github.excusemi.pulsesquared.time.TimeSyncStatus
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Review item 10: each watch's time sync set from its own thread at once: no watch's entry is lost. */
class R10PerWatchMapsKeepEveryWatchTest {
    @Test fun manyWatchesAtOnceAllStay() {
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val keys = (1..400).map { "watch-$it" }
        keys.forEach { k -> pool.execute { start.await(); TimeSyncStatus.set(TimeSyncRecord(1L, TimeSource.PHONE), k) } }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))
        assertEquals(keys.toSet(), TimeSyncStatus.byWatch.value.keys.filter { it.startsWith("watch-") }.toSet())
    }
}
