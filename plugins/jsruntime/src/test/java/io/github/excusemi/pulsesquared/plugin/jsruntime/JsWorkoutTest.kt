package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The live workout events reach a JS plugin as WORKOUT_* events, only after the person approved them. */
class JsWorkoutTest {
    private val w = WatchId("gshock-aabbccddeeff")

    private fun plugin(approved: Set<String>) = StoredPlugin(
        "track", PluginFiles(mapOf(
            Manifest.FILE to """
                id: track
                name: Track
                version: 0.1.0
                spi: ${io.github.excusemi.pulsesquared.plugin.api.PluginApi.VERSION}
                permissions:
                  events: [WORKOUT_STARTED, WORKOUT_POSITION]
                  actions: [watch.notify]
            """.trimIndent(),
            "index.js" to """
                on('WORKOUT_POSITION', (e) => { watch.notify('Track', e.fields.latitude.toFixed(2) + ' ' + e.fields.paused, { reason: 'test' }); });
                on('WORKOUT_STARTED', (e) => { watch.notify('Track', 'started', { reason: 'test' }); });
            """.trimIndent(),
        )),
        on = true, approved = approved,
    )

    private fun run(approved: Set<String>): List<String> = runBlocking {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(plugin(approved))
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.activate(host)
        rt.onEvent(WatchEvent.WorkoutStarted(w, Instant.EPOCH))
        rt.onEvent(WatchEvent.WorkoutPosition(w, Instant.ofEpochMilli(5_000), 47.054, -30.02, 6.0, paused = true))
        host.writes.map { (it.what as WatchNotification).text }
    }

    @Test fun approvedTheyArrive() {
        assertEquals(listOf("started", "47.05 true"), run(setOf("event:WORKOUT_STARTED", "event:WORKOUT_POSITION", "watch.notify")))
    }

    @Test fun notApprovedNothingArrives() {
        assertEquals(listOf("started"), run(setOf("event:WORKOUT_STARTED", "watch.notify")))
        assertTrue(run(setOf("watch.notify")).isEmpty())
    }

    @Test fun theManifestAsksThemAsEventsTheRuntimeDeclaresTheLocation() {
        val m = (ManifestParser.parse("""
            id: t
            name: T
            version: 0.1.0
            spi: ${io.github.excusemi.pulsesquared.plugin.api.PluginApi.VERSION}
            permissions:
              events: [WORKOUT_STOPPED]
        """.trimIndent()) as ManifestResult.Ok).manifest
        assertEquals(listOf(Manifest.EVENT_PREFIX + "WORKOUT_STOPPED"), m.permissions)
        assertTrue(DataUse.WORKOUT_LOCATION in JsRuntimePlugin(QuickJsEngine()) { 0L }.access.reads)
        val (kind, json) = JsWorkout.event(WatchEvent.WorkoutPosition(w, Instant.ofEpochMilli(7L), 1.0, 2.0), 1)!!
        assertEquals("WORKOUT_POSITION", kind)
        assertTrue(json, json.contains("\"latitude\":1.0") && json.contains("\"time\":7") && !json.contains("accuracy"))
    }
}
