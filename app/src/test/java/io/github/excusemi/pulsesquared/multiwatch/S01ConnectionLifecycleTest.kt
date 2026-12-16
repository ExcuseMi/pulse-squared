package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G2
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H2
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Kind
import io.github.excusemi.pulsesquared.pairing.CompanionDeviceCoordinator.Appeared
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.LinkKeeper
import io.github.excusemi.pulsesquared.session.LinkRedial
import io.github.excusemi.pulsesquared.session.LinkState
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.WatchRoles
import io.github.excusemi.pulsesquared.sync.SyncVisits
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Section 1 of the matrix: the connection lifecycle per role and per combination (C1 one H .. C5 G+G). */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class S01ConnectionLifecycleTest {
    private var w: TwoWatches? = null

    @After fun tearDown() { w?.close() }

    private fun watches(vararg specs: TwoWatches.Spec): TwoWatches {
        w?.close()
        return TwoWatches(*specs).also { w = it }
    }

    /** Each watch as it comes in the field: an H by presence, a G when it asks. */
    private fun TwoWatches.arrive(spec: TwoWatches.Spec) =
        if (spec.sync) presence.watchAsks(spec.address) else presence.appeared(spec.address)

    @Test fun l1_eachCombinationOneSessionPerWatchItsRoleByModelAndTheFirstAlwaysConnectedFocused() {
        val combos = mapOf("C1" to listOf(H1), "C2" to listOf(G1), "C3" to listOf(H1, G1), "C4" to listOf(H1, H2), "C5" to listOf(G1, G2))
        for ((name, specs) in combos) {
            val t = watches(*specs.toTypedArray())
            specs.forEach { assertEquals(name, if (it.sync) Appeared.VISIT else Appeared.CONNECT, t.arrive(it)) }
            assertEquals(name, specs.map { it.address }.toSet(), t.sessions.sessions.value.keys)
            specs.forEach { s ->
                assertTrue("$name ${s.label} ready", t.sessions.sessions.value.getValue(s.address).state.value.phase is SessionPhase.Ready)
                assertEquals("$name ${s.label} role", if (s.sync) WatchRoles.Role.SYNC_WHEN_NEARBY else WatchRoles.Role.ALWAYS_CONNECTED, WatchRoles.of(s.address))
            }
            val first = specs.firstOrNull { !it.sync }
            // A watch that connects when it asks is never focused by itself (only when the person opens it).
            assertSame(name, first?.let { t.sessions.sessions.value[it.address] }, t.sessions.currentSession.value)
            assertEquals(name, specs.filter { !it.sync }.map { it.address }.toSet(), PerWatch.live())
        }
    }

    @Test fun l2_whenBDropsAsSessionQueueAndHolderStayAndOnlyBRedials() {
        for (b in listOf(H2, G1)) {
            val t = watches(H1, b)
            t.connect(H1.address)
            t.connect(b.address)
            LinkKeeper.markUpForTest(H1.address)
            LinkKeeper.markUpForTest(b.address)
            val sa = t.sessions.sessions.value.getValue(H1.address)
            t.drop(b.address)
            assertTrue(sa.isActive)
            assertEquals(LinkState.UP, sa.state.value.link)
            assertSame(sa, t.sessions.currentSession.value)
            assertEquals(setOf(H1.address), PerWatch.live())
            // The foreground holder stays for A, the kept watch still up.
            assertEquals(H1.address, LinkKeeper.otherHeld(b.address))
            // B: a kept H waits and redials by itself; a G never redials (its next visit is when it asks).
            val bSession = t.sessions.sessions.value.getValue(b.address)
            if (b.sync) {
                assertFalse("a sync watch's session ends with its link", bSession.isActive)
                assertFalse(KeepConnected.holds(b.address))
            } else {
                assertEquals(LinkState.RECONNECTING, bSession.state.value.link)
                assertTrue(LinkRedial.startsOnDrop(KeepConnected.holds(b.address), LinkKeeper.intendedRecently(b.address)))
            }
            assertTrue("A was never let go", t.recorder.of(Kind.LET_GO).none { it.watch == "H1" })
        }
    }

    @Test fun l3_aReconnectsWhileBStaysNoSecondSessionNoActionsAgain() {
        val t = watches(H1, H2).withActionRunner()
        val sa = t.connect(H1.address)
        t.connect(H2.address)
        val before = t.recorder.of(Kind.ACTION).count { it.watch == "H1" }
        t.drop(H1.address)
        val again = t.connect(H1.address)
        assertSame("the same session waits across the drop", sa, again)
        assertEquals(setOf(H1.address, H2.address), t.sessions.sessions.value.keys)
        assertEquals("no action is replayed at the link's return", before, t.recorder.of(Kind.ACTION).count { it.watch == "H1" })
        assertEquals(1, t.recorder.of(Kind.PLUGIN).count { it.watch == "H1" && it.what == "values" })
        assertTrue(t.sessions.sessions.value.getValue(H2.address).isActive)
    }

    @Test fun l4_letGoOfAEndsOnlyAAndBsRealDropTenSecondsLaterCounts() {
        val t = watches(H1, H2)
        t.connect(H1.address)
        val sb = t.connect(H2.address)
        t.sessions.letGo(H1.address, "test")
        assertFalse(t.sessions.sessions.value.getValue(H1.address).isActive)
        assertTrue(sb.isActive)
        assertEquals(listOf("H1"), t.recorder.of(Kind.LET_GO).map { it.watch })
        t.clock.advance(10_000)
        assertTrue(LinkKeeper.intendedRecently(H1.address))
        t.drop(H2.address)
        assertFalse("B's drop is not A's let-go", LinkKeeper.intendedRecently(H2.address))
        assertTrue(LinkRedial.startsOnDrop(KeepConnected.holds(H2.address), LinkKeeper.intendedRecently(H2.address)))
    }

    @Test fun l5_removingAConnectedAEndsItAndTheFocusMovesToB() {
        val t = watches(H1, H2)
        t.connect(H1.address)
        val sb = t.connect(H2.address)
        OpenedWatch.open(H1.address)
        // What the Devices page does when A is removed.
        t.sessions.removed(H1.address)
        OpenedWatch.removed(H1.address)
        assertNull(OpenedWatch.address.value)
        assertFalse(t.sessions.sessions.value.getValue(H1.address).isActive)
        assertSame("the screens show B", sb, t.sessions.currentSession.value)
        assertTrue(sb.isActive)
        assertEquals(listOf("H1"), t.recorder.of(Kind.LET_GO).map { it.watch })
        val vm = File("src/main/java/io/github/excusemi/pulsesquared/ui/devices/DevicesViewModel.kt").readText()
        val disassociate = vm.substringAfter("fun disassociate(").substringBefore("\n    }\n")
        assertTrue("the Devices page lets the removed watch go", "sessionManager.removed(address)" in disassociate)
    }

    /**
     * Removing a watch keeps its data (its waiting changes, notification list, rules and stores), so the
     * same watch paired again has it all back. Removal lets the watch go and touches nothing of another watch.
     */
    @Test fun l5_removingAWatchLetsItGoKeepsItsDataAndPairedAgainHasItBack() = runBlocking {
        val t = watches(H1, H2)
        t.connect(H1.address)
        val sb = t.connect(H2.address)
        val kv = Mem()
        val store = io.github.excusemi.pulsesquared.watch.WatchStore(kv)
        val queue = io.github.excusemi.pulsesquared.catalog.SettingQueue(
            io.github.excusemi.pulsesquared.catalog.WaitingStore(store), read = { emptyMap() },
            write = { _, _ -> io.github.excusemi.pulsesquared.catalog.WriteOutcome.Done },
            watch = { H1.key }, connected = { false }, busy = { false }, scope = this, log = {}, refused = {},
        )
        val autoLight = io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find("auto_light")!!
        val rules = io.github.excusemi.pulsesquared.conditions.WhenStore(store)
        val feature = io.github.excusemi.pulsesquared.conditions.WhenFeature.entries.first()
        val seen = io.github.excusemi.pulsesquared.watch.LastSeenStore(store)
        // Each watch's own data: a waiting change, a kept value, a rule, a last-seen point.
        for ((spec, v) in listOf(H1 to "01", H2 to "02")) {
            queue.keepFor(spec.key, autoLight, true)
            store.put(spec.key, "raw.0x13", v)
            rules.saveChoice(spec.key, feature, io.github.excusemi.pulsesquared.conditions.WhenChoice(on = true, preset = null))
            seen.add(spec.key, io.github.excusemi.pulsesquared.watch.LastSeenPoint(if (spec == H1) 1_000L else 2_000L))
        }
        val before = kv.m.toMap()
        OpenedWatch.open(H2.address)

        // What the Devices page does when H2 (B) is removed.
        t.sessions.removed(H2.address)
        OpenedWatch.removed(H2.address)
        assertFalse("B is let go", sb.isActive)
        assertEquals(listOf("H2"), t.recorder.of(Kind.LET_GO).map { it.watch })
        assertTrue("A stays connected", t.sessions.sessions.value.getValue(H1.address).isActive)
        assertEquals("nothing of A's or B's is deleted", before, kv.m)
        assertEquals("01", store.get(H1.key, "raw.0x13")?.value)
        assertEquals(1_000L, seen.last(H1.key)?.atMs)
        assertEquals(true, queue.of(H1.key)["auto_light"]?.value)

        // The same watch paired again: the same key, its data back.
        val again = t.connect(H2.address)
        assertTrue(again.isActive)
        assertEquals(H2.key, WatchIds.of(H2.address))
        assertEquals(true, queue.of(H2.key)["auto_light"]?.value)
        assertEquals("02", store.get(H2.key, "raw.0x13")?.value)
        assertTrue(rules.choice(H2.key, feature).on)
        assertEquals(2_000L, seen.last(H2.key)?.atMs)
        assertEquals("A is still as it was", "01", store.get(H1.key, "raw.0x13")?.value)

        // The Devices page itself clears none of the watch's stores.
        val vm = File("src/main/java/io/github/excusemi/pulsesquared/ui/devices/DevicesViewModel.kt").readText()
        val disassociate = vm.substringAfter("fun disassociate(").substringBefore("\n    }\n")
        for (kept in listOf("queue", "WatchNotifications", "WhenStore", "WhenRunner", "WatchStore", "HistoryDb", "LinkOutages", "LastSeen"))
            assertFalse("removal keeps $kept", kept in disassociate)
    }

    private class Mem : io.github.excusemi.pulsesquared.watch.KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    @Test fun l5_removingAWatchKeepsItsPluginValuesAndDropsOnlyItsWaitingCommands() {
        val hub = File("src/main/java/io/github/excusemi/pulsesquared/plugins/PluginHubWatchIdentity.kt").readText()
        val removed = hub.substringAfter("fun PluginHub.forgetRemovedAddress(address: String)").substringBefore("\n}\n")
        assertTrue("the plugins' values stay, like the rest of the watch's data", "PluginWatchData.remove" !in removed)
        assertTrue("only the removed watch's key", "identity.of(address)" in removed)
        assertTrue("its waiting commands go", "scheduler.forget(WatchId(key))" in removed)
    }

    @Test fun l6_twoWatchesOfOneModelHaveTwoKeysTwoStoresAndTwoHistories() {
        assertNotEquals(WatchIds.of(H1.address), WatchIds.of(H2.address))
        val kv = HashMap<String, String>()
        val global = object : io.github.excusemi.pulsesquared.watch.KeyValueStore {
            override fun get(key: String) = kv[key]
            override fun put(key: String, value: String) { kv[key] = value }
            override fun delete(key: String) { kv.remove(key) }
        }
        try {
            val a = io.github.excusemi.pulsesquared.watch.PerWatch.Scoped(global, WatchIds.of(H1.address), WatchIds.of(H1.address))
            val b = io.github.excusemi.pulsesquared.watch.PerWatch.Scoped(global, WatchIds.of(H2.address), WatchIds.of(H1.address))
            a.put("goal", "8000")
            b.put("goal", "12000")
            assertEquals("8000", a.get("goal"))
            assertEquals("12000", b.get("goal"))
        } finally {
        }
        // The history database is one file per watch key, never by its model or name.
        val store = io.github.excusemi.pulsesquared.watch.WatchStore(global)
        val fa = io.github.excusemi.pulsesquared.history.HistoryDb.fileFor(store, WatchIds.of(H1.address))
        val fb = io.github.excusemi.pulsesquared.history.HistoryDb.fileFor(store, WatchIds.of(H2.address))
        assertNotEquals(fa, fb)
        assertFalse(fa, "H5600" in fa)
    }

    @Test fun l9_anAppRestartRedialsByRoleKeepsTheLastSyncAndFocusesTheAlwaysConnectedOne() {
        var t = watches(H1, G1)
        t.arrive(H1)
        t.arrive(G1)
        SyncVisits.recordSync(G1.address, t.clock.now())
        val lastSync = SyncVisits.lastVisit(G1.address)
        t = t.restartApp().also { w = it }
        assertTrue(t.sessions.sessions.value.isEmpty())
        assertEquals("kept across the restart", lastSync, SyncVisits.lastVisit(G1.address))
        assertEquals("the H connects as soon as it is reported", Appeared.CONNECT, t.presence.appeared(H1.address))
        assertFalse("the G is not dialed", t.isConnectedTo(G1.address))
        assertEquals("the G connects when it asks", Appeared.VISIT, t.presence.watchAsks(G1.address))
        assertSame(t.sessions.sessions.value[H1.address], t.sessions.currentSession.value)
        assertEquals(emptyList<TwoWatches.Effect>(), t.recorder.of(Kind.DIAL))
    }

    @Test fun l9_aGThatVisitedJustBeforeTheRestartKeepsItsFlickerGuardAfterIt() {
        var t = watches(H1, G1)
        t.arrive(G1)
        kotlinx.coroutines.runBlocking {
            SyncVisits.run(G1.address, "GMW-B5000", object : SyncVisits.Steps {
                override suspend fun health() = "none"
                override suspend fun settings() = "nothing waiting"
                override fun letGo(reason: String) {}
                override fun connected() = true
            }, log = {}, now = t.clock::now)
        }
        t = t.restartApp().also { w = it }
        t.clock.jump(12_000)
        assertEquals("12 s after its visit its presence is flicker", Appeared.VISITED_RECENTLY, t.presence.watchAsks(G1.address))
        t.clock.jump(SyncVisits.FLICKER_MS)
        assertEquals("after the guard it visits again", Appeared.VISIT, t.presence.watchAsks(G1.address))
    }

    @Test fun l10_aRefusedAttemptOfBReleasesBOnly() = runBlocking {
        val t = watches(H1, H2)
        t.connect(H1.address)
        val repository = io.mockk.mockk<io.github.excusemi.pulsesquared.data.repository.GShockRepository>(relaxed = true)
        var tries = 0
        io.mockk.coEvery { repository.waitForConnection(H2.address) } answers { tries++; throw IllegalStateException("refused") }
        io.mockk.every { repository.isConnectedTo(H2.address) } answers { tries > 0 }
        val coordinator = io.github.excusemi.pulsesquared.pairing.CompanionDeviceCoordinator(io.mockk.mockk(relaxed = true), repository)
        coordinator.connectNow(H2.address)
        withTimeout(5_000) { while (tries == 0) kotlinx.coroutines.delay(10) }
        kotlinx.coroutines.delay(100)
        io.mockk.verify(exactly = 1) { repository.disconnect(H2.address) }
        io.mockk.verify(exactly = 0) { repository.disconnect() }
        io.mockk.verify(exactly = 0) { repository.disconnect(H1.address) }
        assertTrue(t.sessions.sessions.value.getValue(H1.address).isActive)
    }

    @Test fun l11_aWatchWithoutALinkRunsNothingAndNeverReachesAnother() = runBlocking {
        val t = watches(H1, H2)
        t.connect(H1.address)
        assertNull(t.repository.onWatch(H2.address) { "ran" })
        // A watch's work whose link was let go meanwhile: its calls fail, never go to another watch's link.
        t.connect(H2.address)
        val out = t.repository.onWatch(H2.address) {
            t.sessions.letGo(H2.address, "test")
            runCatching { withTimeout(2_000) { t.repository.getBatteryLevel() } }
        }
        assertTrue("the call failed: ${out}", out?.isFailure == true)
        assertEquals("nothing reached H1", emptyList<TwoWatches.Effect>(), t.recorder.of(Kind.WRITE).filter { it.watch == "H1" })
    }

    @Test fun l11_anEventWithoutItsWatchNeverEndsAnotherWatchsSession() {
        val t = watches(H1, H2)
        val sa = t.connect(H1.address)
        val sb = t.connect(H2.address)
        OpenedWatch.open(H1.address)
        t.drop(H2.address, blankAddress = true)
        assertTrue(sa.isActive)
        assertEquals("the focused A is not marked down by B's drop", LinkState.UP, sa.state.value.link)
        assertTrue(sb.isActive)
    }
}
