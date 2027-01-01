package io.github.excusemi.pulsesquared.watchreset

import android.app.Application
import android.content.Context
import io.github.excusemi.pulsesquared.autoface.AutoFaceInput
import io.github.excusemi.pulsesquared.autoface.AutoFaceRunner
import io.github.excusemi.pulsesquared.catalog.CatalogStore
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.LiveConditions
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.RuleState
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenRunner
import io.github.excusemi.pulsesquared.conditions.WhenStore
import io.github.excusemi.pulsesquared.data.repository.Watches
import io.github.excusemi.pulsesquared.di.AppEntryPoint
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventFilter
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.UserRequests
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.RecentWords
import io.github.excusemi.pulsesquared.log.Words
import io.github.excusemi.pulsesquared.nightwindow.EarlyNight
import io.github.excusemi.pulsesquared.nightwindow.EarlyNightRunner
import io.github.excusemi.pulsesquared.notifications.DndVibrate
import io.github.excusemi.pulsesquared.notifications.DndVibrateState
import io.github.excusemi.pulsesquared.notifications.PhoneDnd
import io.github.excusemi.pulsesquared.plugins.AppSettingWrites
import io.github.excusemi.pulsesquared.routines.SettingValue
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.routines.WhileRunner
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmStore
import io.github.excusemi.pulsesquared.testutil.OneLink
import io.github.excusemi.pulsesquared.testutil.TestWatchLink
import io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.ui.watchreset.WatchResetUi
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.wakeup.Held
import io.github.excusemi.pulsesquared.wakeup.SlotValue
import io.github.excusemi.pulsesquared.wakeup.SmartValue
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakeUpStore
import io.github.excusemi.pulsesquared.wakeup.WatchAlarmMapper
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import io.github.excusemi.pulsesquared.watchvalues.WatchSetting
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.Executor
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.avmedia.gshockapi.io.SettingWriteResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Putting the old settings back with the app's own parts: the catalog and its queue, the quiet night, the heart rate
 * sensor, the routines, Do Not Disturb and the store on disk. Only the watch behind [WatchSettingsAccess] is made up,
 * and so are all values.
 */
@RunWith(RobolectricTestRunner::class)
class WatchResetRunnerTest {
    private val address = "AA:00:00:00:00:01"
    private val w = WatchIds.of(address)
    private lateinit var app: Application
    private lateinit var catalog: CatalogStore

    private val old: Map<String, Any> = mapOf("auto_light" to true, "light_duration" to "long", "notification_sound_mode" to "custom_per_event", "hr_measurement" to "always",
        "step_goal" to 6500, "profile_height_cm" to 171, "night_start" to "23:30", "night_end" to "07:30")
    private val light = setOf("auto_light", "light_duration")

    /** The watch: its settings, whether it answers, and how it takes a write. */
    private val watch = HashMap<String, Any>(old)
    private var masks = "01000300"
    private var modes = "0A"
    private var answers = true
    private var up = true
    private var busy = false

    /** Runs when the watch has answered a read, before the app has the values. */
    @Volatile private var afterRead: (List<String>) -> Unit = {}
    private var result: (String) -> SettingWriteResult = { SettingWriteResult.Done }

    private val logs = ArrayList<String>()
    private val written = ArrayList<String>()
    private var reads = 0
    private var at: LocalDateTime = LocalDateTime.of(2026, 5, 4, 12, 0)

    private fun put(s: WatchSetting, v: Any): SettingWriteResult = result(s.key).also {
        written += s.key
        // As the app's own write path does: a write without an answer counts as gone out too.
        if (it !is SettingWriteResult.Failed) AppSettingWrites.mark(s.key, v)
        if (it == SettingWriteResult.Done) watch[s.key] = v
    }

    private val access = mockk<WatchSettingsAccess>(relaxed = true).also { a ->
        every { a.isBusy } answers { busy }
        coEvery { a.readSettings(any()) } answers {
            if (firstArg<List<WatchSetting>>().none { it.key.startsWith("smart_alarm") }) reads++
            val l = firstArg<List<WatchSetting>>()
            if (answers && l.any { it.code == 0x42 }) WatchResets.alerts(w, frame())
            l.associate { it.key to if (answers) watch[it.key] else null }.also { afterRead(l.map { s -> s.key }) }
        }
        coEvery { a.read(0x42, any()) } answers { frame() }
        coEvery { a.write(any(), any()) } answers { put(firstArg(), secondArg()) }
        coEvery { a.writeTogether(any()) } answers {
            val l = firstArg<List<Pair<WatchSetting, Any>>>()
            l.map { (s, v) -> put(s, v) }.first()
        }
        coEvery { a.update(0x42, any(), any(), any(), any(), any()) } answers {
            val to = thirdArg<(ByteArray) -> ByteArray?>()(frame())!!
            masks = WatchResets.alertsOf(to)!!
            modes = "%02X".format(to[1])
            written += WatchResets.ALERTS
            WatchResets.alerts(w, frame())
            SettingWriteResult.Done
        }
    }

