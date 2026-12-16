package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import io.github.excusemi.pulsesquared.runlocation.Fix
import io.github.excusemi.pulsesquared.runlocation.LiveWorkoutEvents
import io.github.excusemi.pulsesquared.runlocation.PhoneDistance
import io.mockk.mockk
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The live workout events: a start, each counted position, paused positions at most every 10 s, a stop; only to a
 * plugin that declared "location during workouts" and was built for 0.4.26 or newer.
 */
class WorkoutLocationEventsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() = scope.cancel()

    private val sent = mutableListOf<WatchEvent>()
    private val feed = LiveWorkoutEvents(watchKey = { "id-$it" }, sink = { sent += it })
    private fun fix(t: Long, lat: Double = 51.0) = Fix(t, lat, -30.0, 4f)

    @Test fun aSessionGivesStartPositionsAndStopForTheWatchById() {
        val running = PhoneDistance.State(PhoneDistance.Phase.RUNNING, "AA:BB", startedAtMs = 1_000L)
        feed.onState(running)
        feed.onState(running.copy(meters = 10))
        feed.onPosition("AA:BB", fix(2_000L))
        feed.onState(running.copy(phase = PhoneDistance.Phase.SUSPENDED))
        feed.onPausedFix("AA:BB", fix(3_000L))
        feed.onPausedFix("AA:BB", fix(8_000L))
        feed.onPausedFix("AA:BB", fix(13_000L))
        feed.onState(running.copy(phase = PhoneDistance.Phase.IDLE))
        val w = WatchId("id-AA:BB")
        assertEquals(WatchEvent.WorkoutStarted(w, Instant.ofEpochMilli(1_000L)), sent.first())
        assertEquals(WatchEvent.WorkoutPosition(w, Instant.ofEpochMilli(2_000L), 51.0, -30.0, 4.0, paused = false), sent[1])
        val paused = sent.filterIsInstance<WatchEvent.WorkoutPosition>().filter { it.paused }
        assertEquals("one every 10 s while paused", listOf(3_000L, 13_000L), paused.map { it.time.toEpochMilli() })
        assertTrue(sent.last() is WatchEvent.WorkoutStopped)
        assertEquals(1, sent.count { it is WatchEvent.WorkoutStarted })
        assertEquals(1, sent.count { it is WatchEvent.WorkoutStopped })
    }

    @Test fun aNewSessionStopsTheOldOneFirst() {
        feed.onState(PhoneDistance.State(PhoneDistance.Phase.RUNNING, "A", startedAtMs = 1L))
        feed.onState(PhoneDistance.State(PhoneDistance.Phase.RUNNING, "A", startedAtMs = 2L))
        assertEquals(listOf("WorkoutStarted", "WorkoutStopped", "WorkoutStarted"), sent.map { it.javaClass.simpleName })
    }

    @Test fun onlyAPluginThatNamesTheLocationGetsThem() {
        val pos = WatchEvent.WorkoutPosition(WatchId("w"), Instant.EPOCH, 51.0, -30.0)
        assertNull(AccessGuard.event(PluginAccess(reads = DataUse.ALL + DataUse.ROUTES), { null }, pos))
        assertEquals(pos, AccessGuard.event(PluginAccess(reads = setOf(DataUse.WORKOUT_LOCATION)), { null }, pos))
        assertEquals("0.4.26", AccessGuard.since(pos))
        assertTrue(DataUse.WORKOUT_LOCATION !in DataUse.ALL)
    }

    private class P(override val id: String, override val access: PluginAccess, override val apiVersion: String = PluginApi.VERSION) : WatchPlugin {
        override val name get() = id
        override val version = "1"
        val seen: MutableList<WatchEvent> = CopyOnWriteArrayList()
        override suspend fun activate(host: PluginHost) {}
        override suspend fun deactivate() {}
        override suspend fun onEvent(event: WatchEvent) { seen += event }
    }

    @Test fun theRuntimeDeliversThemPerPermissionAndVersion() = runBlocking {
        val granted = P("granted", PluginAccess(reads = setOf(DataUse.WORKOUT_LOCATION)))
        val other = P("other", PluginAccess(reads = setOf(DataUse.WORKOUTS, DataUse.ROUTES)))
        val old = P("old", PluginAccess(reads = setOf(DataUse.WORKOUT_LOCATION)), apiVersion = "0.4.25")
        val rt = PluginRuntime(scope, hostFor = { mockk(relaxed = true) }, log = { _, _ -> })
        rt.register(listOf(granted, other, old))
        listOf("granted", "other").forEach { assertTrue(rt.activate(it)) }
        assertFalse("an older interface does not load", rt.activate("old"))
        val e = WatchEvent.WorkoutStarted(WatchId("w"), Instant.EPOCH)
        assertEquals(listOf("granted"), rt.dispatchAndWait(e, 5_000))
        assertEquals(listOf<WatchEvent>(e), granted.seen.toList())
        assertTrue(other.seen.isEmpty())
        assertTrue(old.seen.isEmpty())
    }
}
