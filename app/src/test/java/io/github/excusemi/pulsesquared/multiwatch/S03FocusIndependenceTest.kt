package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.catalog.CatalogStore
import io.github.excusemi.pulsesquared.catalog.SettingQueue
import io.github.excusemi.pulsesquared.catalog.SettingWrites
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WaitingStore
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.data.repository.Watches
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H2
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Kind
import io.github.excusemi.pulsesquared.multiwatch.harness.focusSweep
import io.github.excusemi.pulsesquared.plugins.AppSettingWrites
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.mockk.coEvery
import java.io.File
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.io.SettingWriteResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Section 3 of the matrix: each background feature's work on watch A, run once per focus case ([focusSweep]: B opened
 * before, during and after, none opened, an offline watch opened). Every frame, store, plugin event and action it
 * causes is A's; moving the focus afterwards adds none.
 */
@RunWith(RobolectricTestRunner::class)
class S03FocusIndependenceTest {
    private lateinit var w: TwoWatches
    private val a = H1.address
    private val b = H2.address
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() {
        w = TwoWatches(H1, H2)
        w.connect(a)
        w.connect(b)
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.sink = {}
        AppSettingWrites.clear()
        NightGuard.known = { emptyMap() }
        // Noon: outside the night window whatever the hour the tests run (the app guards every watch setting at night).
        NightGuard.clock = { java.time.LocalTime.NOON }
    }

    @After fun tearDown() {
        NightGuard.reset()
        Events.clear()
        AppSettingWrites.clear()
        w.close()
    }

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    /** A store of [key] the work wrote, as an effect of that watch. */
    private fun stored(key: String?, what: String) = w.recorder.add(key?.let { k -> w.specs.firstOrNull { it.key == k }?.address ?: k }, Kind.STORE, what)

    @Test fun f0_insideAsWorkEveryKeyTheStoresUseIsAs() = runBlocking {
        w.focusSweep(a, b) { midway ->
            w.repository.onWatch(a) {
                midway()
                stored(CurrentWatch.key(), "CurrentWatch.key")
                stored(CurrentWatch.keyOrLast(context), "CurrentWatch.keyOrLast")
                stored(SmartAlarmRunner.live, "SmartAlarmRunner.live")
                stored(PerWatch.shownOrActingKey(context), "PerWatch.shownOrActingKey")
                stored(Watches.current()?.address?.let(WatchIds::of), "Watches.current")
            }
        }
        Unit
    }

