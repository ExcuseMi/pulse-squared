package io.github.excusemi.pulsesquared.onewatch

import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.data.repository.Watches
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.testutil.FakeWatch
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.avmedia.gshockapi.GShockAPI
import org.avmedia.gshockapi.driver.Keys
import org.avmedia.gshockapi.driver.WatchEvent
import org.avmedia.gshockapi.io.SettingWriteResult
import org.avmedia.gshockapi.io.WatchDataTap
import org.avmedia.gshockapi.link.WatchLinks
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/**
 * One watch: the library runs per link, so the watch has its driver. A GBX-H5600 on a fake GATT: its settings are read
 * and written through the driver on its own link, its driver events arrive, and the same runs with the watch opened or
 * not write the same frames. Two watches stay apart.
 */
class OneWatchPerLinkTest {
    @get:Rule val timeout: Timeout = Timeout.seconds(60)

    private val a = "AA:00:00:00:00:01"
    private val b = "BB:00:00:00:00:02"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var links: WatchLinks
    private lateinit var api: GShockAPI

    @Before fun setUp() {
        OpenedWatch.close()
        links = FakeWatch.links()
        api = GShockAPI(mockk(relaxed = true), links)
        Watches.install(api)
    }

    @After fun tearDown() {
        scope.cancel()
        OpenedWatch.close()
        Watches.reset()
    }

    private val autoLight = WatchSettingRegistry.find("auto_light")!!
    private val nightStart = WatchSettingRegistry.find("night_start")!!
    private val face = WatchSettingRegistry.find("watch_face")!!

    /** The screens' reads and writes of one watch, and the frames that went out for them. */
    private suspend fun session(access: WatchSettingsAccess, repository: GShockRepository, watch: FakeWatch): List<String> {
        // The later read-back of a write runs on its own time: left out, so two runs compare frame for frame.
        access.readBack.scope.cancel()
        assertTrue("the H5600's time goes through its driver", repository.hasDriverKey(Keys.TIME))
        assertTrue(repository.hasDriverKey(Keys.ALARMS))
        assertTrue(access.hasDriverKey(Keys.ALARMS))
        assertEquals(mapOf("auto_light" to true, "night_start" to "22:30", "watch_face" to "custom"), access.readSettings(listOf(autoLight, nightStart, face)))
        val written = access.write(autoLight, false)
        assertTrue("the write went out: $written", written == SettingWriteResult.Done || written == SettingWriteResult.Written)
        assertEquals(mapOf("auto_light" to false), access.readSettings(listOf(autoLight)))
        assertEquals(SettingWriteResult.Unchanged, access.write(autoLight, false))
        // A read asked again (its answer came before the link waited for it) is one read: the trace is what reached the watch.
        return watch.writes.fold(mutableListOf<String>()) { out, w -> if (out.lastOrNull() != w || w.contains(" ") && w.split(" ").size > 2) out += w; out }
    }

    /** The watch's driver events: the first copy of a read of it, from the moment its link opened. */
    private fun firstRead() = scope.async {
        Watches.events().filter { (_, e) -> (e as? WatchEvent.Data)?.kind == Keys.WATCH_DATA }.first()
    }

    @Test fun oneWatchWorksThroughItsDriver(): Unit = runBlocking {
        val watch = FakeWatch(a, "CASIO GBX-H5600")
        val events = firstRead()
        delay(100)
        watch.connect(links)
        // No watch named, none opened: the calls go to the only watch's own link.
        assertEquals(a, Watches.actingAddress())
        assertEquals("h5600", Watches.acting()!!.driver.driver?.id)
        assertEquals("CASIO GBX-H5600", Watches.name())
        val access = WatchSettingsAccess()
        val repository = GShockRepository(api, access)
        val writes = session(access, repository, watch)
        assertTrue("the reads went to the watch: $writes", writes.containsAll(listOf("13", "51")))
        assertTrue("the write went to the watch: $writes", watch.settingWrites().any { it.startsWith("13 ") })
        // Driver events: the watch's own, with its link.
        val (from, event) = withTimeout(10_000) { events.await() }
        assertEquals(a, from.key)
        assertEquals(a, ((event as WatchEvent.Data).value as WatchDataTap.Read).watch)
        // The library's single-watch link was never asked.
        assertEquals("", org.avmedia.gshockapi.casio.WatchLink.single.watchInfo.name)
    }

    @Test fun oneWatchWritesTheSameFramesOpenedOrNot(): Unit = runBlocking {
        val traces = listOf(false, true).map { on ->
            links = FakeWatch.links()
            api = GShockAPI(mockk(relaxed = true), links)
            Watches.install(api)
            val watch = FakeWatch(a, "CASIO GBX-H5600")
            watch.connect(links)
            val access = WatchSettingsAccess()
            val repository = GShockRepository(api, access)
            // Opened: the screens show the opened watch; not opened: the only watch.
            if (on) OpenedWatch.open(a) else OpenedWatch.close()
            session(access, repository, watch).also { OpenedWatch.close() }
        }
        assertEquals("the same frames opened as not", traces[0], traces[1])
    }

    @Test fun twoWatchesStayApart(): Unit = runBlocking {
        val first = FakeWatch(a, "CASIO GBX-H5600")
        val second = FakeWatch(b, "CASIO DW-H5600", FakeWatch.H5600_FRAMES + (0x13 to byteArrayOf(0x13, 0x01, 0x02, 0, 0, 0, 0, 0, 0, 0, 3, 0, 0b0010_0100, 23, 0, 6, 15, 0)))
        first.connect(links)
        second.connect(links)
        // Several watches: no watch named, none opened, no call goes anywhere.
        assertEquals(null, Watches.actingAddress())
        val access = WatchSettingsAccess()
        val repository = GShockRepository(api, access)
        try {
            repository.getAlarms()
            fail("a call without a watch reached one")
        } catch (expected: GShockRepository.NoWatch) {
        }
        val ofA = repository.onWatch(a) { access.readSettings(listOf(autoLight, nightStart)) }
        val ofB = repository.onWatch(b) { access.readSettings(listOf(autoLight, nightStart)) }
        assertEquals(mapOf("auto_light" to true, "night_start" to "22:30"), ofA)
        assertEquals(mapOf("auto_light" to true, "night_start" to "23:00"), ofB)
        repository.onWatch(b) { access.write(autoLight, false) }
        assertTrue(second.settingWrites().isNotEmpty())
        assertEquals("B's write reached A", emptyList<String>(), first.settingWrites())
        assertNotEquals(Watches.of(a)!!.driver, Watches.of(b)!!.driver)
        // Each watch connecting does not end the other's link.
        assertEquals(setOf(a, b), Watches.open().toSet())
    }

    @Test fun oneWatchTheCallsGoToItsOwnLink(): Unit = runBlocking {
        FakeWatch(a, "CASIO GBX-H5600").connect(links)
        // One link: the calls go to it.
        assertEquals(a, Watches.only())
        // The library's single-watch link has no driver: the app never uses it.
        try {
            org.avmedia.gshockapi.casio.WatchLink.single.driver
            fail("the single-watch link has a driver")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("No tracked connection"))
        }
        assertFalse(Watches.all().any { it === org.avmedia.gshockapi.casio.WatchLink.api })
    }
}
