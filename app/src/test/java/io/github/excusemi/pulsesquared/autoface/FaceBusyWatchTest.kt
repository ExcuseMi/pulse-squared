package io.github.excusemi.pulsesquared.autoface

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.catalog.CatalogStore
import io.github.excusemi.pulsesquared.catalog.SettingWrites
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WatchBusyGate
import io.github.excusemi.pulsesquared.catalog.WatchBusyGateRuntime
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.data.repository.Watches
import io.github.excusemi.pulsesquared.di.AppEntryPoint
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.testutil.FakeWatch
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watchreset.WatchResets
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.time.LocalTime
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.avmedia.gshockapi.GShockAPI
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A watch that begins to ask not to be changed (0x28 b8 bit 04) while a write waits for its turn, with the app's own
 * gate, catalog, queue and settings access; only the watch's GATT is fake. The link stays up all the time: what the
 * watch did not take goes out when it is free again (12-31: the face stayed wrong for hours).
 */
@RunWith(RobolectricTestRunner::class)
class FaceBusyWatchTest {
    private val address = "AA:BB:CC:DD:EE:62"
    private val key = WatchIds.of(address)
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val store get() = AutoFaceRunner.store(context, key)
    private val gate = WatchBusyGate.shared
    private val watch = FakeWatch(address, "CASIO GBX-H5600")
    private lateinit var catalog: CatalogStore
    private val released = gate.onRelease

    /** Runs when a write's turn on the watch comes, before it. False: the watch has no link for it. */
    private var turn: () -> Boolean = { true }

    private fun busy(on: Boolean) = gate.onCondition(key, address, byteArrayOf(0x28, 5, 0x1D, 0, 0, 0xFA.toByte(), 0, 0, if (on) 4 else 0, 0))
    private fun faces() = watch.settingWrites().filter { it.startsWith("51 ") }
    private fun item() = watch.frames.getValue(0x51)[4].toInt()
    private fun onWatch(block: suspend () -> Unit) = runBlocking { withContext(PerWatch.element(address)) { block() } }

    @Before fun setUp() {
        PerWatch.resetForTest()
        WatchResets.clear()
        NightGuard.known = { emptyMap() }
        NightGuard.clock = { LocalTime.NOON }
        val links = FakeWatch.links()
        Watches.install(GShockAPI(mockk(relaxed = true), links))
        Watches.connected = { true }
        runBlocking { watch.connect(links) }
        PerWatch.onWatch = { a, block -> withContext(PerWatch.element(a)) { block() } }
        PerWatch.linkUp(address)
        val access = WatchSettingsAccess().apply { busyCheck = { false }; readBack.scope.cancel() }
        val repository = mockk<GShockRepository>(relaxed = true)
        coEvery { repository.onWatch<Any?>(any(), any()) } coAnswers {
            if (!turn()) null else withContext(PerWatch.element(firstArg())) { secondArg<suspend () -> Any?>().invoke() }
        }
        catalog = CatalogStore(access, repository, mockk(relaxed = true), context)
        val entry = mockk<AppEntryPoint>(relaxed = true)
        every { entry.catalog() } returns catalog
        mockkStatic("io.github.excusemi.pulsesquared.di.AppEntryPointKt")
        every { any<Context>().appEntry() } returns entry
        mockkObject(AutoFaceRunner)
        every { AutoFaceRunner.isOn(any(), any()) } returns true
        every { AutoFaceRunner.routine(any(), any()) } returns null
        gate.onRelease = { w, a -> runBlocking { WatchBusyGateRuntime.send(context, catalog.queue, w, a) } }
        store.watch = WatchFace("custom", "sleep_score_and_level")
        store.pending = Face.CUSTOM_STEPS
    }