    @Test fun f1_aHealthReadOfAIsStoredUnderAWhereverTheFocusMoves() = runBlocking {
        // (H5600Session.store is checked in S07: here, in the Robolectric sandbox, its shared flow would wake the
        // automatic face of every earlier test's app.)
        val data = org.avmedia.gshockapi.model.StepCounterData(timestamp = java.time.LocalDateTime.now(), hourlySteps = emptyList(), dailyHistory = emptyList(), currentDaySteps = 5)
        w.focusSweep(a, b, kinds = setOf(Kind.STORE)) { midway ->
            w.repository.onWatch(a) {
                midway()
                // The last read of the running watch (LastReadStore.save without its watch) and its history file.
                val before = mapOf(a to io.github.excusemi.pulsesquared.history.LastReadStore.readAt(context, WatchIds.of(a)), b to io.github.excusemi.pulsesquared.history.LastReadStore.readAt(context, WatchIds.of(b)))
                io.github.excusemi.pulsesquared.history.LastReadStore.save(context, data)
                for ((addr, was) in before) {
                    if (io.github.excusemi.pulsesquared.history.LastReadStore.readAt(context, WatchIds.of(addr)) != was) stored(WatchIds.of(addr), "last read")
                }
                stored(io.github.excusemi.pulsesquared.history.HistoryDb.fileFor(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context), CurrentWatch.keyOrLast(context))
                    .removePrefix("health_history-").removeSuffix(".db"), "history file")
                // The read time is to the second: the next case's save is seen as a change.
                kotlinx.coroutines.delay(1_100)
            }
        }
        val worker = File("src/main/java/io/github/excusemi/pulsesquared/ui/health/HealthReadWorker.kt").readText()
        assertTrue("the job reads every live watch", "watchesToRead(" in worker)
    }

    @Test fun f3_aSettingWriteThatWaitsIsWrittenToItsWatchWhateverTheFocus() = runBlocking {
        coEvery { w.access.write(any(), any()) } answers { w.recorder.add(PerWatch.acting(), Kind.WRITE, "setting"); SettingWriteResult.Done }
        val store = CatalogStore(w.access, w.repository, io.mockk.mockk(relaxed = true), io.mockk.mockk(relaxed = true))
        val goal = SettingsCatalog.find("step_goal")!!
        val key = (goal.source as io.github.excusemi.pulsesquared.catalog.Source.Coded).key
        w.focusSweep(a, b, kinds = setOf(Kind.WRITE)) { midway ->
            val plugin = CompletableDeferred<Unit>()
            val holder = launch { SettingWrites.during(setOf(key)) { plugin.await() } }
            yield()
            val out = async { w.repository.onWatch(a) { store.writeForApp(goal, 9000, Actor.app("Units"), "units") } }
            yield()
            midway()
            plugin.complete(Unit)
            holder.join()
            assertEquals(WriteOutcome.Done, out.await())
        }
        Unit
    }

    @Test fun f4_theQueueOfAIsFlushedOnAAtItsConnectWhateverTheFocus() = runBlocking {
        val kv = Mem()
        val light = SettingsCatalog.find("auto_light")!!
        var connected = false
        val queue = SettingQueue(
            WaitingStore(WatchStore(kv)), read = { emptyMap() },
            write = { _, _ -> w.recorder.add(PerWatch.acting(), Kind.WRITE, "queued"); WriteOutcome.Done },
            watch = { WatchIds.of(a) }, connected = { connected }, busy = { false }, scope = this, log = {}, refused = {},
        )
        w.focusSweep(a, b, kinds = setOf(Kind.WRITE)) { midway ->
            connected = false
            queue.change(light, true, was = false)
            connected = true
            midway()
            w.repository.onWatch(a) { queue.sendTo(WatchIds.of(a)) { w.isConnectedTo(a) } }
        }
        Unit
    }

    @Test fun f5_theRunnersSeeAAsConnectedInsideItsWork() = runBlocking {
        // Auto face, auto light, the heart rate sensor and the When rules all stop when SmartAlarmRunner.live is null.
        w.focusSweep(a, b, kinds = setOf(Kind.STORE)) { midway ->
            w.repository.onWatch(a) {
                midway()
                stored(SmartAlarmRunner.live, "live")
            }
        }
        // Each live watch, with none opened: live is that watch's own.
        w.focus(null)
        val seen = mutableListOf<Pair<String?, String?>>()
        PerWatch.eachLive { watch -> seen += watch to SmartAlarmRunner.live }
        assertEquals(setOf(a to WatchIds.of(a), b to WatchIds.of(b)), seen.toSet())
    }

    @Test fun f6_eachLiveRunsEveryConnectedWatchAsItselfWithNoWatchOpened() = runBlocking {
        val ran = mutableListOf<Pair<String?, String?>>()
        for (opened in listOf(null, b, "CC:00:00:00:00:09")) {
            ran.clear()
            w.focus(opened)
            PerWatch.eachLive { watch -> ran += watch to PerWatch.acting() }
            assertEquals("opened $opened", setOf(a to a, b to b), ran.toSet())
        }
    }

    @Test fun f7_aNotificationForAGoesOutOnAOnlyWhateverTheFocus() = runBlocking {
        val note = AppNotification(org.avmedia.gshockapi.NotificationType.GENERIC, "20261201T100000", "Chat", "Hi", "text")
        w.focusSweep(a, b, kinds = setOf(Kind.WRITE)) { midway ->
            w.repository.onWatch(a) {
                midway()
                withTimeout(10_000) { w.repository.sendNotificationNow(note) }
            }
        }
        Unit
    }

    @Test fun f8_bsButtonRunsBsActionsWhateverIsOpened() = runBlocking {
        w.withActionRunner()
        w.focusSweep(b, a, kinds = setOf(Kind.ACTION)) { midway ->
            midway()
            w.sessions.onRunActionsRequested(b)
        }
        Unit
    }

    @Test fun f8_aRunActionsEventNamesTheWatchThatPressed() {
        // The library sends each link's RunActions with that link's watch (LinkIO); B pressed while A is opened.
        val io = File("../gshockapi/api/src/main/java/org/avmedia/gshockapi/io/LinkIO.kt").readText()
        assertTrue("ProgressEvents.onNext(\"RunActions\", null, link.watchInfo.address" in io)
        assertEquals(b, Watches.runActionsWatch(b, listOf(a, b), focused = a))
    }

    @Test fun f9_aPluginsWatchIsConnectedByItsOwnSessionWhateverTheFocus() = runBlocking {
        w.focusSweep(a, b, kinds = setOf(Kind.PLUGIN)) { midway ->
            midway()
            w.recorder.add(PluginHub.readyAddressOf(w.sessions, WatchIds.of(a)), Kind.PLUGIN, "connected")
        }
        Unit
    }

    @Test fun f10_aTimeSyncOfAIsWrittenOnAOnly() = runBlocking {
        w.focusSweep(a, b, kinds = setOf(Kind.WRITE)) { midway ->
            w.repository.onWatch(a) {
                midway()
                withTimeout(10_000) { w.repository.setTime("Europe/Brussels", w.clock.now(), null) }
            }
        }
        Unit
    }

    @Test fun f10_theBatteryOfAIsKeptUnderA() = runBlocking {
        w.focusSweep(a, b, kinds = setOf(Kind.WRITE, Kind.STORE)) { midway ->
            w.repository.onWatch(a) {
                midway()
                val level = withTimeout(10_000) { w.repository.getBatteryLevel() }
                val before = io.github.excusemi.pulsesquared.battery.WatchBattery.byWatch.value
                io.github.excusemi.pulsesquared.battery.WatchBattery.record(context, a, level, H1.name)
                // Each watch whose battery entry this record changed.
                io.github.excusemi.pulsesquared.battery.WatchBattery.byWatch.value.filter { (k, v) -> before[k] !== v }.keys.forEach { stored(it, "battery") }
            }
        }
        Unit
    }

    @Test fun f11_bsErrorClosesBOnlyWhateverIsOpened() {
        for (opened in listOf(null, a, b, "CC:00:00:00:00:09")) {
            val sa = w.sessions.sessions.value.getValue(a)
            if (!w.sessions.sessions.value.getValue(b).isActive) w.connect(b)
            w.focus(opened)
            w.error(b)
            assertTrue("opened $opened", sa.isActive)
            assertTrue("opened $opened", !w.sessions.sessions.value.getValue(b).isActive)
        }
    }

    @Test fun f12_insightsAndSurfAlertsAskForTheirOwnWatch() = runBlocking {
        for (src in listOf("insights/InsightsRunner.kt", "surf/SurfWorker.kt", "wakeup/WatchWakeUpBuzz.kt")) {
            val text = File("src/main/java/io/github/excusemi/pulsesquared/$src").readText()
            assertTrue(src, "eachLive" in text)
            // Its own watch: by that watch's session, or (the wake-up buzz) on the live watch's own address.
            assertTrue(src, "connectedWatchAt(" in text || "hub.buzzWatch(address," in text)
            assertFalse(src, "connectedWatch()" in text)
        }
        // Inside each live watch's work the plugin hub's watch is that watch, by its own session.
        w.focus("CC:00:00:00:00:09")
        val out = mutableListOf<String?>()
        PerWatch.eachLive { watch -> out += PluginHub.readyAddressOf(w.sessions, WatchIds.of(watch!!)) }
        assertEquals(setOf(a, b), out.toSet())
    }
}
