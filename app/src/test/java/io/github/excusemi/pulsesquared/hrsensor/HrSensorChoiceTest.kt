package io.github.excusemi.pulsesquared.hrsensor

import io.github.excusemi.pulsesquared.catalog.CatalogStore
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.events.EventFilter
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.plugins.AppSettingWrites
import io.github.excusemi.pulsesquared.testutil.OneLink
import io.github.excusemi.pulsesquared.testutil.TestWatchLink
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.mockk.coEvery
import io.mockk.mockk
import java.util.concurrent.Executor
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Who changed the heart rate sensor: a choice in the app is never told as, or taken back by, a change on the watch. */
@RunWith(RobolectricTestRunner::class)
class HrSensorChoiceTest {
    private val app = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.sink = {}
        AppSettingWrites.clear()
        TestWatchLink.install()
    }

    @After fun tearDown() {
        HrSensor.use(null)
        HrSensor.catalogOf = HrSensor::appCatalog
        Events.clear()
        AppSettingWrites.clear()
        Events.sink = { io.github.excusemi.pulsesquared.log.AppLog.eventLine(it) }
        TestWatchLink.release()
    }

    @Test fun aChoiceInTheAppIsNotToldAsChangedOnTheWatch() = runBlocking {
        var onWatch = "activities"
        val access = mockk<WatchSettingsAccess>(relaxed = true)
        coEvery { access.readSettings(any()) } answers { mapOf(HrSensor.KEY to onWatch) }
        val store = CatalogStore(access, OneLink.repository(), mockk(relaxed = true), app)
        val page = listOf(HrSensor.KEY, HrSensor.SETTING_ID).map { SettingsCatalog.find(it)!! }
        fun told() = Events.query(EventFilter(kinds = setOf(EventKind.WATCH_SETTING_CHANGED))).mapNotNull(EventText::line)
        HrSensor.use(Mode.WORKOUTS)
        store.read(page)
        // Chosen in the app and written by it.
        HrSensor.use(Mode.ALWAYS)
        onWatch = "always"
        AppSettingWrites.mark(HrSensor.KEY)
        assertEquals("always", store.read(page)[HrSensor.SETTING_ID])
        assertEquals(emptyList<String>(), told())
        // Changed on the watch itself: told, once.
        onWatch = "off"
        store.read(page)
        assertEquals(1, told().size)
        assertTrue(told().single(), told().single().startsWith("Changed on the watch: Heart rate measurement"))
    }

    /** By the path of a connection: the watch is read, what changed on it followed, the choice written. */
    @Test fun whatTheWatchHadBeforeTheChoiceDoesNotTakeItBack() = runBlocking {
        var onWatch = "always"
        val access = mockk<WatchSettingsAccess>(relaxed = true)
        coEvery { access.readSettings(any()) } answers { mapOf(HrSensor.KEY to onWatch) }
        val store = CatalogStore(access, OneLink.repository(), mockk(relaxed = true), app)
        val catalog = mockk<CatalogStore>()
        coEvery { catalog.read(any()) } coAnswers { store.read(firstArg()) }
        // By night the choice is not written yet: the test does not count on it.
        coEvery { catalog.writeForApp(any(), any(), any(), any(), any()) } answers { onWatch = secondArg<Any>().toString(); WriteOutcome.Done }
        HrSensor.catalogOf = { catalog }
        suspend fun connection() = withContext(PerWatch.element("AA:00:00:00:00:01")) { HrSensor.atConnection(app) }
        HrSensor.use(Mode.ALWAYS)
        connection()
        // Off on the watch while it is away, then a choice in the app: the first read after it finds the older change.
        onWatch = "off"
        HrSensor.choose(app, Mode.WORKOUTS.id)
        connection()
        assertEquals(Mode.WORKOUTS, HrSensor.mode.value)
        connection()
        assertEquals("the same event at the next connection", Mode.WORKOUTS, HrSensor.mode.value)
        // A later read finds another value: changed on the watch after the choice.
        delay(20)
        onWatch = "always"
        connection()
        assertEquals(Mode.ALWAYS, HrSensor.mode.value)
    }
}
