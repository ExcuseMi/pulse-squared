package io.github.excusemi.pulsesquared.plugin.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The watches as the context says them: what a plugin reads instead of the app's getters. */
class EventContextWatchesTest {
    private val gbx = WatchId("G")
    private val ocw = WatchId("O")
    private var v = 0L

    private fun e(w: WatchId, name: String, value: Any, kind: EventKind) =
        ContextEntry(ContextScope.WATCH, w, name, EventValue(value), kind, "e${++v}", v, 100L * v)

    private val ctx = EventContext(
        10,
        listOf(
            e(gbx, ContextNames.PAIRED, true, EventKind.WATCH_INFO_CHANGED),
            e(gbx, ContextNames.NAME, "CASIO GBX-H5600", EventKind.WATCH_INFO_CHANGED),
            e(gbx, ContextNames.CAPABILITIES, "BATTERY,NOT_A_CAPABILITY,STEPS", EventKind.WATCH_INFO_CHANGED),
            e(gbx, ContextNames.MODEL, "GBX-H5600-1", EventKind.WATCH_MODEL_CHANGED),
            e(gbx, ContextNames.CONNECTED, false, EventKind.WATCH_CONNECTION_CHANGED),
            e(gbx, "health.steps_today", 6420L, EventKind.WATCH_VALUES_CHANGED),
            e(gbx, ContextNames.setting("watch_face"), "Tide", EventKind.WATCH_SETTING_CHANGED),
            e(ocw, ContextNames.PAIRED, false, EventKind.WATCH_INFO_CHANGED),
            e(ocw, ContextNames.CONNECTED, false, EventKind.WATCH_CONNECTION_CHANGED),
        ),
    )

    @Test fun aPairedWatchIsItsInfoAndConnection() {
        assertEquals(
            listOf(PairedWatch(gbx, "CASIO GBX-H5600", setOf(Capability.BATTERY, Capability.STEPS), false, "GBX-H5600-1")),
            ctx.pairedWatches(),
        )
        assertNull("not paired", ctx.pairedWatch(ocw))
        assertNull(ctx.connectedWatch())
        assertEquals("connected last among the paired", gbx, ctx.currentWatch())
        assertEquals("CASIO GBX-H5600", ctx.watchName(gbx))
    }

    @Test fun valuesAndSettingsAreTheirOwnKinds() {
        assertEquals(mapOf("health.steps_today" to 6420L), ctx.values(gbx).values)
        assertEquals(600L, ctx.values(gbx).readAtMillis["health.steps_today"])
        assertEquals(mapOf("watch_face" to "Tide"), ctx.settings(gbx).values)
        assertEquals(700L, ctx.settings(gbx).readAtMillis)
        assertEquals(emptyMap<String, Any?>(), ctx.values(ocw).values)
        assertNull(ctx.settings(ocw).readAtMillis)
    }

    @Test fun theConnectedOneIsCurrent() {
        val on = EventContext(11, ctx.entries.map { if (it.watch == gbx && it.name == ContextNames.CONNECTED) it.copy(value = EventValue(true)) else it })
        assertEquals(gbx, on.connectedWatch())
        assertEquals(gbx, on.currentWatch())
        assertEquals(true, on.pairedWatch(gbx)?.connected)
    }

    /** A list is JSON text in an event; a list value of the catalogue comes back as a list. */
    @Test fun aListValueIsAListAgain() {
        val c = EventContext.of(
            listOf(PairedWatch(gbx, "G", emptySet(), true)),
            mapOf(gbx to mapOf("health.steps_by_hour" to listOf(0, 12.5, null, 120), "health.note" to "[not a list]", "health.n" to 3)),
        )
        assertEquals("[0,12.5,null,120]", c.values(gbx)["health.steps_by_hour"])
        val catalog = listOf(ValueInfo("health.steps_by_hour", "", DataUse.STEPS, ValueType.LIST), ValueInfo("health.note", "", DataUse.STEPS, ValueType.LIST))
        val typed = c.values(gbx, catalog)
        assertEquals(listOf(0L, 12.5, null, 120L), typed["health.steps_by_hour"])
        assertEquals("text that is no list stays", "[not a list]", typed["health.note"])
        assertEquals(3L, typed["health.n"])
        assertEquals(emptyList<Any?>(), EventContext.flatList("[]"))
    }

    /** What a host would build from the state events: the same watches back, values as an event holds them. */
    @Test fun aContextOfWatchesGivesThemBack() {
        val pw = PairedWatch(gbx, "CASIO GBX-H5600", setOf(Capability.BATTERY), connected = true, model = "GBX-H5600-1")
        val c = EventContext.of(listOf(pw), mapOf(gbx to mapOf("watch.battery" to 80, "watch.temperature" to 21.0)), mapOf(gbx to mapOf("auto_light" to true)))
        assertEquals(listOf(pw), c.pairedWatches())
        assertEquals(mapOf("watch.battery" to 80L, "watch.temperature" to 21L), c.values(gbx).values)
        assertEquals(mapOf("auto_light" to true), c.settings(gbx).values)
    }
}
