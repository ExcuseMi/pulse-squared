package io.github.excusemi.pulsesquared.plugin.tasker

import kotlinx.coroutines.test.runTest
import io.github.excusemi.pulsesquared.plugin.api.ConnectionKind
import io.github.excusemi.pulsesquared.plugin.api.Control
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.ValueCause
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class PluginTest {
    private class Recorded : Signals {
        var host: PluginHost? = null
        val events = mutableListOf<Fired>()
        var states = 0
        var state: EventContext? = null
        override fun started(host: PluginHost) { this.host = host }
        override fun state(context: EventContext) { state = context }
        override fun stopped() { host = null }
        override fun event(fired: Fired) { events += fired }
        override fun stateChanged() { states++ }
    }

    private val host = FakeHost()
    private val a = host.addWatch("AA:01", "CASIO GBX-H5600")
    private val out = Recorded()
    private val plugin = TaskerPlugin(out)

    @Test fun activateAsksForButtonPressesAndTheValuesItPasses() = runTest {
        plugin.activate(host)
        assertTrue(host.needs!!.buttonPress)
        assertEquals(ValueKeys.ALL, host.needs!!.values)
        assertTrue(Control.BUTTON_PRESS in plugin.access.controls)
        assertEquals(host, out.host)
        plugin.deactivate()
        assertEquals(null, out.host)
    }

    @Test fun eventsGoToTheHostsAndStateChangesAskForAQuery() = runTest {
        host.values[a] = mapOf(ValueKeys.HR to 130L)
        plugin.activate(host)
        plugin.onEvent(WatchEvent.ButtonPressed(a, Instant.parse("2026-11-24T10:15:00Z")))
        plugin.onEvent(WatchEvent.Connected(a, ConnectionKind.WATCH))
        plugin.onEvent(WatchEvent.ValuesUpdated(a, WatchValues(a, mapOf(ValueKeys.HR to 140L)), ValueCause.CONNECTION))
        assertEquals(3, out.events.size)
        assertEquals("CASIO GBX-H5600", out.events[0].variables[Vars.WATCH])
        assertTrue("seeded from the last values: 130 to 140 is no crossing",
            !EventMapper.matches(EventConfig(EventKind.HR_ABOVE, WatchChoice.Connected, 120), out.events[2]))
        assertEquals(2, out.states)
    }

    /** The receivers answer from the plugin's copy of the context: each event hands them the newest. */
    @Test fun eachEventHandsTheReceiversTheNewestState() = runTest {
        plugin.activate(host)
        assertEquals(listOf(a), out.state?.pairedWatches()?.map { it.id })
        val b = host.addWatch("BB:02", "CASIO GW-B5600", connected = false)
        host.values[b] = mapOf(ValueKeys.BATTERY to 40L)
        plugin.onEvent(WatchEvent.Connected(b, ConnectionKind.USER))
        assertEquals(listOf(a, b), out.state?.pairedWatches()?.map { it.id })
        assertEquals(40L, out.state?.values(b)?.get(ValueKeys.BATTERY))
        assertEquals("CASIO GW-B5600", out.events.single().variables[Vars.WATCH])
    }

    @Test fun noEventsAfterDeactivate() = runTest {
        plugin.activate(host)
        plugin.deactivate()
        plugin.onEvent(WatchEvent.ButtonPressed(a, Instant.EPOCH))
        assertTrue(out.events.isEmpty())
    }
}
