package io.github.excusemi.pulsesquared.catalog

import io.github.excusemi.pulsesquared.ui.alarms.WatchAlarms
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchKeys
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.avmedia.gshockapi.model.Alarm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The alarm list joins the setting queue: it waits for a watch that is away and goes out at its next connection. */
class SettingQueueValueTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val watch = WatchKeys.of("AA:AA:AA:AA:AA:03")
    private val kv = Mem()
    private var connected = false
    private val written = mutableListOf<List<Alarm>>()
    private var answer: () -> WriteOutcome = { WriteOutcome.Done }
    private val logs = mutableListOf<String>()

    private val before = listOf(Alarm(7, 0, true), Alarm(8, 0, false))
    private val after = listOf(Alarm(6, 30, true), Alarm(8, 0, false))

    private fun TestScope.queue() = SettingQueue(
        WaitingStore(WatchStore(kv)), read = { emptyMap() }, write = { _, _ -> error("no setting") },
        watch = { watch }, connected = { connected }, busy = { false }, scope = backgroundScope, log = { logs += it }, refused = { logs += it },
    ).also { q ->
        q.register(WatchAlarms.QUEUE_ID, SettingQueue.Value { v -> written += WatchAlarms.decode(v as String)!!; answer() })
    }

    @Test fun theAlarmsWaitForAWatchThatIsAwayAndSurviveARestart() = runTest {
        val q = queue()
        assertEquals(WriteOutcome.Waiting, q.changeValue(WatchAlarms.QUEUE_ID, WatchAlarms.encode(after), WatchAlarms.encode(before)))
        assertEquals(emptyList<List<Alarm>>(), written)
        assertEquals(after, WatchAlarms.decode(queue().of()[WatchAlarms.QUEUE_ID]?.value as String))
        assertTrue(logs.single().contains("watch_alarms waits for the watch"))
    }

    @Test fun theLastListGoesOutAtTheNextConnection() = runTest {
        val q = queue()
        q.changeValue(WatchAlarms.QUEUE_ID, WatchAlarms.encode(before.map { it.copy(enabled = false) }), WatchAlarms.encode(before))
        q.changeValue(WatchAlarms.QUEUE_ID, WatchAlarms.encode(after), WatchAlarms.encode(before))
        connected = true
        q.send()
        assertEquals(listOf(after), written)
        assertEquals(emptyMap<String, Waiting>(), q.of())
        assertTrue(logs.any { it == "Settings: watch_alarms written after reconnect [$watch]" })
    }

    @Test fun aLinkFailureKeepsItARefusalDropsIt() = runTest {
        val q = queue()
        q.changeValue(WatchAlarms.QUEUE_ID, WatchAlarms.encode(after), null)
        connected = true
        answer = { WriteOutcome.Failed(SettingReasons.WRITE_FAILED) }
        q.send()
        assertTrue(WatchAlarms.QUEUE_ID in q.of())
        answer = { WriteOutcome.Failed(SettingReasons.NOT_TAKEN_BY_WATCH) }
        q.send()
        assertEquals(emptyMap<String, Waiting>(), q.of())
    }

    @Test fun aConnectedWatchIsWrittenAtOnce() = runTest {
        connected = true
        val q = queue()
        assertEquals(WriteOutcome.Done, q.changeValue(WatchAlarms.QUEUE_ID, WatchAlarms.encode(after), null))
        assertEquals(listOf(after), written)
        assertEquals(emptyMap<String, Waiting>(), q.of())
    }

    @Test fun anUnknownValueIsNotTaken() = runTest {
        assertEquals(WriteOutcome.Failed(SettingReasons.UNKNOWN_SETTING), queue().changeValue("nothing", "x", null))
    }

    @Test fun theListKeepsItsNames() {
        val named = listOf(Alarm(6, 0, true, name = "Run"), Alarm(7, 15, false, hasHourlyChime = true))
        assertEquals(named, WatchAlarms.decode(WatchAlarms.encode(named)))
    }
}
