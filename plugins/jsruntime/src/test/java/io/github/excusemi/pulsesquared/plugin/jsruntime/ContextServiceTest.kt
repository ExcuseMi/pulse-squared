package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.ValueInfo
import io.github.excusemi.pulsesquared.plugin.api.ValueType
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** context(): paired watches for every plugin that asks, values only of the approved kinds, the runtime's needs. */
class ContextServiceTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val press = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )
    private val catalog = listOf(
        ValueInfo("watch.battery", "battery", DataUse.BATTERY_AND_TEMPERATURE, ValueType.WHOLE, "%"),
        ValueInfo("health.steps_today", "steps", DataUse.STEPS, ValueType.WHOLE, "steps"),
        ValueInfo("health.hr_rest", "resting", DataUse.HEART_RATE, ValueType.WHOLE, "bpm"),
        ValueInfo("phone.location", "location", DataUse.PHONE_LOCATION, ValueType.MAP, null),
    )

    private fun plugin(reads: String, approved: Set<String>) = StoredPlugin(
        "reader",
        PluginFiles(
            mapOf(
                Manifest.FILE to "id: reader\nname: Reader\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_BUTTON_PRESSED]\n  reads: [$reads]\n",
                "index.js" to "on('WATCH_BUTTON_PRESSED', () => { try { log(JSON.stringify(context())); } catch (e) { log(e.message); } });",
            ),
        ),
        on = true, approved = setOf("event:WATCH_BUTTON_PRESSED") + approved,
    )

    private fun run(p: StoredPlugin, settings: Map<String, Any?> = emptyMap()): Pair<List<String>, FakeHost> = runBlocking {
        val host = FakeHost()
        host.catalogNow = catalog
        host.contextNow = EventContext.of(
            listOf(PairedWatch(w, "CASIO GBX-H5600", emptySet(), connected = true, model = "GBX-H5600")),
            mapOf(w to mapOf("watch.battery" to 80, "health.steps_today" to 4321, "health.hr_rest" to 52, "phone.location" to "{\"latitude\":50.82,\"longitude\":3.37}")),
            mapOf(w to settings),
        )
        UserPluginStore(host.storage()).save(p)
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.activate(host)
        rt.onEvent(press)
        rt.views["reader"]?.runs.orEmpty().flatMap { it.lines }.filter { it.startsWith("log: ") }.map { it.removePrefix("log: ") } to host
    }

    @Test fun onlyTheApprovedKindsValuesWithTheWatchesIdentity() {
        val (logs, host) = run(plugin("BATTERY_AND_TEMPERATURE, STEPS", setOf("read:BATTERY_AND_TEMPERATURE", "read:STEPS")))
        assertEquals(
            listOf("""{"watches":[{"id":"gshock-aabbccddeeff","name":"CASIO GBX-H5600","model":"GBX-H5600","connected":true,"values":{"health.steps_today":4321,"watch.battery":80}}]}"""),
            logs,
        )
        // The host reads those values, the health log and nothing else for it.
        val needs = host.needs.last()
        assertEquals(setOf("health.steps_today", "watch.battery"), needs.values)
        assertTrue(needs.healthReads)
    }

    @Test fun watchSettingsApprovedGivesEachWatchItsSettings() {
        val (logs, host) = run(plugin("WATCH_SETTINGS", setOf("read:WATCH_SETTINGS")), mapOf("step_goal" to 8000, "hour24" to true))
        assertEquals(
            listOf("""{"watches":[{"id":"gshock-aabbccddeeff","name":"CASIO GBX-H5600","model":"GBX-H5600","connected":true,"values":{},"settings":{"hour24":true,"step_goal":8000}}]}"""),
            logs,
        )
        assertTrue(host.needs.last().settings)
    }

    @Test fun withoutWatchSettingsApprovedThereIsNoSettingsField() {
        val listed = run(plugin("STEPS, WATCH_SETTINGS", setOf("read:STEPS")), mapOf("step_goal" to 8000)).first.single()
        val other = run(plugin("STEPS", setOf("read:STEPS")), mapOf("step_goal" to 8000)).first.single()
        assertTrue(listed, !listed.contains("settings") && !other.contains("settings"))
    }

    @Test fun aKindListedButNotApprovedGivesNoValues() {
        val (logs, _) = run(plugin("BATTERY_AND_TEMPERATURE, STEPS", setOf("read:STEPS")))
        assertTrue(logs.single(), logs.single().contains("\"values\":{\"health.steps_today\":4321}"))
    }

    @Test fun nothingApprovedIsRefused() {
        val (logs, _) = run(plugin("STEPS", emptySet()))
        assertEquals(listOf("not approved: read:STEPS"), logs)
    }

    @Test fun anUnknownKindInTheManifestIsAnError() {
        val r = ManifestParser.parse("id: a\nname: A\nversion: 1\nspi: ${PluginApi.VERSION}\npermissions:\n  reads: [ACTIVITY_LOG]\n")
        assertTrue(r.toString(), r is ManifestResult.Invalid && r.toString().contains("permissions.reads"))
    }

    @Test fun theLocationOnlyWithItsOwnOkAsAnObject() {
        val (logs, _) = run(plugin("PHONE_LOCATION", setOf("read:PHONE_LOCATION")))
        assertTrue(logs.single(), logs.single().contains("\"values\":{\"phone.location\":{\"latitude\":50.82,\"longitude\":3.37}}"))
        val (others, _) = run(plugin("BATTERY_AND_TEMPERATURE", setOf("read:BATTERY_AND_TEMPERATURE")))
        assertTrue(others.single(), !others.single().contains("latitude"))
    }

    @Test fun aPluginReadingOnlyHeartRateHasTheHealthReadTimeRead() = runBlocking {
        // health.recorded_at is of STEPS in the catalog: asked for any health kind, so yesterday's values of today are left out.
        val host = FakeHost()
        host.catalogNow = catalog + ValueInfo("health.recorded_at", "read at", DataUse.STEPS, ValueType.LOCAL_DATE_TIME, null)
        UserPluginStore(host.storage()).save(plugin("HEART_RATE", setOf("read:HEART_RATE")))
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.activate(host)
        assertEquals(setOf("health.hr_rest", "health.recorded_at"), host.needs.last().values)
        assertTrue(host.needs.last().healthReads)
        rt.deactivate()
    }
}
