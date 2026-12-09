package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.catalog.SettingQueue
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WaitingStore
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.data.repository.Watches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H2
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watch.WatchStore
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Review item 2: a change made on A's page that waits for A's transfer is written to A, also when the person opens B
 * before the transfer ends (the setting list and the alarm list alike); before, it went to B and was dropped from A's
 * queue as written.
 */
@RunWith(RobolectricTestRunner::class)
class R02WaitingChangeKeepsItsWatchTest {
    private lateinit var w: TwoWatches

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    @Before fun setUp() {
        w = TwoWatches(H1, H2)
        // Noon: outside the night window whatever the hour the tests run (the person's waiting change is held at night).
        io.github.excusemi.pulsesquared.utils.NightGuard.clock = { java.time.LocalTime.NOON }
    }

    @After fun tearDown() {
        io.github.excusemi.pulsesquared.utils.NightGuard.reset()
        w.close()
    }

    @Test fun aWaitingTapOfAIsWrittenToAAfterBIsOpened() {
        val scope = TestScope(w.clock.dispatcher)
        val a = H1.address
        val b = H2.address
        w.connect(a)
        w.connect(b)
        var busy = true
        val wrote = mutableListOf<Pair<String, String?>>()
        val queue = SettingQueue(
            WaitingStore(WatchStore(Mem())), read = { emptyMap() },
            write = { s, _ -> wrote += s.id to Watches.actingAddress(); WriteOutcome.Done },
            watch = { OpenedWatch.address.value?.let(WatchIds::of).orEmpty() },
            connected = { true }, busy = { busy }, scope = scope, log = {}, refused = {},
        )
        queue.register("alarms", SettingQueue.Value { wrote += "alarms" to Watches.actingAddress(); WriteOutcome.Done })
        val light = SettingsCatalog.find("auto_light")!!
        w.focus(a)
        runBlocking {
            assertEquals(WriteOutcome.Waiting, queue.change(light, true, was = false))
            assertEquals(WriteOutcome.Waiting, queue.changeValue("alarms", "[]", null))
        }
        // The person opens B; A's transfer ends.
        w.focus(b)
        busy = false
        w.clock.advance(SettingQueue.STEP_MS)
        scope.testScheduler.advanceUntilIdle()
        assertEquals(listOf("auto_light" to a, "alarms" to a), wrote)
        assertTrue(queue.of(WatchIds.of(a)).isEmpty())
    }
}
