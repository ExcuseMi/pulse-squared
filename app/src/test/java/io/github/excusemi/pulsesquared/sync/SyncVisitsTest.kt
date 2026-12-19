package io.github.excusemi.pulsesquared.sync

import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.WatchRoles
import io.github.excusemi.pulsesquared.session.WatchRoles.Role
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A sync watch's visit: health read, waiting writes, let go; logged from start to end. And the roles. */
@OptIn(ExperimentalCoroutinesApi::class)
class SyncVisitsTest {
    private val b = "BB:00:00:00:00:02"
    private val log = mutableListOf<String>()

    @Before fun setUp() {
        SyncVisits.resetForTest()
        WatchRoles.resetForTest()
        KeepConnected.resetForTest()
    }

    @After fun tearDown() = setUp()

    private class FakeSteps(var up: Boolean = true, val health: suspend () -> String = { "812 steps today" }) : SyncVisits.Steps {
        val calls = mutableListOf<String>()
        override suspend fun health(): String = health.invoke().also { calls += "health" }
        override suspend fun settings(): String = "1 of 1 waiting changes written".also { calls += "settings" }
        override fun letGo(reason: String) { calls += "let go: $reason" }
        override fun connected(): Boolean = up
    }

    @Test fun aVisitReadsWritesAndLetsGoAndLogsEachStep() = runTest {
        val steps = FakeSteps()
        assertEquals("done", SyncVisits.run(b, "GW-B5600", steps, { log += it }, now = { 1_000L }))
        assertEquals(listOf("health", "settings", "let go: sync visit done"), steps.calls)
        assertEquals(
            listOf(
                "Sync visit: GW-B5600 started by its automatic time adjustment; its time as the link's setup decided",
                "Sync visit: GW-B5600 battery: not read",
                "Sync visit: GW-B5600 health read: 812 steps today",
                "Sync visit: GW-B5600 settings: 1 of 1 waiting changes written",
                "Sync visit: GW-B5600 ended (done)",
            ),
            log,
        )
    }

    @Test fun aQuietNightVisitReadsTheLifeLogOnly() = runTest {
        val steps = object : SyncVisits.Steps {
            val calls = mutableListOf<String>()
            override suspend fun battery(): String = "80 %".also { calls += "battery" }
            override suspend fun health(): String = "all".also { calls += "health" }
            override fun quietNight(): Boolean = true
            override suspend fun lifeLog(): String = "812 steps today".also { calls += "lifelog" }
            override suspend fun settings(): String = "nothing waiting".also { calls += "settings" }
            override fun letGo(reason: String) { calls += "let go" }
            override fun connected(): Boolean = true
        }
        SyncVisits.run(b, "GW-B5600", steps, { log += it }, now = { 1_000L })
        assertEquals(listOf("lifelog", "settings", "let go"), steps.calls)
        assertEquals("Sync visit: GW-B5600 battery: not read in the quiet night", log[1])
        assertEquals("Sync visit: GW-B5600 health read (the quiet night, the LifeLog only): 812 steps today", log[2])
    }

    @Test fun aVisitNamesTheWatchNeverItsAddress() = runTest {
        SyncVisits.run(b, b, FakeSteps(), { log += it }, now = { 1_000L })
        assertTrue(log.toString(), log.none { b in it })
        assertTrue(log.first(), log.first().startsWith("Sync visit: watch ..00:02 started"))
    }

    @Test fun aDropAfterTheReadEndsTheVisitWithoutWrites() = runTest {
        val steps = FakeSteps(up = false)
        assertEquals("the link dropped", SyncVisits.run(b, "GW-B5600", steps, { log += it }))
        assertEquals(listOf("health"), steps.calls)
        assertTrue(log.last().endsWith("ended (the link dropped)"))
    }

    @Test fun aFailedReadIsLoggedAndTheVisitGoesOn() = runTest {
        val steps = FakeSteps(health = { error("no answer") })
        SyncVisits.run(b, "GW-B5600", steps, { log += it })
        assertTrue(log[2], log[2].endsWith("health read: failed (no answer)"))
        assertEquals(listOf("settings", "let go: sync visit done"), steps.calls)
    }

    @Test fun aVisitThatHangsEndsAtItsLimit() = runTest {
        val steps = FakeSteps(health = { CompletableDeferred<String>().await() })
        val reason = SyncVisits.run(b, "GW-B5600", steps, { log += it })
        assertEquals("timed out after 4 min", reason)
        assertEquals(listOf("let go: sync visit timed out after 4 min"), steps.calls)
    }

    @Test fun aWatchVisitsAgainOnlyAfterTheFlickerGuard() = runTest {
        SyncVisits.run(b, "GW-B5600", FakeSteps(), { }, now = { 1_000L })
        assertFalse(SyncVisits.due(b, 1_000L + SyncVisits.FLICKER_MS - 1))
        assertTrue(SyncVisits.due(b, 1_000L + SyncVisits.FLICKER_MS))
        assertTrue(SyncVisits.due("CC:00:00:00:00:03", 1_000L))
    }

    @Test fun theRoleFollowsWhatTheModelCanDo() {
        val names = mapOf(b to "CASIO GW-B5600", "AA:00:00:00:00:01" to "CASIO GBX-H5600", "CC:00:00:00:00:03" to "CASIO GBX-H5600")
        WatchRoles.nameOf = { names[it.uppercase()] }
        assertEquals(Role.SYNC_WHEN_NEARBY to WatchRoles.Why.CAPABILITY, WatchRoles.decide(b))
        assertEquals(Role.ALWAYS_CONNECTED to WatchRoles.Why.DEFAULT, WatchRoles.decide("AA:00:00:00:00:01"))
        WatchRoles.resetForTest(b to Role.ALWAYS_CONNECTED, "CC:00:00:00:00:03" to Role.SYNC_WHEN_NEARBY)
        WatchRoles.nameOf = { names[it.uppercase()] }
        assertEquals("a short-link watch is never kept, whatever was chosen", Role.SYNC_WHEN_NEARBY, WatchRoles.of(b))
        assertEquals("a capable watch may be chosen sync only", Role.SYNC_WHEN_NEARBY to WatchRoles.Why.CHOICE, WatchRoles.decide("CC:00:00:00:00:03"))
        assertEquals("connects when the watch asks (its model connects briefly and lets go)", WatchRoles.describe(b))
        assertFalse(WatchRoles.canBeKept(b))
        assertTrue(WatchRoles.canBeKept("AA:00:00:00:00:01"))
    }

    @Test fun aChosenSyncWatchDoesNotKeepItsLink() {
        KeepConnected.resetForTest("AA:00:00:00:00:01", b)
        WatchRoles.resetForTest(b to Role.SYNC_WHEN_NEARBY)
        WatchRoles.nameOf = { "CASIO GBX-H5600" }
        assertTrue(WatchRoles.isSync(b))
        assertFalse("a sync watch does not keep its link", KeepConnected.holds(b))
        assertTrue("a kept watch that can stay connected is always connected", KeepConnected.holds("AA:00:00:00:00:01"))
    }
}
