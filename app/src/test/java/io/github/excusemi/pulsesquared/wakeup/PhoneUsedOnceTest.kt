package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.insights.InsightTestData
import io.github.excusemi.pulsesquared.insights.InsightsDb
import io.github.excusemi.pulsesquared.insights.InsightsRunner
import io.github.excusemi.pulsesquared.insights.InsightsSettings
import io.github.excusemi.pulsesquared.phoneevents.AwakeSigns
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime
import io.github.excusemi.pulsesquared.phoneevents.SleepDetector
import io.github.excusemi.pulsesquared.phoneevents.SleepKeep
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.utils.QuietNight
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/**
 * The phone used once never cancels the alarm, also when that use ended the quiet night. Night window 22:00 to 09:00,
 * alarm 11:00 with its window from 10:30, all tomorrow (made-up times). Asleep again after the tap brings it back.
 */
@RunWith(RobolectricTestRunner::class)
class PhoneUsedOnceTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val zone = ZoneId.systemDefault()
    private val day = LocalDate.now().plusDays(1)
    private val store get() = WakeUpStore(context)
    private val kv = object : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String): String? = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }
    private var now: Instant = Instant.EPOCH
    private var woke: Long? = null
    private var basis: String? = null
    private val usualWokeAt = QuietNight.wokeAt
    private val usualWokeBasis = QuietNight.wokeBasis
    private var sent = 0
    private val likely = mutableListOf<Pair<Instant, Instant>>()
    private lateinit var c: WakeUpController

    private fun at(hm: String): ZonedDateTime = day.atTime(LocalTime.parse(hm)).atZone(zone)
    private fun i(hm: String): Instant = at(hm).toInstant()
    private fun ms(hm: String) = i(hm).toEpochMilli()

    private fun shared(c: WakeUpController?) =
        WakeUpRuntime::class.java.getDeclaredField("shared").apply { isAccessible = true }.set(null, c)

    /** The last activity of the process, as the app keeps it (it only moves on by itself). */
    private fun active(hm: String?, up: String? = hm) = listOf("lastActiveMs" to hm, "upActiveMs" to up).forEach { (name, t) ->
        PhoneEventsRuntime.awake.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(PhoneEventsRuntime.awake, t?.let(::ms))
    }

    /**
     * Readiness looks at the morning at [hm]: how often it went out so far. The nights before are there without this
     * morning of the real clock, so a look the app itself runs meanwhile finds no night and sends nothing.
     */
    private fun readiness(hm: String): Int {
        clock(hm)
        runBlocking(Dispatchers.IO) { InsightsRunner.run(context, day.atTime(LocalTime.parse(hm))) }
        return sent
    }

    /** Readiness went out once the alarm of 11:00 was done, not before, and never again. */
    private fun readinessOnceAfterTheAlarm() {
        assertEquals("waits for the alarm", 0, readiness("10:59"))
        assertTrue(rings())
        assertEquals("while it rings", 0, readiness("11:01"))
        c.handle(WakeEvent.TurnOff(remote = true))
        for (t in listOf("11:05", "11:06", "11:30")) assertEquals(t, 1, readiness(t))
    }

    private fun closeDbs() {
        InsightsDb::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        (HistoryDb::class.java.getDeclaredField("instances").apply { isAccessible = true }.get(null) as MutableMap<*, *>).clear()
    }

    private fun clock(hm: String) {
        now = i(hm)
        NightGuard.date = { day }
        NightGuard.clock = { LocalTime.parse(hm) }
        SleepKeep.now = { ms(hm) }
    }

    /** The controller on the kept state; again: the service and its process started again. */
    private fun start() {
        val port = object : WakeUpController.Port {
            override fun keepRunning() = Unit
            override fun snoozeAlarm(at: Instant?) = Unit
            override fun backupAlarm(at: Instant?) = Unit
            override fun record(r: WakeUpRecord) = Unit
            override fun capped(alarm: Instant) = Unit
            override fun missed(alarm: Instant) = Unit
            override fun replan() = Unit
            override fun likelyUp(alarm: Instant, up: Instant, why: String) { likely += alarm to up }
        }
        val kept = store
        c = WakeUpController(port, object : WakeUpController.Memory {
            override fun load() = kept.wake()
            override fun save(w: Wake) = kept.saveWake(w)
        }, { WakeUpMachine(1) { WakeUpProof.Sum(3, 4) } }, { now })
        shared(c)
    }

    @Before fun setUp() {
        context.getSharedPreferences("wake_up", Context.MODE_PRIVATE).edit().clear().commit()
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        NightGuard.reset()
        NightGuard.install { HrSensor.nightReadAt(context, null) }
        NightGuard.known = { mapOf("night_start" to "22:00", "night_end" to "09:00") }
        NightGuard.phoneAsleepSince = { SleepKeep.saved()?.takeIf { it.asleep }?.at?.let(NightGuard::local) }
        NightGuard.phoneWokeAt = { woke?.let(NightGuard::local) }
        QuietNight.wokeAt = { woke }
        QuietNight.wokeBasis = { basis }
        closeDbs()
        InsightsSettings(context).readiness = true
        InsightsRunner.sendForTest = { sent++; null }
        runBlocking(Dispatchers.IO) { (2L..12L).forEach { HistoryDb.get(context).dao().putNight(InsightTestData.night(day.minusDays(it))) } }
        SleepKeep.store = kv
        night(null, null)
        active(null)
        store.saveAlarms(listOf(WakeAlarm("a", time = LocalTime.of(11, 0), free = FreeRule(Mode.SAME), window = 30)))
        start()
    }

    @After fun tearDown() {
        shared(null)
        NightGuard.reset()
        QuietNight.wokeAt = usualWokeAt
        QuietNight.wokeBasis = usualWokeBasis
        InsightsRunner.sendForTest = null
        InsightsSettings(context).readiness = false
        closeDbs()
        SleepKeep.store = null
        SleepKeep.now = System::currentTimeMillis
        night(null, null)
        active(null)
    }

    /** The night's record read at [read], the night ended at [ended], as [HrSensor] keeps it; null: none. */
    private fun night(read: String?, ended: ZonedDateTime?) {
        val st = AppStores.LocalKeyValueStore(context)
        if (ended?.toLocalDate() == day) runBlocking(Dispatchers.IO) { HistoryDb.get(context).dao().putNight(InsightTestData.night(day)) }
        st.putAll(mapOf("hr_sensor_night_read" to read?.let { ms(it).toString() }, "hr_sensor_night_end" to ended?.toInstant()?.toEpochMilli()?.toString()))
    }

    /** Awake at [hm] by the phone used once, or [by] another basis; that ends the quiet night after its window. */
    private fun unlock(hm: String, by: String? = AwakeSigns.BASIS_PHONE_USED) {
        clock(hm)
        basis = by
        SleepKeep.save(false, ms(hm))
        woke = ms(hm)
        active(hm)
        NightGuard.quiet(null)
    }

    private fun asleep(hm: String) { clock(hm); SleepKeep.save(true, ms(hm)) }

    /** The app's 2-minute look (and the one after a health read). */
    private fun look(hm: String) { clock(hm); NightGuard.quiet(null); WakeUpRuntime.checkUp(context, at(hm)); ShadowLooper.idleMainLooper() }

    /** Likely up as the alarm's decision sees it at [hm]. */
    private fun up(hm: String): Boolean {
        clock(hm)
        return WakeUpRuntime.upSince(context, i(hm)) != null && store.skips().none { !it.likely }
    }

    private fun open() {
        clock("10:30")
        c.handle(WakeEvent.Window(i("11:00")))
        assertTrue(c.state.value is WakeState.Early)
    }

    private fun rings(): Boolean { clock("11:00"); return c.handle(WakeEvent.Fire(i("11:00"))) is WakeState.Ringing }

    private fun useInWindow() {
        open()
        unlock("10:50")
        assertEquals("the unlock ended the quiet night", NightGuard.OverBy.AWAKE, NightGuard.over(null)?.by)
        c.handle(WakeEvent.Sign(true, what = "phone unlocked", kind = SignKind.PHONE_USE))
    }

    @Test fun oneUnlockInTheWindowStillRings() {
        useInWindow()
        // A health read without a night, the loops, and the service started again.
        for (t in listOf("10:51", "10:52", "10:54")) { look(t); assertEquals(t, false, up(t)) }
        start()
        for (t in listOf("10:55", "10:57", "10:59")) { look(t); assertEquals(t, false, up(t)) }
        assertEquals("not up: readiness waits for the alarm", false, WakeUpRuntime.upNow(context, i("10:59")))
        assertTrue(store.skips().isEmpty())
        assertTrue(rings())
    }

    @Test fun aRealSecondSignInTheWindowIsUp() {
        useInWindow()
        clock("10:53")
        c.handle(WakeEvent.Sign(true, what = "phone steps", kind = SignKind.PHONE_STEPS))
        assertEquals(listOf(i("11:00") to i("10:53")), likely)
        assertTrue(c.state.value is WakeState.Early)
    }

    /** The record read at 09:04 while still asleep, one unlock at 10:50: a read night completes no proof from the phone alone. */
    @Test fun aNightReadBeforeTheOneUnlockStillRings() {
        night("09:04", at("08:55"))
        look("09:06")
        assertEquals(NightGuard.OverBy.READ, NightGuard.over(null)?.by)
        open()
        unlock("10:50")
        c.handle(WakeEvent.Sign(true, what = "phone unlocked", kind = SignKind.PHONE_USE))
        for (t in listOf("10:51", "10:54", "10:58")) { look(t); assertEquals(t, false, up(t)) }
        readinessOnceAfterTheAlarm()
    }

    @Test fun aNightReadBeforeTheWindowAndOneUnlockSkipsNothing() {
        night("09:04", at("08:55"))
        look("09:06")
        unlock("09:20")
        for (t in listOf("09:21", "09:40", "10:20")) look(t)
        assertTrue(store.skips().isEmpty())
        assertEquals(0, readiness("10:20"))
        open()
        assertEquals(false, up("10:31"))
        readinessOnceAfterTheAlarm()
    }

    @Test fun theRecordReadJustAfterTheUnlockStillRings() {
        useInWindow()
        night("10:52", at("08:55"))
        for (t in listOf("10:53", "10:55", "10:59")) { look(t); assertEquals(t, false, up(t)) }
        readinessOnceAfterTheAlarm()
    }

    /** Awake by steps on the watch, a watch button or the Sleep API's segment: the read night completes the proof. */
    @Test fun aStrongerWakeUpWithAReadNightIsUp() {
        for (by in listOf(AwakeSigns.BASIS_WATCH_BUTTON, SleepDetector.BASIS_SEGMENT, AwakeSigns.BASIS_WATCH_STEPS)) {
            store.saveWake(Wake())
            start()
            open()
            unlock("10:50", by)
            assertEquals("$by, not read", false, up("10:51"))
            night("10:52", at("08:55"))
            assertTrue(by, up("10:53"))
            assertTrue(by, WakeUpRuntime.atTime(context, i("11:00"), i("11:00"), emptySet()) is AtTime.Ask)
            if (by != AwakeSigns.BASIS_WATCH_STEPS) night(null, null)
        }
        for (t in listOf("10:54", "11:10", "11:30")) assertEquals(t, 1, readiness(t))
    }

    /** Not known what woke you (lost after a restart), and the other ways that are no proof with the record. */
    @Test fun anUnknownWakeUpWithAReadNightStillRings() {
        night("09:04", at("08:55"))
        for (by in listOf("SOMETHING", SleepDetector.BASIS_PHONE, AwakeSigns.BASIS_NIGHT_READ, null)) {
            unlock("09:20", by)
            look("09:22")
            assertTrue("$by", store.skips().isEmpty())
        }
        open()
        start()
        assertEquals(false, up("10:51"))
        readinessOnceAfterTheAlarm()
    }

    /** Up by steps at 09:05, asleep from 09:20 (the morning after the night), the record read at 10:40 in the window: asleep is never up. */
    @Test fun asleepAfterTheNightWithTheRecordReadInTheWindowStillRings() {
        unlock("09:05", AwakeSigns.BASIS_WATCH_STEPS)
        asleep("09:20")
        assertNotNull("hidden for the night", NightGuard.phoneAsleepNotNight(null))
        look("10:20")
        open()
        night("10:40", at("08:55"))
        for (t in listOf("10:41", "10:50", "10:59")) { look(t); assertEquals(t, false, up(t)) }
        assertTrue(store.skips().isEmpty())
        readinessOnceAfterTheAlarm()
    }

    /** One long use, or a phone left lit until 10:52: its end is activity, but not that of a person up for half an hour. */
    @Test fun theSamePhoneUseHalfAnHourLaterIsNoProof() {
        unlock("10:20")
        open()
        active("10:52", up = "10:20")
        look("10:53")
        assertEquals(false, up("10:53"))
        assertTrue(rings())
    }

    @Test fun anEarlierNightsRecordReadNowIsNoProof() {
        useInWindow()
        night("10:52", at("08:55").minusDays(1))
        assertEquals(false, up("10:53"))
        assertTrue(rings())
    }

    @Test fun oneUnlockBeforeTheWindowSkipsNothing() {
        unlock("09:20")
        for (t in listOf("09:21", "09:22", "09:40", "10:20")) look(t)
        assertTrue(store.skips().isEmpty())
        open()
        assertEquals(false, up("10:31"))
        assertTrue(rings())
    }

    @Test fun theNightEndedByTimeAloneIsNoProof() {
        val late = NightGuard.Over(day.atTime(9, 1), NightGuard.OverBy.LATE, day.atTime(10, 10))
        NightGuard.overStore = Pair({ _: String -> late.text() }, { _: String, _: String -> })
        unlock("10:15")
        assertEquals(late, NightGuard.over(null))
        look("10:20")
        assertTrue(store.skips().isEmpty())
        open()
        assertEquals(false, up("10:31"))
        assertTrue(rings())
    }

    @Test fun theNightReadOrActivityBeforeTheWindowIsLikelyUp() {
        unlock("09:20")
        look("09:22")
        assertTrue(store.skips().isEmpty())
        // Active again 30 min later: up, as before.
        active("09:50")
        look("09:51")
        assertEquals(listOf(SkipMark(i("11:00"), i("09:20"))), store.skips())
        store.saveSkips(emptyList())
        active("09:20")
        night("09:55", at("08:55"))
        look("09:56")
        assertTrue("the record read, awake by the phone alone", store.skips().isEmpty())
        basis = AwakeSigns.BASIS_WATCH_STEPS
        look("09:58")
        assertEquals("the record read, awake by steps", listOf(SkipMark(i("11:00"), i("09:20"))), store.skips())
        for (t in listOf("09:58", "10:20", "11:30")) assertEquals("readiness need not wait", 1, readiness(t))
    }

    @Test fun activeHalfAnHourLaterInTheWindowIsUp() {
        unlock("10:20")
        open()
        assertEquals(false, up("10:32"))
        active("10:51")
        assertTrue(up("10:52"))
    }

    /** Skipped by the tap at 09:22; asleep from 09:35, soon after the night window: no longer up; the alarm is on all along and starts. */
    @Test fun asleepSoonAfterTheNightBringsTheAlarmBackAndItRings() {
        unlock("09:20", AwakeSigns.BASIS_WATCH_STEPS)
        night("09:21", at("09:15"))
        look("09:22")
        assertTrue(store.skips().single().likely)
        store.changeSkips { AlarmSkip.tap(it, i("11:00"), i("09:22")) }
        asleep("09:35")
        assertNotNull("the morning after the night", NightGuard.phoneAsleepNotNight(null))
        look("09:36")
        assertEquals(i("09:35"), store.skips().single().backOnAt)
        assertNull("no quiet night starts", NightGuard.quiet(null))
        // The night read and the wake-up of 09:20 are no proof any more, nor is one more phone use.
        open()
        assertEquals(false, up("10:31"))
        unlock("10:45")
        assertEquals(false, up("10:46"))
        look("10:48")
        assertTrue(rings())
    }
}
