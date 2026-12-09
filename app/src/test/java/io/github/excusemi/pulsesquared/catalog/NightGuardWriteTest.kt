package io.github.excusemi.pulsesquared.catalog

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventFilter
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.plugins.AppSettingWrites
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.time.LocalTime
import java.util.concurrent.Executor
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.io.SettingWriteResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * The app's own write of the heart rate measurement inside the night window: refused, as a request with its reason.
 * Every other guarded setting is refused too, without a request, and never written later.
 */
class NightGuardWriteTest {
    private val access = mockk<WatchSettingsAccess>(relaxed = true)
    private val store = CatalogStore(access, io.github.excusemi.pulsesquared.testutil.OneLink.repository(), mockk(relaxed = true), mockk(relaxed = true))
    private val hr = SettingsCatalog.find("hr_measurement")!!

    @Before fun setUp() {
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.sink = {}
        AppSettingWrites.clear()
        coEvery { access.write(any(), any()) } returns SettingWriteResult.Done
        NightGuard.known = { mapOf("bedtime" to "23:00", "wake_time" to "07:00") }
    }

    @After fun tearDown() {
        NightRefusals.clear()
        NightRefusals.log = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }
        NightGuard.reset()
        Events.clear()
        AppSettingWrites.clear()
    }

    @Test fun insideTheWindowTheAppsWriteIsRefusedWithTheWindowNamed() = runBlocking {
        NightGuard.clock = { LocalTime.of(2, 0) }
        val out = store.writeForApp(hr, "always", Actor.app("Heart rate sensor"), "heart rate sensor")
        // The window and the 2 hours after it.
        val why = "not changed during the night window 23:00 to 07:00, held until 09:00: it can cost the night's sleep record"
        assertEquals(WriteOutcome.Failed(why), out)
        coVerify(exactly = 0) { access.write(any(), any()) }
        val failed = Events.query(EventFilter(kinds = setOf(EventKind.WATCH_SETTING_CHANGE_FAILED))).single()
        assertEquals(why, failed.outcome?.why)
    }

    @Test fun outsideTheWindowAndForOtherSettingsItGoes() = runBlocking {
        NightGuard.clock = { LocalTime.of(12, 0) }
        assertEquals(WriteOutcome.Done, store.writeForApp(hr, "always", Actor.app("Heart rate sensor"), "heart rate sensor"))
        NightGuard.clock = { LocalTime.of(2, 0) }
        assertEquals(WriteOutcome.Done, store.writeForApp(SettingsCatalog.find("step_goal")!!, 9000, Actor.app("Units"), "units"))
    }

    private val lines = ArrayList<String>()

    private fun guardAll() {
        NightGuard.install { null }
        NightRefusals.clear()
        NightRefusals.log = { lines += it }
    }

    @Test fun anAutomaticLightWriteAtNightIsRefusedNotKeptAndNeverWrittenLater() = runBlocking {
        guardAll()
        val light = SettingsCatalog.find("auto_light")!!
        NightGuard.clock = { LocalTime.of(2, 0) }
        val why = "not changed during the night window 23:00 to 07:00, held until 09:00: it can cost the night's sleep record"
        assertEquals(WriteOutcome.Failed(why), store.writeForApp(light, false, Actor.routine("Watch light"), "Watch light: asleep"))
        assertEquals(WriteOutcome.Failed(why), store.writeForApp(light, true, Actor.routine("Watch light"), "Watch light: dark"))
        coVerify(exactly = 0) { access.write(any(), any()) }
        // No request in Activity for a refused write; said once this night.
        assertEquals(0, Events.query(EventFilter(kinds = setOf(EventKind.WATCH_SETTING_CHANGE_REQUESTED))).size)
        assertEquals(listOf("Night guard: auto_light not written, the night window ($why)"), lines)
        // The guard is over: nothing was kept, nothing goes by itself.
        NightGuard.clock = { LocalTime.of(9, 5) }
        coVerify(exactly = 0) { access.write(any(), any()) }
        assertEquals(WriteOutcome.Done, store.writeForApp(light, true, Actor.routine("Watch light"), "Watch light: dark"))
        coVerify(exactly = 1) { access.write(any(), any()) }
    }

    @Test fun thePersonsOwnChangeAtNightGoes() = runBlocking {
        guardAll()
        val light = SettingsCatalog.find("light_duration")!!
        NightGuard.clock = { LocalTime.of(2, 0) }
        assertEquals(true, store.writeForApp(light, "long", Actor.routine("Watch light"), "Watch light: dark") is WriteOutcome.Failed)
        assertEquals(WriteOutcome.Done, store.write(light, "short"))
        coVerify(exactly = 1) { access.write(any(), any()) }
    }

    @Test fun theHeartRateMeasurementIsStillRefusedAsARequest() = runBlocking {
        guardAll()
        NightGuard.clock = { LocalTime.of(2, 0) }
        assertEquals(true, store.writeForApp(hr, "always", Actor.app("Heart rate sensor"), "heart rate sensor") is WriteOutcome.Failed)
        assertEquals(1, Events.query(EventFilter(kinds = setOf(EventKind.WATCH_SETTING_CHANGE_FAILED))).size)
    }

    private class Mem : io.github.excusemi.pulsesquared.watch.KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }
}