    @After fun tearDown() {
        gate.onRelease = { _, _ -> }
        busy(false)
        gate.onRelease = released
        store.pending = null
        AutoFaceRunner.resetForTest()
        unmockkAll()
        NightGuard.reset()
        SettingWrites.clearWritten()
        PerWatch.resetForTest()
        PerWatch.onWatch = { _, block -> block() }
        Watches.reset()
    }

    @Test fun anItemRefusedAsTheWatchTurnsBusyIsWrittenWhenItIsFree() {
        turn = { busy(true); true }
        onWatch { AutoFaceRunner.clock(context) }
        assertEquals("nothing goes to a busy watch", emptyList<String>(), faces())
        assertEquals("it waits for the release", "steps", catalog.queue.of(key)["custom_slot"]?.value)
        assertNull(store.pending)
        turn = { true }
        onWatch { AutoFaceRunner.clock(context) }
        assertEquals(emptyList<String>(), faces())
        busy(false)
        assertEquals("on the same link", 1, faces().size)
        assertEquals("steps", 0, item())
        assertTrue(catalog.queue.of(key).isEmpty())
        onWatch { AutoFaceRunner.clock(context) }
        assertEquals("once", 1, faces().size)
    }

    @Test fun anItemThatFailedBeforeTheHoldGoesWhenTheWatchIsFree() {
        turn = { false }
        onWatch { AutoFaceRunner.clock(context) }
        assertEquals(Face.CUSTOM_STEPS, store.pending)
        turn = { true }
        onWatch { AutoFaceRunner.clock(context) }
        assertEquals("not at once", emptyList<String>(), faces())
        busy(true)
        busy(false)
        assertEquals(1, faces().size)
        assertEquals(0, item())
        assertNull(store.pending)
    }

    /** The other writers of the app go the same way: one setting, and settings of one packet. */
    @Test fun everyWriteOfTheAppRefusedThatWayWaits() {
        val light = SettingsCatalog.find("auto_light")!!
        val duration = SettingsCatalog.find("light_duration")!!
        val before = watch.frames.getValue(0x13).copyOf()
        turn = { busy(true); true }
        onWatch {
            val out = catalog.writeAllForApp(listOf(light to false, duration to "long"), Actor.app("Test"), "test")
            assertEquals(mapOf("auto_light" to WriteOutcome.Waiting, "light_duration" to WriteOutcome.Waiting), out)
        }
        assertEquals(before.toList(), watch.frames.getValue(0x13).toList())
        turn = { true }
        busy(false)
        assertTrue(catalog.queue.of(key).isEmpty())
        onWatch { assertEquals(mapOf<String, Any?>("auto_light" to false, "light_duration" to "long"), catalog.read(listOf(light, duration))) }
    }

    /** The person chose another value while the app's write waited for its turn: theirs stays, kept or written. */
    @Test fun aRefusedWriteOfTheAppNeverReplacesANewerChange() {
        val light = SettingsCatalog.find("auto_light")!!
        val duration = SettingsCatalog.find("light_duration")!!
        val picked = { catalog.queue.keepFor(key, light, true); busy(true); true }
        turn = picked
        onWatch { assertEquals(WriteOutcome.Waiting, catalog.writeForApp(light, false, Actor.app("Test"), "test")) }
        assertEquals("one setting", true, catalog.queue.of(key)["auto_light"]?.value)
        turn = { true }
        busy(false)
        assertTrue("sent when free", catalog.queue.of(key).isEmpty())
        turn = picked
        onWatch { catalog.writeAllForApp(listOf(light to false, duration to "long"), Actor.app("Test"), "test") }
        assertEquals("settings of one packet", mapOf("auto_light" to true, "light_duration" to "long"), catalog.queue.of(key).mapValues { it.value.value })
        turn = { true }
        busy(false)
        turn = { SettingWrites.wrote(key, "auto_light"); busy(true); true }
        onWatch { catalog.writeForApp(light, false, Actor.app("Test"), "test") }
        assertTrue("written meanwhile", catalog.queue.of(key).isEmpty())
    }
}
