package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.catalog.CatalogStore
import io.github.excusemi.pulsesquared.catalog.SettingWrites
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.Source
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.plugins.AppSettingWrites
import io.github.excusemi.pulsesquared.testutil.TwoLinks
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watchvalues.SettingReadBack
import io.github.excusemi.pulsesquared.watchvalues.SettingType
import io.github.excusemi.pulsesquared.watchvalues.WatchSetting
import io.mockk.coEvery
import io.mockk.mockk
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.avmedia.gshockapi.io.SettingWriteResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * A setting write that waited (on a plugin's write of the same setting) ran on whichever watch was focused when
 * it went out, and its facts were stored under that watch. The watch is now taken at the tap and the write runs on it;
 * its read-back reads the watch it was written to.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingWritesKeepTheirWatchTest {
    private val links = TwoLinks()
    private val a = links.a
    private val b = links.b
    private val wroteOn = mutableListOf<String?>()
    private val access = mockk<WatchSettingsAccess>(relaxed = true)
    private val store = CatalogStore(access, links.repository, mockk(relaxed = true), mockk(relaxed = true))

    @Before fun setUp() {
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.sink = {}
        AppSettingWrites.clear()
        NightGuard.known = { emptyMap() }
        // Noon: outside the night window whatever the hour the tests run (the app guards every watch setting at night).
        NightGuard.clock = { java.time.LocalTime.NOON }
        coEvery { access.write(any(), any()) } answers { wroteOn += PerWatch.acting(); SettingWriteResult.Done }
        io.github.excusemi.pulsesquared.testutil.TestWatchLink.install(a)
    }

    @After fun tearDown() {
        NightGuard.reset()
        Events.clear()
        AppSettingWrites.clear()
        io.github.excusemi.pulsesquared.testutil.TestWatchLink.release()
    }

    @Test fun aTapThatWaitsIsWrittenToTheWatchOfTheTapAfterTheFocusMoved() = runBlocking {
        val goal = SettingsCatalog.find("step_goal")!!
        val key = (goal.source as Source.Coded).key
        val pluginWrite = CompletableDeferred<Unit>()
        val plugin = launch { SettingWrites.during(setOf(key)) { pluginWrite.await() } }
        yield()
        // The person changes A's step goal (A shown) while a plugin writes it: the change waits.
        val write = async { store.writeForApp(goal, 9000, Actor.app("Units"), "units") }
        yield()
        // Meanwhile the screens move to B (B's is the watch with a link now).
        io.github.excusemi.pulsesquared.data.repository.Watches.open = { listOf(b) }
        pluginWrite.complete(Unit)
        plugin.join()
        assertEquals(WriteOutcome.Done, write.await())
        assertEquals(listOf(a), links.ran)
        assertEquals(listOf<String?>(a), wroteOn)
        // A page opened while A is away shows what was written, and B's nothing of it.
        assertEquals(mapOf<String, Any>("step_goal" to 9000), shownAway(a))
        assertEquals(emptyMap<String, Any>(), shownAway(b))
    }

    private fun shownAway(address: String) = io.github.excusemi.pulsesquared.catalog.SeenSettings.shared.over(
        io.github.excusemi.pulsesquared.watch.WatchIds.of(address), listOf("step_goal"), emptyMap()).first

    @Test fun whatAPageReadIsKeptForWhenThatWatchIsAway() = runBlocking {
        val goal = SettingsCatalog.find("step_goal")!!
        coEvery { access.readSettings(any()) } returns mapOf((goal.source as Source.Coded).key to 7000)
        withContext(PerWatch.element(b)) { store.read(listOf(goal)) }
        assertEquals(mapOf<String, Any>("step_goal" to 7000), shownAway(b))
    }

    @Test fun aWriteForAWatchWithoutALinkIsNotSentToAnother() = runBlocking {
        links.down += a
        val goal = SettingsCatalog.find("step_goal")!!
        val out = withContext(PerWatch.element(a)) { store.writeForApp(goal, 9000, Actor.app("Units"), "units") }
        assertEquals(true, out is WriteOutcome.Failed)
        assertEquals(emptyList<String?>(), wroteOn)
    }

    private val code = 0x51
    private val setting = WatchSetting("s", SettingType.Bool, code, setOf(1),
        read = { f -> f[1].toInt() },
        change = { f, v -> f.copyOf().also { it[1] = (v as Int).toByte() } })

    @Test fun eachWatchsWriteIsReadBackOnItsOwnLink() = runTest {
        val reads = mutableListOf<String>()
        val frames = mapOf(a to byteArrayOf(0x51, 5, 0), b to byteArrayOf(0x51, 1, 0))
        var current = ""
        val rb = SettingReadBack(
            backgroundScope, read = { frames[current]?.copyOf() }, writesWaiting = { false },
            onWatch = { w, read -> current = w; reads += w; read() },
        )
        val seen = mutableListOf<SettingReadBack.Mismatch>()
        backgroundScope.launch { rb.mismatches.collect { seen += it } }
        runCurrent()
        withContext(PerWatch.element(a)) { rb.expect(setting, 5) }
        withContext(PerWatch.element(b)) { rb.expect(setting, 5) }
        advanceTimeBy(SettingReadBack.SETTLE_MS + 10)
        runCurrent()
        assertEquals(setOf(a, b), reads.toSet())
        // A kept it; B has 1: the mismatch names B, never the focused watch.
        assertEquals(listOf(SettingReadBack.Mismatch("s", 5, 1, b)), seen)
    }
}
