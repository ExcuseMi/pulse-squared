package io.github.excusemi.pulsesquared.wakeup

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime
import io.github.excusemi.pulsesquared.phoneevents.SleepKeep
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.utils.QuietNight
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

/**
 * Up before the alarm: the alarm stays on, also after a tap, and at its time it stays quiet, asks or rings. Alarm 11:00, window
 * from 10:30, awake check and heavy sleeper on, all tomorrow (made-up times and steps).
 */
@RunWith(RobolectricTestRunner::class)
class UpAtAlarmTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val zone = ZoneId.systemDefault()
    private val day = LocalDate.now().plusDays(1)
    private val store get() = WakeUpStore(context)
    private val usualWokeAt = QuietNight.wokeAt
    private val usualStart = WakeUpService.startService
    private var now: Instant = Instant.EPOCH
    private val live = mutableSetOf("w")
    private lateinit var c: WakeUpController

    private fun at(hm: String): ZonedDateTime = day.atTime(LocalTime.parse(hm)).atZone(zone)
    private val t get() = at("11:00").toInstant()
    private fun min(n: Long) = t + Duration.ofMinutes(n)
    private fun alarm(hm: String) = WakeAlarm("a", time = LocalTime.parse(hm), free = FreeRule(Mode.SAME), window = 30, level = WakeLevel.WATCH_THEN_PHONE, heavy = true, awakeCheck = true)

    private fun shared(c: WakeUpController?) =
        WakeUpRuntime::class.java.getDeclaredField("shared").apply { isAccessible = true }.set(null, c)

    /** The app's controller on the kept state with the test's clock; again: a new process. */
    private fun start() {
        val port = object : WakeUpController.Port {
            override fun keepRunning() = Unit
            override fun snoozeAlarm(at: Instant?) = Unit
            override fun backupAlarm(at: Instant?) = Unit
            override fun record(r: WakeUpRecord) { store.record(r, now) }
            override fun morning(alarm: Instant, steps: List<MorningStep>) { store.addMorning(alarm, steps, now) }
            override fun awake(alarm: Instant) { store.awake = alarm }
            override fun capped(alarm: Instant) = Unit
            override fun missed(alarm: Instant) = Unit
            override fun replan() = Unit
            override fun likelyUp(alarm: Instant, up: Instant, why: String) = WakeUpRuntime.likelyUp(context, alarm, up, why, now)
        }
        c = WakeUpController(port, WakeUpRuntime.StoreMemory(context), {
            WakeUpMachine(1, heavySleeper = true, watchConnected = live.isNotEmpty(), awakeCheck = true, atTime = { a, at -> WakeUpRuntime.atTime(context, a, at, live) }) { WakeUpProof.Sum(3, 4) }
        }, { now })
        shared(c)
    }

    private fun quietPhone() = listOf("lastActiveMs", "upActiveMs").forEach { name ->
        PhoneEventsRuntime.awake.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(PhoneEventsRuntime.awake, null)
    }

    @Before fun setUp() {
        context.getSharedPreferences("wake_up", Context.MODE_PRIVATE).edit().clear().commit()
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        NightGuard.reset()
        QuietNight.wokeAt = { null }
        SleepKeep.store = object : KeyValueStore {
            val m = HashMap<String, String>()
            override fun get(key: String): String? = m[key]
            override fun put(key: String, value: String) { m[key] = value }
            override fun delete(key: String) { m.remove(key) }
        }
        // The gap between two service restarts is of the process, not of this test.
        WakeUpRuntime::class.java.getDeclaredField("resumedAt").apply { isAccessible = true }.setLong(null, -10_000L)
        quietPhone()
        store.saveAlarms(listOf(alarm("11:00")))
        start()
    }

    @After fun tearDown() {
        shared(null)
        quietPhone()
        QuietNight.wokeAt = usualWokeAt
        WakeUpService.startService = usualStart
        SleepKeep.store = null
        SleepKeep.now = System::currentTimeMillis
        NightGuard.reset()
    }

    private fun replan(at: Instant) { now = at; WakeUpRuntime.replan(context, now.atZone(zone)); ShadowLooper.idleMainLooper() }
    private fun look(at: Instant) { now = at; WakeUpRuntime.checkUp(context, at.atZone(zone)); replan(at) }
    private fun asleep(at: Instant?) { SleepKeep.now = { (at ?: now).toEpochMilli() }; SleepKeep.save(at != null, (at ?: now).toEpochMilli()) }
    private fun sign(at: Instant, kind: SignKind = SignKind.AWAKE) { now = at; c.handle(WakeEvent.Sign(true, what = "a sign", kind = kind)) }
    private fun read(m: Long, steps: Int) = store.addWatchSteps(WatchSteps(min(m), steps, "w"), min(m))
    private fun tick(at: Instant): WakeState { now = at; return c.handle(WakeEvent.Tick) }
    private fun fire(at: Instant = t): WakeState { now = at; return c.handle(WakeEvent.Fire(t)) }
    private fun tap(at: Instant) { now = at; WakeUpRuntime.skip(context, t, at); ShadowLooper.idleMainLooper() }

    /** Seen up in the window at -26, likely. */
    private fun likely() { replan(min(-28)); sign(min(-26)); assertTrue(store.skips().single().likely) }

    private fun note(id: Int): Notification? = shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(id)
    private fun set(): Instant? = context.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime?.let(Instant::ofEpochMilli)

    /** What the watch should hold at [at]: its smart alarm and its backup, on or off. */
    private fun watch(at: Instant): Pair<Boolean, Boolean> {
        val p = WakeUpRuntime.inputs(context, at.atZone(zone))
        val occ = WakePlanner.occurrences(at.atZone(zone).minus(WatchAlarmMapper.BACKUP), p.alarms, p.oneOffs, p.free, p.appts, days = 3)
        return WakeUpRuntime.watchWant(store, at.atZone(zone), occ, true).let { it.smart!!.on to it.backup!!.on }
    }

    private fun whats() = store.mornings(now).single { it.alarm == t }.steps.map { it.what }

    /**
     * The phone used an hour before, 14 steps on the watch at 10:33, then still in bed. Nothing before 11:00, asked at
     * 11:00, the watch buzzes at 11:02 and the phone rings 5 min later.
     */
    @Test fun halfAsleepInBedIsAskedAndThenWoken() {
        asleep(null)
        replan(min(-60))
        for (m in -30L..-1L) {
            if (m == -30L) replan(min(m))
            if (m == -27L) { read(m, 14); sign(min(m), SignKind.PHONE_USE); sign(min(m), SignKind.WATCH_STEPS) }
            else if (m > -27 && m % 4 == 0L) read(m, 0)
            look(min(m)); tick(min(m))
            assertEquals("$m", WakeState.Early(t), (c.state.value as WakeState.Early).copy(seen = emptyMap()))
            assertEquals("$m: the watch keeps both", true to true, watch(min(m)))
            assertEquals(t, set())
        }
        assertTrue(store.mornings(now).isEmpty() && store.history(now).isEmpty())
        assertEquals(WakeState.Asking(t, t), fire())
        assertTrue("the backup stays until answered", watch(min(1)).second)
        assertTrue(tick(min(1)) is WakeState.Asking)
        assertTrue(tick(min(2)) is WakeState.Buzzing)
        assertTrue(tick(min(7)) is WakeState.Ringing)
        assertEquals(listOf(MorningWhat.ASKED_UP, MorningWhat.BUZZED, MorningWhat.PHONE_RANG), whats())
        // Stopped: the awake check, as after any alarm.
        now = min(8); c.handle(WakeEvent.TurnOff())
        assertTrue(c.state.value is WakeState.AwakeCheck)
    }

    @Test fun walkingAroundStaysQuiet() {
        likely()
        read(-20, 0); for ((m, n) in listOf(-16L to 25, -12L to 30, -8L to 20, -4L to 20)) read(m, n)
        assertEquals("until its time all stays", true to true, watch(min(-1)))
        assertEquals(WakeState.Idle, fire())
        assertEquals("taken back", false to false, watch(t))
        assertEquals("up since the walk began", listOf(MorningWhat.UP, MorningWhat.UP_BEFORE), whats())
        assertTrue(WakeResults.notNeeded(store.mornings(now).single()))
        for (m in 0L..60L) assertEquals(WakeState.Idle, tick(min(m)))
        assertEquals("broadcast twice", WakeState.Idle, fire())
    }

    @Test fun aToiletVisitThenStillRings() {
        replan(min(-28))
        read(-29, 0); read(-25, 40); read(-21, 45); for (m in listOf(-17L, -13L, -9L, -5L, -1L)) read(m, 0)
        assertTrue(fire() is WakeState.Buzzing)
    }

    @Test fun upOnTheSofaIsAskedOnce() {
        likely()
        for (m in listOf(-20L, -16L, -12L, -8L, -4L)) read(m, 3)
        assertTrue(fire() is WakeState.Asking)
        now = min(1); c.handle(WakeEvent.Answer)
        assertEquals(WakeState.Idle, c.state.value)
        assertEquals("the backup is taken back", false, watch(min(1)).second)
        assertEquals(listOf(MorningWhat.ASKED_UP, MorningWhat.UP_BEFORE, MorningWhat.UP), whats())
        for (m in 2L..60L) assertEquals(WakeState.Idle, tick(min(m)))
    }

    @Test fun withoutAWatchItAsksAndThePhoneRings() {
        live.clear()
        likely()
        for ((m, n) in listOf(-14L to 0, -10L to 60, -6L to 60)) read(m, n)
        assertTrue("steps of a watch that is away prove nothing", fire() is WakeState.Asking)
        assertTrue(tick(min(2)) is WakeState.Ringing)
    }

    /** No window open: the read is an hour old, the mark is from before. */
    @Test fun aWindowThatNeverOpenedAsksToo() {
        replan(min(-90))
        store.saveSkips(listOf(SkipMark(t, min(-80))))
        read(-60, 90)
        assertEquals(WakeState.Idle, c.state.value)
        assertTrue(fire() is WakeState.Asking)
    }

    @Test fun theNoticeComesOnceSilentAndGoesAtItsTime() {
        likely()
        val n = note(WakeUpNotifications.ID_UP)!!
        assertEquals(context.getString(R.string.wakeup_up_notice, WakeUpRuntime.clock(context, t)), n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(listOf(context.getString(R.string.wakeup_up_notice_skip)), n.actions.map { it.title.toString() })
        assertEquals(Notification.VISIBILITY_PUBLIC, n.visibility)
        assertNull(context.getSystemService(NotificationManager::class.java).getNotificationChannel(n.channelId).sound)
        assertEquals("gone at 11:00", Duration.ofMinutes(26).toMillis(), n.timeoutAfter)
        WakeUpNotifications.cancelUpNotice(context)
        sign(min(-20))
        assertNull("said once", note(WakeUpNotifications.ID_UP))
    }

    @Test fun theNoticeGoesWhenAsleepAgainOrTheAlarmChanges() {
        likely()
        asleep(min(-20)); look(min(-19))
        assertNull(note(WakeUpNotifications.ID_UP))
        assertTrue("asleep since: it rings without asking", fire() is WakeState.Buzzing)
        setUp()
        likely()
        store.saveAlarms(listOf(alarm("11:10")))
        replan(min(-15))
        assertNull(note(WakeUpNotifications.ID_UP))
        assertTrue(store.skips().isEmpty())
    }

    /** The tap takes only the watch's smart alarm back, says so, and at its time the alarm asks once. */
    @Test fun tappedThenOnTheSofaIsAsked() {
        likely()
        tap(min(-25))
        val n = note(WakeUpNotifications.ID_UP)!!
        assertEquals(context.getString(R.string.wakeup_up_skipped, WakeUpRuntime.clock(context, t)), n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(context.getString(R.string.wakeup_up_skipped_text, WakeUpRuntime.clock(context, t)), n.extras.getString(Notification.EXTRA_TEXT))
        assertNull(n.actions)
        for (m in -24L..-1L) {
            look(min(m)); tick(min(m)); if (m % 4 == 0L) read(m, 2)
            assertEquals("the phone's alarm stays", t, set())
            assertEquals("$m: only the smart alarm is off", false to true, watch(min(m)))
        }
        assertNotNull(note(WakeUpNotifications.ID_UP))
        assertEquals(WakeState.Asking(t, t), fire())
        assertEquals("the backup until answered", true, watch(min(1)).second)
        now = min(1); c.handle(WakeEvent.Answer)
        assertEquals(false, watch(min(1)).second)
        for (m in 2L..60L) assertEquals(WakeState.Idle, tick(min(m)))
    }

    @Test fun tappedThenWalkingStaysQuiet() {
        likely()
        tap(min(-25))
        for ((m, n) in listOf(-24L to 0, -20L to 20, -12L to 40, -4L to 30)) read(m, n)
        assertEquals(WakeState.Idle, fire())
        assertEquals(false to false, watch(t))
        assertEquals(setOf(MorningWhat.UP, MorningWhat.UP_BEFORE), whats().toSet())
    }

    /**
     * Asleep soon after the tap: the phone says so only 20 to 40 min after falling asleep, here after the alarm's time.
     * The steps are of the way to the bed.
     */
    @Test fun tappedThenAsleepWithoutThePhoneKnowingIsWoken() {
        for (said in listOf(null, -5L, 0L)) {
            setUp()
            likely()
            tap(min(-20))
            for ((m, n) in listOf(-19L to 0, -17L to 40, -14L to 30, -10L to 0, -6L to 0, -2L to 0)) read(m, n)
            look(min(-6))
            if (said != null) { asleep(min(said)); look(min(said)) }
            // Said in time it rings, not known it asks and then rings.
            if (said == null) assertTrue(fire() is WakeState.Asking) else assertTrue("$said", fire() is WakeState.Buzzing)
            assertTrue("$said", tick(min(2)) is WakeState.Buzzing)
            assertTrue("$said", tick(min(7)) is WakeState.Ringing)
        }
    }

    @Test fun seenAsleepAgainTheSmartAlarmComesBack() {
        likely()
        tap(min(-26))
        assertEquals(false to true, watch(min(-26)))
        asleep(min(-10))
        val held = org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()
        look(min(-10))
        val lock = org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()
        assertTrue("the CPU is held for the write", lock !== held && lock.isHeld)
        assertEquals("at once", true to true, watch(min(-10)))
        assertNull(note(WakeUpNotifications.ID_UP))
        assertTrue("still asleep: it rings", fire() is WakeState.Buzzing)
    }

    /** Two minutes before: a walk already proven takes only the smart alarm back; the alarm itself decides at its time. */
    @Test fun theLookBeforeTheAlarmTakesTheSmartAlarmBack() {
        replan(min(-28))
        assertTrue("an exact alarm", shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms.any { it.triggerAtTime == min(-2).toEpochMilli() })
        for ((m, n) in listOf(-20L to 0, -12L to 40, -6L to 40)) read(m, n)
        assertEquals(true to true, watch(min(-3)))
        WakeUpRuntime.look(context, t, min(-2), live)
        assertEquals("the backup stays", false to true, watch(min(-2)))
        assertEquals(t, set())
        assertTrue("no newer read, 6 min old: it does the work itself", fire() is WakeState.Buzzing)
        assertEquals("not tomorrow's either in this minute", false, watch(t).first)
    }

    @Test fun theLookChangesNothingWithoutProof() {
        likely()
        for ((m, n) in listOf(-14L to 0, -10L to 30, -6L to 29)) read(m, n)
        WakeUpRuntime.look(context, t, min(-2), live)
        assertEquals(true to true, watch(min(-2)))
        read(-3, 10)
        WakeUpRuntime.look(context, t, t, live)
        assertEquals("too late", null, store.smartOff)
    }

    @Test fun theTapWorksThroughItsBroadcast() {
        shared(null)
        val soon = ZonedDateTime.now().plusMinutes(20).truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
        val alarm = soon.toInstant()
        store.saveAlarms(listOf(alarm("%02d:%02d".format(soon.hour, soon.minute))))
        WakeUpRuntime.replan(context)
        WakeUpRuntime.likelyUp(context, alarm, Instant.now(), "a test")
        shadowOf(note(WakeUpNotifications.ID_UP)!!.actions.single().actionIntent).savedIntent.let(context::sendBroadcast)
        val end = System.currentTimeMillis() + 10_000
        while (alarm !in store.skipped() && System.currentTimeMillis() < end) { ShadowLooper.idleMainLooper(); Thread.sleep(50) }
        assertEquals(setOf(alarm), store.skipped())
    }

    @Test fun aTapCountsAfterARestartAndALateOneDoesNot() {
        likely()
        start()
        tap(min(-20))
        start()
        replan(min(-19))
        assertEquals(t, set())
        assertEquals(false to true, watch(min(-19)))
        assertTrue(fire() is WakeState.Asking)
        setUp()
        likely()
        tap(t)
        assertTrue("the time came first", store.skipped().isEmpty())
    }

    @Test fun anAlarmChangedAfterTheTapRings() {
        for ((hm, m) in listOf("11:10" to 10L, "10:50" to -10L)) {
            setUp()
            likely()
            tap(min(-25))
            store.saveAlarms(listOf(alarm(hm)))
            replan(min(-15))
            assertTrue("$hm: the tap goes", store.skips().isEmpty())
            now = min(m)
            assertTrue(hm, c.handle(WakeEvent.Fire(min(m))) is WakeState.Buzzing)
        }
    }

    @Test fun alsoWhenUpRingsWithoutANoticeOrAQuestion() {
        store.saveAlarms(listOf(alarm("11:00").copy(alsoWhenUp = true)))
        likelyNot()
        for ((m, n) in listOf(-14L to 0, -10L to 60, -6L to 60)) read(m, n)
        assertTrue(fire() is WakeState.Buzzing)
        // Turned on after the tap: the tap goes.
        setUp()
        likely()
        tap(min(-25))
        store.saveAlarms(listOf(alarm("11:00").copy(alsoWhenUp = true)))
        replan(min(-24))
        assertEquals(t, set())
    }

    private fun likelyNot() { replan(min(-28)); sign(min(-26)); assertTrue(store.skips().isEmpty()); assertNull(note(WakeUpNotifications.ID_UP)) }

    @Test fun ofTwoAlarmsTheTapIsOnlyForItsOwn() {
        store.saveAlarms(listOf(alarm("11:00"), alarm("11:20").copy(id = "b")))
        likely()
        tap(min(-25))
        assertEquals(t, set())
        assertTrue(fire() is WakeState.Asking)
        now = min(1); c.handle(WakeEvent.Answer)
        replan(min(1))
        assertEquals(min(20), set())
        now = min(20)
        assertTrue("not seen up for this one", c.handle(WakeEvent.Fire(min(20))) is WakeState.Buzzing)
    }

    /** Without exact alarms the question's end could come far too late in Doze: it rings instead. */
    @Test fun withoutExactAlarmsItRingsInsteadOfAsking() {
        likely()
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val d = WakeUpRuntime.atTime(context, t, t, live)
        assertTrue(d.why, d is AtTime.Ring)
        assertTrue(fire() is WakeState.Buzzing)
    }

    /** The phone restarted while it asked and is still locked: the kept copy rings; stopped there, it does not ring again after the unlock. */
    @Test fun aRestartWhileAskingRingsWhileLocked() {
        val alarm = Instant.now().minusSeconds(30)
        store.save(WakeUpSettings(sound = "content://tone/1"))
        fun asking() = WakeUpRuntime.StoreMemory(context).save(Wake(WakeState.Asking(alarm, alarm), alarm))
        fun boot() = context.getSystemService(AlarmManager::class.java).let { am ->
            am.cancel(WakeUpRuntime.broadcast(context, WakeUpRuntime.CODE_FIRE, WakeUpRuntime.ACTION_FIRE, null))
            for ((code, action) in listOf(43 to WakeUpRuntime.ACTION_TICK, 57 to WakeUpRuntime.ACTION_FIRE)) am.cancel(WakeUpRuntime.broadcast(context, code, action, null))
            LockedWakeUp.save(context, null)
            LockedWakeUp.rearm(context)
            am.nextAlarmClock?.triggerTime
        }
        asking()
        assertEquals("when the answer was due", alarm.plus(WakeUpMachine.ANSWER).toEpochMilli(), boot())
        val users = shadowOf(context.getSystemService(android.os.UserManager::class.java))
        users.setUserUnlocked(false)
        try {
            WakeUpReceiver().onReceive(context, Intent(WakeUpRuntime.ACTION_FIRE).putExtra(WakeUpRuntime.EXTRA_ALARM, alarm.toEpochMilli()))
        } finally { users.setUserUnlocked(true) }
        val app = shadowOf(context as android.app.Application)
        val ring = generateSequence { app.nextStartedService }.first { it.action == LockedWakeUpService.ACTION_RING }
        assertEquals("content://tone/1", ring.getStringExtra(LockedWakeUpService.EXTRA_SOUND))
        LockedWakeUp.stopped(context, alarm)
        shared(null)
        WakeUpRuntime.resume(context)
        assertEquals(WakeState.Idle, store.wake().state)
        // Answered before the restart: nothing to ring.
        asking()
        WakeUpRuntime.StoreMemory(context).save(Wake(WakeState.Idle, alarm))
        assertNull(boot())
    }

    /** What the decision needs runs with no routine at all: a health read keeps its steps and counts as activity. */
    @Test fun theReadsAreHeardWithoutARoutine() {
        io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(context).save(emptyList())
        WakeUpRuntime::class.java.getDeclaredField("upStarted").apply { isAccessible = true }.setBoolean(null, false)
        WakeUpRuntime.installUpCheck(context)
        io.github.excusemi.pulsesquared.phoneevents.AwakeWatch.install(context)
        val steps = mapOf(io.github.excusemi.pulsesquared.log.EventText.STEPS_ADDED to io.github.excusemi.pulsesquared.events.EventField(40L))
        val end = System.currentTimeMillis() + 10_000
        fun heard() = store.watchSteps().any { it.watch == "w" && it.added == 40 } && PhoneEventsRuntime.awake.lastActiveMs != null
        while (!heard() && System.currentTimeMillis() < end) {
            io.github.excusemi.pulsesquared.events.Events.emit(io.github.excusemi.pulsesquared.events.EventKind.WATCH_HEALTH_READ_DONE,
                io.github.excusemi.pulsesquared.events.Actor.app(), steps, watch = "w")
            ShadowLooper.idleMainLooper(); Thread.sleep(50)
        }
        assertTrue(heard())
    }

    @Test fun anErrorInWhatIsKeptRings() {
        likely()
        context.getSharedPreferences("wake_up", Context.MODE_PRIVATE).edit().putInt("watch_steps", 7).commit()
        assertTrue(WakeUpRuntime.atTime(context, t, t, live) is AtTime.Ring)
        assertTrue(fire() is WakeState.Buzzing)
    }

    /** The running service asks: one notification with only "I'm awake", gone once answered. */
    @Test fun theServiceShowsTheQuestion() {
        likely()
        fire()
        val service = org.robolectric.Robolectric.buildService(WakeUpService::class.java, Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_SHOW))
            .create().startCommand(0, 1).get()
        ShadowLooper.idleMainLooper()
        val n = shadowOf(service).lastForegroundNotification
        assertEquals(context.getString(R.string.wakeup_ask_up_text, WakeUpRuntime.clock(context, t), WakeUpRuntime.clock(context, min(2))), n.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(listOf(context.getString(R.string.wakeup_awake_yes)), n.actions.map { it.title.toString() })
        now = min(1); c.handle(WakeEvent.Answer)
        ShadowLooper.idleMainLooper()
        assertTrue(shadowOf(service).isStoppedBySelf)
        service.onDestroy()
    }

    /** After a boot the question's end has its alarm clock again. */
    @Test fun theQuestionSurvivesAReboot() {
        val service = mutableListOf<Intent>()
        WakeUpService.startService = { _, i -> service += i }
        val alarm = Instant.now().minusSeconds(30)
        store.saveWake(Wake(WakeState.Asking(alarm, alarm), alarm))
        shared(null)
        WakeUpRuntime.resume(context)
        assertEquals(alarm.plus(WakeUpMachine.ANSWER).toEpochMilli(), set()?.toEpochMilli())
        assertNotNull(service.firstOrNull())
    }
}
