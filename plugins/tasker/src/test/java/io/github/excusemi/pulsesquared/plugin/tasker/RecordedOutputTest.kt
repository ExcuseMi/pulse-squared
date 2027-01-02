package io.github.excusemi.pulsesquared.plugin.tasker

import kotlinx.coroutines.test.runTest
import io.github.excusemi.pulsesquared.plugin.api.ConnectionKind
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.ValueCause
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * What Tasker gets from two watches: the events with their variables, the answers to every state, and the watch each
 * action goes to, compared with src/test/resources/recorded/tasker.txt. The recording was made with the plugin reading
 * the app's state through the old getters; reading the same state from the context must give exactly the same.
 * Since 0.1.533 an answer to a state leaves out the watch's id; the rest is as it was. UPDATE_GOLDEN=1 writes it anew.
 */
class RecordedOutputTest {
    private class Recorded : Signals {
        val events = mutableListOf<Fired>()
        var states = 0
        override fun started(host: PluginHost) {}
        override fun stopped() {}
        override fun event(fired: Fired) { events += fired }
        override fun stateChanged() { states++ }
    }

    private val host = FakeHost()
    private val a = host.addWatch("AA:01", "CASIO GBX-H5600", connected = true)
    private val b = host.addWatch("BB:02", "CASIO GW-B5600", connected = false)
    private val out = Recorded()
    private val plugin = TaskerPlugin(out)
    private val lines = mutableListOf<String>()

    init {
        host.values[a] = mapOf(ValueKeys.BATTERY to 15L, ValueKeys.HR to 72.0, ValueKeys.STEPS to 9_800L, ValueKeys.STEP_GOAL to 10_000L)
        host.values[b] = mapOf(ValueKeys.BATTERY to 60L, ValueKeys.STEPS to 1_200L)
    }

    private fun states(step: String) {
        lines += "## states: $step"
        val choices = listOf(WatchChoice.Connected, WatchChoice.Specific(a, "a"), WatchChoice.Specific(b, "b"), WatchChoice.Specific(WatchId("ZZ:99"), "z"))
        for (k in EventKind.states) for (c in choices) for (t in listOf(null, 20L, 100L)) {
            val r = States.query(EventConfig(k, c, t, state = true), host.state(), host.valueCatalog())
            lines += "${k.id} ${c.label()} $t -> ${r.holds} ${r.variables.toSortedMap()}"
        }
    }

    private suspend fun actions(step: String) {
        lines += "## actions: $step"
        val runner = ActionRunner(host)
        for (c in listOf(WatchChoice.Connected, WatchChoice.Specific(a, "a"), WatchChoice.Specific(b, "b"), WatchChoice.Specific(WatchId("ZZ:99"), "z"))) {
            val o = runner.run(ActionConfig(ActionKind.NOTIFY, c, "Door"))
            lines += "${c.label()} -> ${host.notified.lastOrNull()?.first} ${o.variables.toSortedMap()}"
        }
    }

    @Test fun twoWatchesGiveTaskerWhatTheyAlwaysGave() = runTest {
        plugin.activate(host)
        states("start")
        actions("start")

        plugin.onEvent(WatchEvent.ButtonPressed(a, Instant.parse("2026-11-24T10:15:00Z")))
        plugin.onEvent(WatchEvent.ValuesUpdated(a, WatchValues(a, mapOf(ValueKeys.HR to 140L, ValueKeys.STEPS to 10_100L, ValueKeys.BATTERY to 14L)), ValueCause.CONNECTION))
        host.values[a] = mapOf(ValueKeys.BATTERY to 14L, ValueKeys.HR to 140L, ValueKeys.STEPS to 10_100L, ValueKeys.STEP_GOAL to 10_000L)
        states("new values")

        host.paired[0] = host.paired[0].copy(connected = false)
        plugin.onEvent(WatchEvent.Disconnected(a))
        host.paired[1] = host.paired[1].copy(connected = true)
        plugin.onEvent(WatchEvent.Connected(b, ConnectionKind.USER))
        states("the other watch connected")
        actions("the other watch connected")

        lines += "## events"
        // The press time is in the phone's zone: its key only, so the recording is the same on every machine.
        out.events.forEach { e -> lines += e.data.mapValues { (k, v) -> if (k == Vars.TIME) "(time)" else v }.toSortedMap().toString() }
        lines += "state changes ${out.states}"

        val actual = lines.joinToString("\n") + "\n"
        val file = java.io.File("src/test/resources/recorded/tasker.txt")
        if (System.getenv("UPDATE_GOLDEN") == "1") {
            file.parentFile.mkdirs()
            file.writeText(actual)
        }
        assertTrue("missing recording $file (UPDATE_GOLDEN=1 writes it)", file.exists())
        assertEquals(file.readText(), actual)
    }
}