    private fun frame() = "42$modes$masks".chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Before fun setUp() {
        app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences(WatchResets.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.sink = {}
        AppSettingWrites.clear()
        TestWatchLink.install(address)
        PerWatch.linkUp(address)
        PerWatch.onWatch = { a, block -> withContext(PerWatch.element(a)) { block() } }
        mockkObject(Watches)
        every { Watches.connected(any()) } answers { up }
        catalog = CatalogStore(access, OneLink.repository(), mockk(relaxed = true), app)
        val entry = mockk<AppEntryPoint>(relaxed = true)
        every { entry.catalog() } returns catalog
        every { entry.sessions() } throws IllegalStateException("no sessions here")
        mockkStatic("io.github.excusemi.pulsesquared.di.AppEntryPointKt")
        every { any<Context>().appEntry() } returns entry
        HrSensor.catalogOf = { catalog }
        NightGuard.install { null }
        NightGuard.clock = { at.toLocalTime() }
        NightGuard.date = { at.toLocalDate() }
        start()
        read(old.keys + "watch_face")
    }

    /** The app (again): only what is on disk is known. */
    private fun start() {
        WatchResets.clear()
        WatchResets.clock = { at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }
        WatchResets.log = { logs += it }
        WatchResetRunner.install(app)
        if (!looks) WatchResets.onSuspect = {}
    }

    private val passGaps = WatchResetRunner.AGAIN_MS
    private val dndGaps = DndVibrate.AGAIN_MS
    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(10) }
    }

    /** Whether a first sign of a reset reads the other settings by itself; the tests of the rest drive the reads themselves. */
    private var looks = false

    @After fun tearDown() {
        // The app of this test goes on beside the next one else, on its watch.
        AutoFaceRunner.resetForTest()
        WhileRunner.resetForTest()
        WatchResetRunner.AGAIN_MS = passGaps
        DndVibrate.AGAIN_MS = dndGaps
        PhoneDnd.filter = { PhoneDnd.ALL }
        PerWatch.resetForTest()
        PerWatch.onWatch = { _, block -> block() }
        HrSensor.use(null)
        HrSensor.catalogOf = HrSensor::appCatalog
        SmartAlarmRunner.clock = { java.time.ZonedDateTime.now() }
        WatchResets.clear()
        NightGuard.reset()
        TestWatchLink.release()
        AppSettingWrites.clear()
        Events.clear()
        Events.sink = { io.github.excusemi.pulsesquared.log.AppLog.eventLine(it) }
        unmockkAll()
    }

    private fun <T> onWatch(block: suspend () -> T): T = runBlocking { withContext(PerWatch.element(address)) { block() } }
    private fun read(keys: Collection<String>) = onWatch { catalog.read(keys.mapNotNull(SettingsCatalog::find)) }
    private fun time(h: Int, m: Int, day: Int = 0) { at = LocalDateTime.of(LocalDate.of(2026, 5, 4).plusDays(day.toLong()), LocalTime.of(h, m)) }

    /** The reset and the first reads after it: the step goal, the height and the night's hours are not read yet. */
    private fun reset() {
        factory()
        for (k in listOf(light, setOf("notification_sound_mode"), setOf("hr_measurement"))) read(k)
        assertNotNull(WatchResets.of(w)?.trippedAt)
        reads = 0
    }

    private fun factory() {
        old.keys.filter { it != "profile_height_cm" }.forEach { watch[it] = WatchResets.FACTORY.getValue(it) }
        watch["profile_height_cm"] = 160
        masks = "FF7FFF7F"
    }

    /** The tap on Put back, without the link's own coroutine: [connect] is the connection. */
    private fun tap() = assertTrue(WatchResets.putBack(w))
    private fun connect() = onWatch { WatchResetRunner.resume(address) { up } }
    private fun relink() { PerWatch.linkDown(address); PerWatch.linkUp(address) }
    private fun card() = WatchResetUi.of(WatchResets.of(w), WatchResets.items(w), false, Words.English, { it }, { WatchResetRunner.heldAtNight(w, it) })
    private fun allBack() {
        assertEquals(old, watch.filterKeys { it in old })
        assertEquals("01000300", masks)
        assertNull("nothing is kept any more", WatchResets.of(w))
        assertNull(card())
        assertTrue("the person is told", w in WatchResets.done.value)
    }

    @Test fun nothingIsReadOrWrittenBeforeTheTap() {
        reset()
        assertEquals("light 2, sound, heart rate, alerts", 5, card()!!.rows.size)
        connect(); connect()
        assertEquals("the rest is read once, for the list and to be sure", 1, reads)
        assertTrue(written.isEmpty())
        assertEquals("On" to "Off", card()!!.rows.first { it.name == "Auto light" }.let { it.old to it.now })
    }

    @Test fun oneTapPutsEverythingBackAlsoWhatWasNotReadYet() {
        reset()
        tap()
        connect()
        allBack()
        assertEquals("each once", (old.keys + WatchResets.ALERTS).sorted(), written.sorted())
        assertTrue(logs.any { it.startsWith("Watch reset: put back ") && "Height" in it && "Alerts per event" in it })
        assertTrue("no body value in a line", logs.none { "171" in it || "160" in it })
    }

    @Test fun theBluetoothSettingsAreReadOnceAfterTheTapAndNeverWritten() {
        var asked = 0
        coEvery { access.read(0x11, any()) } answers { asked++; byteArrayOf(0x11, 0x01) }
        reset()
        connect()
        assertEquals("not before the tap", 0, asked)
        time(23, 45)
        tap(); connect(); connect()
        time(12, 0, day = 1)
        connect()
        assertEquals(1, asked)
        coVerify(exactly = 0) { access.update(0x11, any(), any(), any(), any(), any()) }
    }

    /** Must 1: the watch is read a day after the reset for the list, and nothing of before is lost. */
    @Test fun theListADayLaterHasEveryOldValue() {
        reset()
        time(13, 30, day = 1)
        runBlocking { WatchResetRunner.readForList(address) }
        assertEquals(2, card()!!.rows.count { it.name in setOf("Height", "Step goal") })
        assertEquals(1, reads)
        runBlocking { WatchResetRunner.readForList(address) }
        assertEquals("the list is whole: read once", 1, reads)
        tap()
        connect()
        allBack()
    }

    @Test fun theListIsNotReadAtNightAndAFailedReadIsTriedAgain() {
        reset()
        time(1, 0, day = 1)
        runBlocking { WatchResetRunner.readForList(address) }
        assertEquals(0, reads)
        time(12, 0, day = 1)
        answers = false
        repeat(5) { runBlocking { WatchResetRunner.readForList(address) } }
        assertEquals(WatchResets.MAX_TRIES, reads)
        assertTrue("step_goal" in WatchResets.of(w)!!.known)
    }

    // ---- Must 2: whose a setting is ----

    private var snap = ConditionsSnapshot(LocalDateTime.of(2026, 5, 4, 12, 0), dnd = true)
    private fun routine() {
        mockkConstructor(LiveConditions::class)
        every { anyConstructed<LiveConditions>().snapshot() } answers { snap }
        mockkStatic("io.github.excusemi.pulsesquared.ui.catalog.CategoryViewModelKt")
        every { watchCapabilities(any()) } returns io.github.excusemi.pulsesquared.catalog.TestCaps.GBX_H5600
        WhileRunner.store(app).put(w, WhileRoutine("w1", "My light", light.toList(), ValueRules(listOf(
            ValueRule(mapOf("auto_light" to "on", "light_duration" to "long"), Rule(listOf(Condition.Dnd()))),
        ), mapOf("auto_light" to "off", "light_duration" to "short")), on = true))
        check()
    }
    private fun check() = runBlocking { WhileRunner.check(app) }

    /** An "only when worn" routine (log of 12-31): the watch is taken off while the check reads it, seconds before its write. */
    @Test fun takenOffDuringTheCheckNothingIsWritten() {
        var worn = true
        mockkObject(io.github.excusemi.pulsesquared.autolight.AutoLightRunner)
        every { io.github.excusemi.pulsesquared.autolight.AutoLightRunner.worn(any(), any(), any()) } answers { worn }
        routine()
        WhileRunner.store(app).put(w, WhileRunner.store(app).all(w).single { it.id == "w1" }.copy(onlyWorn = true))
        snap = snap.copy(dnd = false)
        written.clear()
        afterRead = { worn = false }
        check()
        assertTrue("$written", written.isEmpty())
        // Worn again: the same case is set after all.
        afterRead = {}
        worn = true
        check()
        assertEquals(false to "short", watch["auto_light"] to watch["light_duration"])
    }

    /** The same after a reset: nothing was written, so the old values go on waiting to be put back. */
    @Test fun takenOffDuringTheCheckTheOldValuesStayWaiting() {
        var worn = true
        mockkObject(io.github.excusemi.pulsesquared.autolight.AutoLightRunner)
        every { io.github.excusemi.pulsesquared.autolight.AutoLightRunner.worn(any(), any(), any()) } answers { worn }
        routine()
        val r = WhileRunner.store(app).all(w).single { it.id == "w1" }
        WhileRunner.store(app).put(w, r.copy(onlyWorn = true, cases = r.cases.copy(otherwise = mapOf("auto_light" to "off", "light_duration" to "long"))))
        reset()
        snap = snap.copy(dnd = false)
        afterRead = { worn = false }
        check()
        assertTrue("$written", written.isEmpty())
        assertTrue(WatchResets.pending(w, "auto_light"))
        assertTrue(WatchResets.pending(w, "light_duration"))
        afterRead = {}
        worn = true
        check()
        assertFalse("worn again: the new case owns them", WatchResets.pending(w, "auto_light"))
        assertEquals("long", watch["light_duration"])
    }

    @Test fun aRoutineWhoseNewCaseWantsTheFactoryValueKeepsIt() {
        routine()
        reset()
        check()
        assertTrue("the same case: waits for the answer", WatchResets.pending(w, "auto_light"))
        // Its other case wants what the watch has: nothing to write, and the old value was the first one's.
        snap = snap.copy(dnd = false)
        check()
        assertTrue(written.isEmpty())
        tap()
        connect()
        assertEquals(false to "short", watch["auto_light"] to watch["light_duration"])
        assertEquals("always", watch["hr_measurement"])
        assertNull(WatchResets.of(w))
    }

    @Test fun aRoutineInTheSameCaseGetsItsValueBackAndGoesOn() {
        routine()
        reset()
        tap()
        connect()
        allBack()
        written.clear()
        check()
        assertTrue(written.isEmpty())
        snap = snap.copy(dnd = false)
        check()
        assertEquals(light, written.toSet())
    }

    @Test fun doNotDisturbHoldsTheSoundAndThePersonsValueComesBack() {
        val ws = AppStores.watchStore(app)
        watch["notification_sound_mode"] = "off"
        AppSettingWrites.mark("notification_sound_mode", "off")
        read(setOf("notification_sound_mode"))
        DndVibrate.saveState(ws, w, DndVibrateState(true, mapOf("notification_sound_mode" to "custom_per_event"), mapOf("notification_sound_mode" to "off")))
        reset()
        assertEquals("custom_per_event", WatchResets.heldValue(w, "notification_sound_mode"))
        tap()
        connect()
        allBack()
        assertEquals("Do Not Disturb starts afresh from the person's value", DndVibrateState(), DndVibrate.state(ws, w))
    }

    @Test fun theHoursAnEarlyNightMovedAreNotTheOldOnes() {
        val ws = AppStores.watchStore(app)
        EarlyNightRunner.Store(ws).setMove(w, EarlyNight.Move(21 * 60, 7 * 60 + 30, 23 * 60 + 30, 7 * 60 + 30))
        assertEquals("23:30", WatchResetRunner.setAside(ws, w, "night_start"))
        assertNull(WatchResetRunner.setAside(ws, w, "step_goal"))
        EarlyNightRunner.Store(ws).setMove(w, null)
        assertNull(WatchResetRunner.setAside(ws, w, "night_start"))
    }

    /** The alert page writes the sound's block itself: its change is the app's, never one made on the watch. */
    @Test fun aChangeOnTheAlertPageIsTheAppsOwn() {
        val vm = io.github.excusemi.pulsesquared.ui.watchhealth.NotificationSettingsViewModel(access, app)
        fun settled() { val end = System.currentTimeMillis() + 10_000
            do { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10) } while (vm.ui.value.working && System.currentTimeMillis() < end) }
        settled()
        assertNotNull(vm.ui.value.sounds)
        vm.setAlerts(false)
        settled()
        assertEquals("both off", "00", modes)
        watch["notification_sound_mode"] = "off"
        read(setOf("notification_sound_mode"))
        val told = Events.query(EventFilter(kinds = setOf(EventKind.WATCH_SETTING_CHANGED))).filter { it.fields["notification_sound_mode"]?.value == "off" }
        assertEquals(listOf<Any?>("WRITE"), told.map { it.fields[EventText.CHANGE]?.value })
        assertTrue(WatchResets.of(w)?.entries.orEmpty().values.all { it.own })
    }

    private fun dnd(on: Boolean) {
        mockkConstructor(LiveConditions::class)
        every { anyConstructed<LiveConditions>().snapshot() } answers { snap }
        snap = snap.copy(dnd = on)
        val entry = mockk<SmartAlarmRunner.WatchEntry>(relaxed = true)
        every { entry.catalog() } returns catalog
        mockkStatic(dagger.hilt.android.EntryPointAccessors::class)
        every { dagger.hilt.android.EntryPointAccessors.fromApplication(any(), SmartAlarmRunner.WatchEntry::class.java) } returns entry
    }

    /** A When rule while the card waits: its new switch is its own, also at the factory value; without one the old value comes back. */
    @Test fun aWhenRuleWhoseSwitchWantsTheFactoryValueKeepsIt() {
        for (switched in listOf(true, false)) {
            dnd(true)
            watch["hourly_signal"] = true
            AppSettingWrites.mark("hourly_signal", true)
            read(setOf("hourly_signal"))
            val st = WhenStore(AppStores.watchStore(app))
            st.saveChoice(w, WhenFeature.HOURLY_SIGNAL, WhenChoice(on = true, custom = Rule(listOf(Condition.Dnd()))))
            st.saveState(w, WhenFeature.HOURLY_SIGNAL, RuleState(value = true))
            watch["hourly_signal"] = WatchResets.FACTORY.getValue("hourly_signal")
            assertEquals(false, watch["hourly_signal"])
            reset()
            read(setOf("hourly_signal"))
            assertEquals(true, WatchResets.heldValue(w, "hourly_signal"))
            written.clear()
            if (switched) dnd(false)
            runBlocking { WhenRunner.check(app) }
            assertEquals("the same switch waits for the answer", if (switched) listOf("hourly_signal") else emptyList<String>(), written.toList())
            tap()
            connect()
            assertEquals(!switched, watch["hourly_signal"])
            allBack()
            st.saveChoice(w, WhenFeature.HOURLY_SIGNAL, WhenChoice())
        }
    }

    /** The automatic face shows another face while the card waits: that one stays, the rest comes back. */
    @Test fun theAutomaticFaceKeepsItsNewFaceWhileTheCardWaits() {
        dnd(true)
        watch["watch_face"] = "steps"; watch["custom_slot"] = "steps"
        read(setOf("watch_face", "custom_slot"))
        mockkStatic("io.github.excusemi.pulsesquared.ui.catalog.CategoryViewModelKt")
        every { watchCapabilities(any()) } returns io.github.excusemi.pulsesquared.catalog.TestCaps.GBX_H5600
        WhileRunner.store(app).put(w, WhileRoutine(WhileRoutine.FACE, "Watch face", listOf("watch_face", "custom_slot"), ValueRules(listOf(
            ValueRule(mapOf("watch_face" to "steps", "custom_slot" to SettingValue.LEAVE), Rule(listOf(Condition.Dnd()))),
        ), mapOf("watch_face" to "time_only", "custom_slot" to SettingValue.LEAVE)), on = true))
        try {
            val now = System.currentTimeMillis()
            // Worn: a face goes to a worn watch only.
            runBlocking { AutoFaceRunner.connected(app); AutoFaceRunner.step(app, AutoFaceInput.Values(now, 900, 70, 6500, null, null, null, hrAt = now, stepsAt = now)) }
            assertEquals("steps", watch["watch_face"])
            reset()
            watch["watch_face"] = WatchResets.FACTORY.getValue("watch_face")
            read(setOf("watch_face"))
            assertEquals("steps", WatchResets.heldValue(w, "watch_face"))
            dnd(false)
            runBlocking { AutoFaceRunner.clock(app) }
            assertFalse("the app's new face, which the reset watch shows already", WatchResets.pending(w, "watch_face"))
            tap()
            connect()
            assertEquals("time_only", watch["watch_face"])
            allBack()
        } finally { AutoFaceRunner.resetForTest() }
    }

    // ---- Must 3 ----

    @Test fun aHeartRateChoiceInTheAppIsWrittenWhileTheCardWaitsAndStays() {
        // By day: the sensor's own clock is the real one, and in the factory night (22:00 on) the choice waits for the morning.
        mockkObject(NightGuard)
        every { NightGuard.local(any()) } answers { at }
        HrSensor.choose(app, HrSensor.Mode.ALWAYS.id)
        onWatch { HrSensor.atConnection(app) }
        reset()
        onWatch { HrSensor.atConnection(app) }
        assertEquals("waits for the answer", "activities", watch["hr_measurement"])
        HrSensor.choose(app, HrSensor.Mode.OFF.id)
        onWatch { HrSensor.atConnection(app) }
        assertEquals("off", watch["hr_measurement"])
        tap()
        connect()
        assertEquals("off", watch["hr_measurement"])
        assertEquals(HrSensor.Mode.OFF.id, HrSensor.keptFor(app, w))
        assertEquals(true, watch["auto_light"])
    }

    @Test fun theSensorChoiceComesBackBeforeItsMeasurement() {
        HrSensor.choose(app, HrSensor.Mode.ALWAYS.id)
        onWatch { HrSensor.atConnection(app) }
        reset()
        // Taken over as a change on the watch before the reset was noticed.
        val st = AppStores.LocalKeyValueStore(app)
        PerWatch.featureStore(app, st, w).put("hr_sensor", HrSensor.Mode.WORKOUTS.id)
        HrSensor.use(HrSensor.Mode.WORKOUTS)
        var choice: String? = null
        result = { if (it == "hr_measurement") choice = HrSensor.keptFor(app, w); SettingWriteResult.Done }
        tap()
        connect()
        assertEquals("before the write, so an app that ends in between has it", HrSensor.Mode.ALWAYS.id, choice)
        allBack()
    }

    // ---- The night, the link, the busy watch ----

    @Test fun theNightHoldsItsSettingsAndIsReadOnce() {
        time(4, 58)
        reset()
        time(5, 20)
        tap()
        connect()
        assertEquals(setOf("notification_sound_mode", "step_goal", "profile_height_cm", WatchResets.ALERTS), written.toSet())
        assertEquals(5, card()!!.night.size)
        assertTrue(logs.any { "held until the night is read" in it })
        // A new link in the same night asks the watch nothing, also after a restart of the app.
        val before = reads
        connect(); start(); connect()
        assertEquals(before, reads)
        // The factory night is over at 06:00, the person's at 07:30 and two hours more.
        time(8, 30); connect()
        assertEquals(before, reads)
        time(9, 45); connect()
        allBack()
    }

    @Test fun anEveningInsideTheFactoryHoursIsGuardedToo() {
        reset()
        time(22, 30)
        tap()
        connect()
        assertTrue(written.none { it in NightGuard.GUARDED })
        assertTrue("step_goal" in written)
    }

    @Test fun aLostLinkGoesOnAtTheNextOne() {
        reset()
        up = false
        tap()
        connect()
        assertTrue(written.isEmpty())
        up = true
        result = { if (it == "step_goal") SettingWriteResult.Failed(SettingReasons.WRITE_FAILED) else SettingWriteResult.Done }
        connect()
        assertEquals(listOf("Step goal"), card()!!.link)
        result = { SettingWriteResult.Done }
        connect()
        allBack()
    }

    @Test fun aBusyWatchIsLeftAloneAndServedOnceItIsFree() {
        reset()
        busy = true
        tap()
        connect()
        assertEquals(0, reads)
        assertTrue(written.isEmpty())
        busy = false
        val end = System.currentTimeMillis() + 20_000
        while (WatchResets.of(w) != null && System.currentTimeMillis() < end) Thread.sleep(50)
        allBack()
    }

    // ---- What the watch does not take ----

    @Test fun aRefusalIsSaidAndTriedAgainOnlyByTheTap() {
        reset()
        result = { if (it == "step_goal") SettingWriteResult.Failed(SettingReasons.NOT_KEPT) else SettingWriteResult.Done }
        tap()
        connect()
        assertEquals(listOf("Step goal" to SettingReasons.NOT_KEPT), card()!!.failed)
        written.clear(); reads = 0
        connect()
        assertTrue(written.isEmpty())
        assertEquals(0, reads)
        result = { SettingWriteResult.Done }
        tap()
        connect()
        assertEquals(listOf("step_goal"), written)
        allBack()
    }

    @Test fun aWriteWithoutAnAnswerKeepsTheOldValueUntilItIsSeen() {
        reset()
        result = { if (it == "step_goal") SettingWriteResult.Unconfirmed else SettingWriteResult.Done }
        tap()
        connect()
        assertEquals("the watch still has the factory value", 6500, WatchResets.heldValue(w, "step_goal"))
        result = { SettingWriteResult.Done }
        connect()
        allBack()
    }

    @Test fun afterThreeTriesTheCardSaysSoAndNothingIsReadAnyMore() {
        reset()
        tap()
        result = { if (it == "step_goal") SettingWriteResult.Unconfirmed else SettingWriteResult.Done }
        repeat(WatchResets.MAX_TRIES) { relink(); connect() }
        assertEquals(listOf("Step goal"), card()!!.failed.map { it.first })
        reads = 0
        repeat(5) { connect() }
        assertEquals(0, reads)
        result = { SettingWriteResult.Done }
        tap()
        connect()
        allBack()
    }

    @Test fun aWatchThatGivesNothingIsAskedThreeTimes() {
        reset()
        tap()
        answers = false
        repeat(6) { relink(); connect() }
        assertEquals(WatchResets.MAX_TRIES, reads)
        assertTrue("what was never read is named too", "Height" in card()!!.failed.map { it.first })
        answers = true
        tap()
        connect()
        allBack()
    }

    @Test fun aSettingSetAgainMeanwhileStays() {
        reset()
        watch["step_goal"] = 9000
        onWatch { catalog.write(SettingsCatalog.find("auto_light")!!, true) }
        onWatch { catalog.write(SettingsCatalog.find("light_duration")!!, "short") }
        tap()
        connect()
        assertEquals(9000, watch["step_goal"])
        assertEquals("short", watch["light_duration"])
        assertEquals("always", watch["hr_measurement"])
        assertNull(WatchResets.of(w))
    }

    // ---- A second reset ----

    @Test fun aSecondResetWhileTheFirstIsPutBack() {
        time(5, 20)
        reset()
        tap()
        connect()
        assertEquals(6500, watch["step_goal"])
        // Again, before the night's settings went: everything done is open again, with the old values.
        factory()
        read(setOf("step_goal", "notification_sound_mode", "profile_height_cm"))
        assertEquals(6500, WatchResets.heldValue(w, "step_goal"))
        time(9, 45)
        connect()
        allBack()
    }

    @Test fun aSecondResetRightAfterTheFirstWasPutBackIsNoticed() {
        reset()
        tap()
        connect()
        allBack()
        reset()
        assertEquals("custom_per_event", WatchResets.heldValue(w, "notification_sound_mode"))
        tap()
        connect()
        allBack()
    }

    // ---- The app ends in between ----

    @Test fun theAppMayEndAtEveryStep() {
        factory()
        read(light); start()
        read(setOf("notification_sound_mode")); start()
        read(setOf("hr_measurement"))
        assertNotNull("noticed", WatchResets.of(w)?.trippedAt)
        start()
        assertEquals(6500, WatchResets.of(w)!!.known["step_goal"])
        up = false
        tap(); connect(); start()
        up = true
        // It ends in the middle of the writes, once.
        result = { if (it == "step_goal") throw IllegalStateException("the app ended") else SettingWriteResult.Done }
        connect(); start()
        // It ends after the writes, before they are seen on the watch.
        result = { s -> if (s == "profile_height_cm") answers = false; SettingWriteResult.Done }
        connect(); start()
        assertNotNull("not seen yet: the old values are still there", WatchResets.of(w))
        answers = true
        result = { SettingWriteResult.Done }
        connect()
        allBack()
    }

    @Test fun theLogNeverSaysABodyValueThatWasPutBack() = runBlocking {
        UserRequests.run(EventKind.WATCH_SETTING_CHANGE_REQUESTED, RecentWords.settingFields(mapOf("profile_height_cm" to 171)), { CatalogStore.outcomeOf(it) },
            actor = Actor.user(), reason = WatchResets.REASON) { io.github.excusemi.pulsesquared.catalog.WriteOutcome.Done as io.github.excusemi.pulsesquared.catalog.WriteOutcome }
        assertEquals("Height", EventText.logWords(Events.query(EventFilter(kinds = setOf(EventKind.WATCH_SETTING_CHANGE_DONE))).single()))
    }

    @Test fun theMessageThatEverythingIsBackStaysUntilItIsClosed() {
        reset()
        tap()
        connect()
        allBack()
        start()
        WatchResets.of(w)
        assertTrue("also after a restart", w in WatchResets.done.value)
        WatchResets.closeDone(w)
        start()
        WatchResets.of(w)
        assertTrue(WatchResets.done.value.isEmpty())
    }

    // ---- The first signs: the other settings are read once ----

    private fun looking() { looks = true; WatchResetRunner.install(app) }
    private fun until(what: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + 15_000
        while (!what() && System.currentTimeMillis() < end) Thread.sleep(20)
        return what()
    }
    private fun tripped() = WatchResets.of(w)?.trippedAt != null

    /** The tester's round: after the reset the app reads only the light and the heart rate by itself. */
    @Test fun twoSignsReadTheOtherSettingsAndTheCardComesByItself() {
        looking()
        factory()
        read(light)
        assertFalse(tripped())
        read(setOf("hr_measurement"))
        assertTrue(until(::tripped))
        assertEquals("the two reads and one look", 4, reads)
        assertEquals("the list is whole", emptyMap<String, Any>(), WatchResets.of(w)!!.known.filterKeys { it != "watch_face" })
        tap()
        connect()
        allBack()
    }

    @Test fun inTheQuietNightTheLookWaitsForTheMorning() {
        looking()
        time(4, 58)
        factory()
        read(light); read(setOf("hr_measurement"))
        connect()
        Thread.sleep(200)
        assertEquals(3, reads)
        time(9, 45)
        connect()
        assertTrue(tripped())
        assertEquals(4, reads)
    }

    @Test fun aChangeByHandIsLookedAtOnce() {
        looking()
        watch["auto_light"] = false; watch["hr_measurement"] = "activities"
        read(setOf("auto_light")); read(setOf("hr_measurement"))
        assertTrue(until { logs.any { "ruled out" in it } })
        val n = reads
        repeat(3) { read(light); read(setOf("hr_measurement")); connect() }
        assertEquals("no look any more", n + 6, reads)
        assertFalse(tripped())
    }

    @Test fun withoutASignNothingIsRead() {
        looking()
        val n = reads
        WatchResets.timeAsked(w)
        repeat(3) { connect() }
        watch["step_goal"] = 7000
        read(setOf("step_goal")); connect()
        Thread.sleep(100)
        assertEquals(n + 1, reads)
    }

    // ---- The wake-up alarms: the app's own plan, back without an answer ----

    private val alarmLines = java.util.Collections.synchronizedList(ArrayList<String>())
    private val slots = java.util.Collections.synchronizedList(MutableList(4) { SlotValue(false, 720) })
    private val alarmReads = java.util.concurrent.atomic.AtomicInteger()
    private var afterSlots: () -> Unit = {}
    private fun smart() = SmartValue(watch["smart_alarm"] == true, SmartAlarmRunner.minutesOf(watch["smart_alarm_time"].toString())!!, watch["smart_alarm_window_min"] as Int)
    private fun smart(v: SmartValue) { watch["smart_alarm"] = v.on; watch["smart_alarm_time"] = "%02d:%02d".format(v.minutes / 60, v.minutes % 60); watch["smart_alarm_window_min"] = v.window }
    private fun checkAlarms(why: String = "the watch connected") = onWatch { SmartAlarmRunner.connected(app, why) }

    /** The app's alarm at [inMinutes] from now, on the watch. The app's own alarms go by the real clock. */
    private fun plan(inMinutes: Long, window: Int = 45): Pair<SmartValue, SlotValue> {
        WatchResets.clock = System::currentTimeMillis
        SmartAlarmStore(AppStores.watchStore(app)).save(w, io.github.excusemi.pulsesquared.smartalarm.WatchAlarmState())
        mockkObject(AppLog)
        every { AppLog.log(any(), any()) } answers { alarmLines += secondArg<String>(); Unit }
        val entry = mockk<SmartAlarmRunner.WatchEntry>(relaxed = true)
        every { entry.catalog() } returns catalog
        coEvery { entry.repository().getAlarms() } answers {
            alarmReads.incrementAndGet()
            ArrayList(slots.map { org.avmedia.gshockapi.model.Alarm(it.minutes / 60, it.minutes % 60, it.on) })
        }
        every { entry.names().get(any()) } returns ""
        every { entry.features().getAlarmCount() } returns 4
        every { entry.alarms().byDriver() } returns true
        coEvery { entry.alarms().write(any(), any(), any()) } answers {
            firstArg<List<org.avmedia.gshockapi.model.Alarm>>().forEachIndexed { i, a -> slots[i] = SlotValue(a.enabled, a.hour * 60 + a.minute) }
            afterSlots()
            true
        }
        mockkStatic(dagger.hilt.android.EntryPointAccessors::class)
        every { dagger.hilt.android.EntryPointAccessors.fromApplication(any(), SmartAlarmRunner.WatchEntry::class.java) } returns entry
        every { Watches.name() } returns "CASIO GBX-H5600"
        val t = SmartAlarmRunner.clock().plusMinutes(inMinutes).withSecond(0).withNano(0)
        WakeUpStore(app).saveAlarms(listOf(WakeAlarm("a1", time = t.toLocalTime(), window = window)))
        smart(SmartValue(false, 420, 30))
        slots.replaceAll { SlotValue(false, 720) }
        read(setOf("smart_alarm", "smart_alarm_time", "smart_alarm_window_min"))
        checkAlarms()
        val m = t.hour * 60 + t.minute
        val want = SmartValue(true, m, window) to SlotValue(true, (m + 3) % 1440)
        assertEquals(alarmLines.toString(), want, smart() to slots[3])
        alarmLines.clear(); alarmReads.set(0)
        return want
    }

    private fun factoryAlarms() { smart(WatchAlarmMapper.FACTORY_SMART); slots.replaceAll { WatchAlarmMapper.FACTORY_SLOT } }
    private fun saved() = SmartAlarmStore(AppStores.watchStore(app)).load(w)
    private fun line(text: String) = synchronized(alarmLines) { alarmLines.count { text in it } }

    /** A write of the wake-up alarms asks for the short connection interval at once; a check that finds them as planned does not. */
    @Test fun aWakeUpAlarmWriteAsksTheShortIntervalAtOnce() {
        val api = mockk<org.avmedia.gshockapi.WatchApi>(relaxed = true)
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        coEvery { api.withShortInterval<Any?>(any(), any()) } coAnswers { asked += firstArg<String>(); secondArg<suspend () -> Any?>().invoke() }
        every { Watches.acting() } returns api
        plan(600)
        assertTrue(asked.toString(), asked.isNotEmpty() && asked.all { it == "wake-up alarm write" })
        asked.clear()
        checkAlarms()
        assertEquals("a check that finds the watch as planned", emptyList<String>(), asked)
    }

    @Test fun afterADayResetTheAlarmsAreBackBeforeTheCardIsAnswered() {
        val want = plan(600)
        factory(); factoryAlarms()
        checkAlarms()
        assertEquals(want, smart() to slots[3])
        assertEquals(0, line("kept until the next planned change"))
        assertEquals(1, line("written and read back"))
        reset()
        assertTrue("the notice checks them once more", until { line("checked, as planned") == 1 })
        assertNull(WatchResets.of(w)!!.answer)
        assertEquals(want, smart() to slots[3])
    }

    /** Read before the reset is noticed, and not told apart by its value: the "kept" is undone when the case opens. */
    @Test fun aKeptEditFromBeforeTheNoticeIsUndone() {
        val want = plan(600)
        factory(); factoryAlarms()
        SmartAlarmStore(AppStores.watchStore(app)).save(w, saved().copy(smart = Held(smart(), want.first), backup = Held(slots[3], want.second)))
        checkAlarms()
        assertEquals("not told as planned", 0, line("as planned") - line("not as planned"))
        assertFalse(smart().on)
        reset()
        assertTrue(until { smart() to slots[3] == want })
        assertNull(WatchResets.of(w)!!.answer)
    }

    @Test fun alsoWhenTheWatchIsKeptAsItIs() {
        val want = plan(600)
        factory(); factoryAlarms()
        heldByOldCheck(want)
        PerWatch.linkDown(address)
        reset()
        WatchResets.keep(w)
        PerWatch.linkUp(address)
        checkAlarms()
        assertEquals(want, smart() to slots[3])
        assertNull(card())
    }

    /** An older check took the cleared alarms for an edit. */
    private fun heldByOldCheck(want: Pair<SmartValue, SlotValue>) =
        SmartAlarmStore(AppStores.watchStore(app)).save(w, saved().copy(smart = Held(smart(), want.first), backup = Held(slots[3], want.second)))

    @Test fun anAlarmChangedByHandIsRespectedWithoutAResetAndAfterOne() {
        val want = plan(600)
        smart(want.first.copy(on = false))
        checkAlarms(); checkAlarms()
        assertFalse(smart().on)
        assertEquals(1, line("kept until the next planned change"))
        assertEquals("the watch does not hold the plan", 0, line("checked, as planned"))
        assertEquals(2, line("the change made on the watch is kept"))
        // Off by hand, it stays off after a reset too, until that is noticed: the plan is back. Then changed by hand
        // while the card still waits: respected again.
        factory(); factoryAlarms()
        checkAlarms()
        assertEquals(want.first.on to want.second, !smart().on to slots[3])
        reset()
        assertTrue(until { smart() to slots[3] == want })
        checkAlarms()
        assertEquals(want, smart() to slots[3])
        smart(want.first.copy(on = false))
        checkAlarms()
        assertFalse(smart().on)
    }

    @Test fun atNightTheLinkThatAsksForTheTimeChecksTheAlarms() {
        val want = plan(600)
        time(2, 0)
        checkAlarms()
        assertEquals("nothing to see: not read", 0, alarmReads.get())
        assertEquals(1, line("the watch already holds the plan"))
        factory(); factoryAlarms()
        Thread.sleep(5)
        io.github.excusemi.pulsesquared.time.ConnectionTime.install(app)
        try { org.avmedia.gshockapi.casio.TimeAtSetup.watchAsks(address, false) }
        finally { org.avmedia.gshockapi.casio.TimeAtSetup.watchAsks = { _, _ -> true } }
        checkAlarms()
        assertEquals(want, smart() to slots[3])
        val n = alarmReads.get()
        checkAlarms()
        assertEquals("once", n, alarmReads.get())
    }

    /** The alarm rang a minute ago and is snoozed; its backup is still to come. */
    @Test fun aResetWhileTheAlarmRingsOrIsSnoozed() {
        val want = plan(-1)
        factory(); factoryAlarms()
        checkAlarms()
        assertEquals("the backup of now, and the smart alarm of tomorrow", want, smart() to slots[3])
        assertEquals(0, line("kept until the next planned change") + line("went off after ringing"))
        // Without a reset: off by the snooze stopped on the watch.
        smart(want.first.copy(on = false))
        checkAlarms()
        assertEquals("not told as planned while it is not", if (smart().on) 0 else 1, line("not as planned"))
    }

    /** The app has a wake-up alarm and nothing else reads the watch: the cleared alarms alone bring the card. */
    @Test fun clearedAlarmsBringTheCard() {
        plan(600)
        looking()
        factory(); factoryAlarms()
        checkAlarms()
        assertTrue(until(::tripped))
    }

    /** The person's own alarm, set on the watch after the reset and before it is noticed, or without a reset: it stays. */
    @Test fun anAlarmSetOnTheWatchBeforeTheNoticeStays() {
        for (real in listOf(true, false)) {
            val want = plan(600)
            val mine = SmartValue(true, (want.first.minutes + 60) % 1440, 30)
            val slot = SlotValue(true, (want.second.minutes + 60) % 1440)
            factory()
            if (real) { factoryAlarms(); checkAlarms(); alarmLines.clear() }
            smart(mine); slots[3] = slot
            checkAlarms()
            assertEquals(2, line("kept until the next planned change"))
            reset()
            assertTrue(until { line("the change made on the watch is kept") == 2 })
            checkAlarms()
            assertEquals(mine to slot, smart() to slots[3])
            assertEquals(0, line("checked, as planned") + line("factory value"))
            WatchResets.finished(w); WatchResets.closeDone(w)
            old.forEach { (k, v) -> watch[k] = v; AppSettingWrites.mark(k, v) }
            read(old.keys)
        }
    }

    /** The app turns a 07:00 alarm with a 60 min window off, and a backup at 12:00: only "off" is written. */
    @Test fun theAppsOwnOffWriteIsNoReset() {
        plan(600)
        looking()
        val st = SmartAlarmStore(AppStores.watchStore(app))
        smart(SmartValue(true, 420, 60)); slots[3] = SlotValue(true, 720)
        st.save(w, saved().copy(smart = Held(smart()), backup = Held(slots[3])))
        // No wake-up within a day: the alarm rings on the day after tomorrow only.
        val day = java.time.LocalDate.now().plusDays(2).dayOfWeek
        WakeUpStore(app).saveAlarms(listOf(WakeAlarm("a1", days = setOf(day))))
        repeat(3) { checkAlarms() }
        assertEquals(WatchAlarmMapper.FACTORY_SMART to WatchAlarmMapper.FACTORY_SLOT, smart() to slots[3])
        assertEquals(1, line("written and read back"))
        assertEquals(2, line("checked, as planned"))
        assertEquals(0, line("factory value"))
        assertNull("no look at the other settings", WatchResets.suspicion(w))
    }

    /** Planned at exactly 07:00 with a 60 min window: the backup tells a reset from a hand that turned it off. */
    @Test fun anAlarmAtTheFactoryTimeIsToldApartByItsBackup() {
        val now = java.time.LocalTime.now()
        // The alarms go by the real clock: around 07:00 itself the plan is on its way to the next day.
        org.junit.Assume.assumeTrue(now.toSecondOfDay() / 60 !in 415..425)
        val seven = java.time.Duration.between(now, java.time.LocalTime.of(7, 0)).toMinutes().let { if (it <= 0) it + 1440 else it }
        for (real in listOf(true, false)) {
            var want = plan(seven, 60)
            if (want.first.minutes != 420) want = plan(seven + 420 - want.first.minutes, 60)
            assertEquals(SmartValue(true, 420, 60), want.first)
            if (real) {
                // The backup is back, then the watch gives no answer: the next check still knows.
                factoryAlarms()
                afterSlots = { answers = false }
                checkAlarms()
                assertEquals(false to want.second, smart().on to slots[3])
                afterSlots = {}; answers = true
                PerWatch.linkDown(address); PerWatch.linkUp(address)
            } else smart(want.first.copy(on = false))
            checkAlarms()
            assertEquals(if (real) want else want.first.copy(on = false) to want.second, smart() to slots[3])
            assertEquals(if (real) 0 else 1, line("kept until the next planned change"))
            assertEquals("the backup's", if (real) 1 else 0, line("factory value"))
            checkAlarms()
            assertEquals(if (real) 1 else 0, line("checked, as planned"))
            assertEquals(if (real) 0 else 2, line("not as planned"))
        }
    }

    /** A notice by day reads the rest at once: a setting with its own value takes a false one back before the card is opened. */
    @Test fun aFalseNoticeIsTakenBackByItself() {
        looking()
        factory()
        watch["step_goal"] = 6500
        // The other settings do not answer at the first signs.
        answers = false
        read(light)
        answers = true
        val seen = old.keys.filter { it in light || it == "notification_sound_mode" || it == "hr_measurement" }
        read(seen)
        assertTrue(until { logs.any { "taken back" in it } })
        assertNull(WatchResets.of(w))
    }

    // ---- Emulator round 2 ----

    /** Set by hand on the watch minutes before the reset, the body profile too: read again by the look, and the right way round. */
    @Test fun whatWasJustSetByHandIsReadByTheLookToo() {
        val mine = mapOf("auto_light" to true, "light_duration" to "long", "notification_sound_mode" to "custom_per_event", "hr_measurement" to "always",
            "step_goal" to 6500, "profile_height_cm" to 171, "night_start" to "23:30", "night_end" to "07:30")
        // From the factory values, long ago.
        factory(); old.keys.forEach { AppSettingWrites.mark(it, watch.getValue(it)) }
        read(old.keys)
        time(12, 0, day = 2)
        watch.putAll(mine); masks = "01000300"
        read(old.keys)
        time(12, 2, day = 2)
        looking()
        factory()
        WatchResets.alarmsReset(w)
        assertTrue("the card by itself", until(::tripped))
        assertEquals("171" to "160", WatchResets.items(w).single { it.key == "profile_height_cm" }.let { it.old.toString() to it.now.toString() })
        tap(); connect()
        allBack()
        assertEquals(emptySet<String>(), WatchResets.done.value.getValue(w))
    }

    /** Automatic until the person sets it in the app; the watch is reset a moment later. */
    @Test fun aHighestHeartRateSetInTheAppJustBeforeComesBack() {
        watch["max_heart_rate"] = 190; watch["max_heart_rate_by_you"] = false
        val hr = setOf("max_heart_rate", "max_heart_rate_by_you")
        read(hr)
        looking()
        onWatch { catalog.writeAllForApp(listOf(SettingsCatalog.find("max_heart_rate")!! to 184), io.github.excusemi.pulsesquared.events.Actor.user(), "a test") }
        assertEquals(184, watch["max_heart_rate"])
        // The watch keeps it as set by hand; the app reads that back.
        watch["max_heart_rate_by_you"] = true
        read(hr)
        written.clear()
        factory(); watch["max_heart_rate"] = 190; watch["max_heart_rate_by_you"] = false
        read(light); read(setOf("hr_measurement"))
        assertTrue(until(::tripped))
        assertTrue(card()!!.rows.toString(), card()!!.rows.any { it.name == "Highest heart rate" && "184" in it.old })
        tap(); connect()
        allBack()
        assertEquals(184 to true, watch["max_heart_rate"] to watch["max_heart_rate_by_you"])
    }

    /** Reset at 22:00, the night read at 11:05: the signs of the evening still ask for the look. */
    @Test fun theSignsOfTheEveningBringTheCardInTheMorning() {
        looking()
        time(23, 40)
        factory()
        read(light); read(setOf("hr_measurement"))
        connect()
        Thread.sleep(200)
        assertFalse("nothing at night", tripped())
        time(12, 55, day = 1)
        connect()
        assertTrue(tripped())
        tap(); connect()
        allBack()
    }

    /** 07:00 with 60 min, once changed by hand and kept, then as planned again: a reset at night puts it back; off by hand stays. */
    @Test fun afterAKeptEditAnAlarmAtTheFactoryTimeIsBackAfterAResetAtNight() {
        val now = java.time.LocalTime.now()
        org.junit.Assume.assumeTrue(now.toSecondOfDay() / 60 !in 415..425)
        val seven = java.time.Duration.between(now, java.time.LocalTime.of(7, 0)).toMinutes().let { if (it <= 0) it + 1440 else it }
        for (real in listOf(true, false)) {
            time(12, 0)
            var want = plan(seven, 60)
            if (want.first.minutes != 420) want = plan(seven + 420 - want.first.minutes, 60)
            smart(SmartValue(true, 480, 30)); checkAlarms()
            smart(want.first); checkAlarms()
            assertEquals(Held(want.first, want.first), saved().smart)
            time(2, 0)
            if (real) factoryAlarms() else smart(want.first.copy(on = false))
            Thread.sleep(5)
            WatchResets.timeAsked(w)
            Thread.sleep(5)
            checkAlarms()
            assertEquals(if (real) want else want.first.copy(on = false) to want.second, smart() to slots[3])
            PerWatch.linkDown(address); PerWatch.linkUp(address)
        }
    }

    // ---- Put back beside a read ----

    /** Holds one thread at a point of the test's choice, until [go]. */
    private class Hold {
        private val at = java.util.concurrent.CountDownLatch(1)
        private val on = java.util.concurrent.CountDownLatch(1)
        private val used = java.util.concurrent.atomic.AtomicBoolean()
        fun here() { if (used.compareAndSet(false, true)) { at.countDown(); on.await(20, java.util.concurrent.TimeUnit.SECONDS) } }
        fun reached() = assertTrue("held", at.await(15, java.util.concurrent.TimeUnit.SECONDS))
        fun go() = on.countDown()
    }

    private fun connectBeside(hold: Hold) {
        tap()
        val t = kotlin.concurrent.thread { connect() }
        t.join(300)
        assertFalse("not told too early", w in WatchResets.done.value)
        assertNotNull("the old values are kept", WatchResets.of(w))
        hold.go()
        t.join(15_000)
        assertFalse(t.isAlive)
    }

    /** The tap comes when the look has noticed the reset, but has not told all it read yet. */
    @Test fun aTapWhileTheLookStillTellsWhatItReadPutsEverythingBack() {
        looking()
        val hold = Hold()
        val test = Thread.currentThread()
        Events.sink = { if (Thread.currentThread() !== test && tripped()) hold.here() }
        factory()
        read(light); read(setOf("hr_measurement"))
        hold.reached()
        connectBeside(hold)
        allBack()
    }

    /** The read of the first signs has not told its value yet when the look notices the reset. */
    @Test fun aLookThatNoticesBesideTheFirstReadKeepsItsOldValue() {
        looking()
        factory()
        read(light)
        val hold = Hold()
        val first = kotlin.concurrent.thread(start = false) { read(setOf("hr_measurement")) }
        Events.sink = { if (Thread.currentThread() === first) hold.here() }
        first.start()
        hold.reached()
        assertTrue("by the look", until(::tripped))
        assertEquals("always" to "activities", WatchResets.items(w).single { it.key == "hr_measurement" }.let { it.old to it.now })
        tap(); connect()
        hold.go(); first.join(15_000)
        allBack()
    }

    /** Something asks for the case before the app has set its store: the kept case is still found after it. */
    @Test fun aQuestionBeforeTheStoreIsThereDoesNotHideTheCase() {
        reset()
        WatchResets.clear()
        assertNull(WatchResets.of(w))
        start()
        assertNotNull(WatchResets.of(w)?.trippedAt)
    }

    /** The same beside a read of a page, which is no look. */
    @Test fun aTapWhileAPageStillTellsWhatItReadPutsEverythingBack() {
        val hold = Hold()
        Events.sink = { hold.here() }
        factory()
        val page = kotlin.concurrent.thread { read(old.keys) }
        hold.reached()
        assertTrue(tripped())
        assertEquals("the list has them already", old.size, card()!!.rows.count { it.name != "Alerts per event" })
        WatchResets.settle(w)
        assertNull("not settled either", WatchResets.of(w)!!.answer)
        tap(); connect()
        hold.go(); page.join(15_000)
        allBack()
    }

    /** The look has the factory values from the watch in hand while the person taps: they do not come after what is put back. */
    @Test fun aTapWhileTheLookReadsTheWatchPutsEverythingBackOnce() {
        val hold = Hold()
        looking()
        afterRead = { if (tripped()) hold.here() }
        // Three groups without the look's own read: the rest is read after the notice.
        factory()
        answers = false; read(light); answers = true
        WatchResets.onSuspect = {}
        read(light); read(setOf("notification_sound_mode"))
        val look = WatchResets.onTrip
        looking()
        WatchResets.onTrip = look
        read(setOf("hr_measurement"))
        hold.reached()
        assertTrue("some are not read yet", "step_goal" in WatchResets.of(w)!!.known)
        connectBeside(hold)
        allBack()
        read(old.keys)
        assertNull("no new question", WatchResets.of(w))
        assertEquals("each once", written.toSet().size, written.size)
        assertEquals("the app knows them too", emptyMap<String, Any>(), old.filter { (k, v) ->
            Events.context.value.entries.values.none { it.watch == w && it.name.endsWith(k) && WatchResets.eq(it.field.value!!, v) } })
    }

    /** Wake-up 11:57, its backup at 12:00, the factory's own time: the smart alarm tells a reset from a hand that turned the backup off. */
    @Test fun aBackupAtNoonIsBackAfterAReset() {
        SmartAlarmRunner.clock = { java.time.ZonedDateTime.of(2026, 5, 4, 5, 0, 0, 0, ZoneId.systemDefault()) }
        for (real in listOf(true, false)) {
            val want = plan(417)
            assertEquals(SmartValue(true, 717, 45) to SlotValue(true, 720), want)
            if (real) factoryAlarms() else slots[3] = WatchAlarmMapper.FACTORY_SLOT
            checkAlarms()
            assertEquals(if (real) want else want.first to WatchAlarmMapper.FACTORY_SLOT, smart() to slots[3])
            assertEquals(if (real) 0 else 1, line("kept until the next planned change"))
            assertEquals(if (real) 2 else 0, line("factory value"))
        }
    }

    // ---- A link that stays up for hours ----

    @Test fun whatTheLinkLetDownIsPutBackOnTheSameLink() {
        WatchResetRunner.AGAIN_MS = listOf(50L, 50L)
        reset()
        result = { if (it == "step_goal") SettingWriteResult.Failed(SettingReasons.WRITE_FAILED) else SettingWriteResult.Done }
        tap()
        connect()
        result = { SettingWriteResult.Done }
        until("put back without a new connection") { WatchResets.of(w) == null }
        allBack()
    }

    /** A bad link ends its passes and counts as one try: the next connections still have theirs. */
    @Test fun theTriesOnOneLinkEndAndCountAsOne() {
        WatchResetRunner.AGAIN_MS = listOf(20L, 20L)
        reset()
        result = { if (it == "step_goal") SettingWriteResult.Failed(SettingReasons.WRITE_FAILED) else SettingWriteResult.Done }
        tap()
        connect()
        fun tries() = written.count { it == "step_goal" }
        fun givenUp() = "step_goal" in WatchResets.of(w)?.failed.orEmpty()
        for (link in 1 until WatchResets.MAX_TRIES) {
            until("the passes of link $link") { tries() == 3 * link }
            Thread.sleep(300)
            assertEquals("then no more on it", 3 * link, tries())
            assertFalse("link $link", givenUp())
            relink()
            connect()
        }
        assertTrue("the third connection was the last", givenUp())
    }

    @Test fun vibrateOnlyDuringDoNotDisturbIsTriedAgainOnTheSameLinkWithALimit() {
        dnd(true)
        AppStores.buzzPatterns(app).setVibrateOnlyInDnd(true)
        PhoneDnd.filter = { PhoneDnd.PRIORITY }
        try {
            val ws = AppStores.watchStore(app)
            answers = false
            DndVibrate.AGAIN_MS = listOf(20L, 20L)
            val before = reads
            runBlocking { DndVibrate.connected(app) }
            until("two more checks") { reads == before + 3 }
            Thread.sleep(300)
            assertEquals("then no more", before + 3, reads)
            assertFalse(DndVibrate.state(ws, w).quiet)
            DndVibrate.AGAIN_MS = listOf(200L)
            runBlocking { DndVibrate.connected(app) }
            answers = true
            until("set without a new connection") { DndVibrate.state(ws, w).quiet }
        } finally { AppStores.buzzPatterns(app).setVibrateOnlyInDnd(false) }
    }
}
