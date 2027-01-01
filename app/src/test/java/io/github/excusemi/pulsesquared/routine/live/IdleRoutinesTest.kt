package io.github.excusemi.pulsesquared.routine.live

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.provider.CalendarContract
import io.github.excusemi.pulsesquared.autoface.AutoFaceRunner
import io.github.excusemi.pulsesquared.autoface.AutoFaceWorker
import io.github.excusemi.pulsesquared.autoface.Face
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.LiveConditions
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.di.AppEntryPoint
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.HistoryStore
import io.github.excusemi.pulsesquared.notifications.NotificationUpdates
import io.github.excusemi.pulsesquared.notifications.WatchNotifications
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.SharedCalendars
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarData
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarFacts
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarRuntime
import io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent
import io.github.excusemi.pulsesquared.providers.builtin.health.DayHealth
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthRunner
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthSignalKind
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthSnapshot
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthSupplier
import io.github.excusemi.pulsesquared.providers.builtin.health.RoomHealthDataSource
import io.github.excusemi.pulsesquared.providers.core.FactUse
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.engine.Fire
import io.github.excusemi.pulsesquared.routine.engine.MemoryRoutineState
import io.github.excusemi.pulsesquared.routine.engine.News
import io.github.excusemi.pulsesquared.routine.engine.OccState
import io.github.excusemi.pulsesquared.routine.engine.Occurrence
import io.github.excusemi.pulsesquared.routine.engine.WatchMessageRecord
import io.github.excusemi.pulsesquared.routine.engine.countingState
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import io.github.excusemi.pulsesquared.routines.FaceRoutine
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.routines.WhileRunner
import io.github.excusemi.pulsesquared.routines.WhileWorker
import io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.model.StepCounterData
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The routines cost no battery by themselves: with none on, a connection, a health read, a changed value, a battery
 * reading and a notification start nothing, read nothing and leave no timer, collector, observer, job or alarm; with one
 * on, exactly what it needs runs, and nothing again once it is off.
 */
@RunWith(RobolectricTestRunner::class)
class IdleRoutinesTest {
    private val address = "AA:BB:CC:DD:EE:71"
    private val watch = WatchIds.of(address)
    private lateinit var app: Application
    private var memory = MemoryRoutineState()

    /** Calls on the routines' state, and snapshots of the conditions and of the health history. */
    private val queries = AtomicInteger()
    private val conditions = AtomicInteger()
    private val health = AtomicInteger()
    /** Reads of the health history (a database opened for the day before and today). */
    private val history = AtomicInteger()
    /** The periodic jobs that are set, by name. */
    private val jobs = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private val day = LocalDate.of(2026, 12, 2)
    /** The steps of [day] at 15:00, of a goal of 10,000. */
    @Volatile private var steps: Pair<LocalDate, Int> = day to 2_000
    /** The calendars' events, and what the facts told: value and whether it is a turn. */
    @Volatile private var events: List<CalEvent> = emptyList()
    private val told = java.util.concurrent.CopyOnWriteArrayList<Pair<Boolean?, Boolean>>()
    private val realCalendars = CalendarData.base
    private val realWatch = H5600Session.watch

    private val fired = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val realFire = HealthRunner.fire

    /** Done once the hub started the plugins. */
    @Volatile private var hubReady = CompletableDeferred(Unit)

    private fun reset() {
        LiveRoutines.resetForTest(); WhileRunner.resetForTest(); AutoFaceRunner.resetForTest(); HealthRunner.resetForTest()
        CalendarRuntime.resetForTest(app); LiveContent.resetForTest(); FactUse.resetForTest(); PerWatch.resetForTest()
    }

    @Before fun setUp() {
        app = RuntimeEnvironment.getApplication()
        reset()
        runBlocking {
            LocalDataStorage.deleteMatching(app) { it.startsWith("while.") || it.startsWith("health.signals.") || it.startsWith("when.") || it.startsWith("auto_face") }
            LocalDataStorage.addDeviceAddress(app, address)
        }
        val hub = mockk<PluginHub>(relaxed = true)
        hubReady = CompletableDeferred(Unit)
        every { hub.ready } answers { hubReady }
        val entry = mockk<AppEntryPoint>(relaxed = true)
        every { entry.pluginHub() } returns hub
        mockkStatic("io.github.excusemi.pulsesquared.di.AppEntryPointKt")
        every { any<Context>().appEntry() } returns entry
        mockkObject(RoutineWorker.Companion, WhileWorker.Companion, AutoFaceWorker.Companion)
        every { RoutineWorker.schedule(any(), any()) } answers { set("routines", secondArg()) }
        every { WhileWorker.schedule(any(), any()) } answers { set("setting routines", secondArg()) }
        every { AutoFaceWorker.schedule(any(), any()) } answers { set("face", secondArg()) }
        mockkConstructor(LiveConditions::class, RoomHealthDataSource::class)
        every { anyConstructed<LiveConditions>().snapshot() } answers { conditions.incrementAndGet(); ConditionsSnapshot(LocalDateTime.of(2026, 12, 2, 15, 0)) }
        every { anyConstructed<RoomHealthDataSource>().snapshot(any(), any()) } answers {
            health.incrementAndGet()
            val (d, n) = steps
            HealthSnapshot(firstArg(), d.atTime(LocalTime.of(15, 0)).toInstant(ZoneOffset.UTC).toEpochMilli(), ZoneOffset.UTC, listOf(DayHealth(d, steps = n)), emptyList(), emptyList(), 10_000, null, null)
        }
        HealthRunner.fire = { id, _, _ -> fired += id }
        // A watch with the history, and a transfer of it at each read.
        mockkStatic("io.github.excusemi.pulsesquared.ui.catalog.CategoryViewModelKt")
        every { watchCapabilities(any()) } returns setOf(Capabilities.CODED_SETTINGS)
        mockkObject(HistoryDb.Companion)
        val db = mockk<HistoryDb>(relaxed = true)
        every { HistoryDb.get(any()) } answers { historyRead(); db }
        every { HistoryDb.forWatch(any(), any()) } answers { historyRead(); db }
        H5600Session.watch = { watch }
        LiveRoutines.openState = { countingState(memory) { queries.incrementAndGet() } }
        // The chat app is on the phone, else its routine is broken.
        shadowOf(app.packageManager).installPackage(android.content.pm.PackageInfo().apply {
            packageName = "org.example.chat"
            applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = "org.example.chat"; name = "Chat" }
        })
        PerWatch.linkUp(address)
    }

    @After fun tearDown() {
        reset()
        HealthRunner.fire = realFire
        H5600Session.clear()
        H5600Session.watch = realWatch
        CalendarData.base = realCalendars
        io.github.excusemi.pulsesquared.providers.core.FactStore.app.onChange = {}
        LiveRoutines.openState = { io.github.excusemi.pulsesquared.routine.engine.RoutineStateDb(it) }
        runBlocking { LocalDataStorage.deleteMatching(app) { it.startsWith("while.") || it.startsWith("health.signals.") } }
        unmockkAll()
    }

    /** Counted, but for the app keeping the transfer itself ([HistoryStore]). */
    private fun historyRead() {
        if (Throwable().stackTrace.none { it.className.startsWith(HistoryStore::class.java.name) }) history.incrementAndGet()
    }

    private fun set(job: String, on: Boolean) { if (on) jobs += job else jobs -= job }

    /** The app starts: every runner of the routines. */
    private fun start() {
        WhileRunner.install(app); AutoFaceRunner.install(app); HealthRunner.install(app)
        CalendarRuntime.install(app); LiveRoutines.install(app); LiveContent.install(app)
        settle()
    }

    /** Until nothing moves for a while. */
    private fun settle() {
        fun now() = listOf(queries.get(), conditions.get(), health.get(), history.get(), told.size, RoutineWork.running(), jobs.toSet(), fired.size)
        var last = now()
        var same = 0
        val until = System.currentTimeMillis() + 20_000
        while (same < 8 && System.currentTimeMillis() < until) {
            Thread.sleep(50)
            now().let { if (it == last) same++ else { same = 0; last = it } }
        }
    }

    /** A connection, a health read, a changed value, a battery reading and a notification of [app1], as the app brings them. */
    private fun anHour() {
        Events.emit(EventKind.WATCH_CONNECTION_CHANGED, Actor.app(), mapOf(RoutineEvents.CONNECTED to EventField(true)), watch = watch)
        runBlocking { WhileRunner.check(app); CalendarRuntime.connected(app); AutoFaceRunner.connected(app) }
        runBlocking { H5600Session.store(StepCounterData(timestamp = LocalDateTime.now(), hourlySteps = emptyList(), dailyHistory = emptyList(), currentDaySteps = 2_100), watch) }
        HealthRunner.check(app, watch, "LifeLog read")
        Events.emit(EventKind.WATCH_VALUES_CHANGED, Actor.app(), mapOf("steps" to EventField(2_100L)), watch = watch)
        HealthRunner.check(app, watch, "battery reading")
        LiveRoutines.submit(app, "notification posted") { LiveRoutines.fire(B.NOTIFICATION, note("other", "org.example.other")) }
        PhoneForward.gone(app, "other", call = false)
        settle()
    }

    private fun note(key: String, pkg: String) = PhoneRoutines.fire(key, System.currentTimeMillis(), pkg, "Chat", "Anna", "Hi", io.github.excusemi.pulsesquared.notifications.Who.NONE)

    private fun alarms() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.size
    private fun observers() = shadowOf(app.contentResolver).getContentObservers(CalendarContract.CONTENT_URI).size

    private fun assertRuns(work: Set<String>, periodic: Set<String> = emptySet()) {
        assertEquals("running", work, RoutineWork.running())
        assertEquals("jobs", periodic, jobs.toSet())
        assertEquals("alarms", 0, alarms())
        assertEquals("calendar observers", 0, observers())
    }

    /** Nothing runs, and what happens to the phone and the watch reads nothing. */
    private fun assertCostsNothing() {
        assertRuns(emptySet())
        val before = listOf(queries.get(), conditions.get(), health.get())
        val reads = history.get()
        anHour()
        assertEquals("state queries, condition snapshots, health snapshots", before, listOf(queries.get(), conditions.get(), health.get()))
        assertEquals("history reads", WORN_READS, history.get() - reads)
        assertRuns(emptySet())
    }

    /**
     * The one read that stays with no routine on: "worn" is judged at each health read ([AutoFaceRunner]) and kept, as
     * the "Automatically" rules and the plugins' context read it too, and a judgement needs the reads before it.
     */
    private val WORN_READS = 1

    private val chats = Routine("r1", on = true, trigger = Call(B.NOTIFICATION, mapOf(B.APPS to Arg.Refs(listOf(Ref("app", "org.example.chat", "Chat"))))),
        steps = listOf(StepCall("s1", Call(B.FORWARD, mapOf(B.PATTERN to Arg.Scalar("normal"))))))
    private val goal = Routine("r2", on = true, trigger = Call(HealthSupplier.key(HealthSignalKind.STEP_GOAL)), steps = chats.steps)
    private val face = WhileRoutine(WhileRoutine.FACE, "Watch face", FaceRoutine.SETS,
        ValueRules(listOf(ValueRule(FaceRoutine.values(Face(Face.TIME_ONLY)), Rule(listOf(Condition.Asleep())))), FaceRoutine.values(Face.CUSTOM_STEPS)), on = true)

    private fun routines(vararg r: Routine) { RoutineStore.of(app).save(r.toList()); settle() }
    private fun faceOn(on: Boolean) { WhileRunner.store(app).put(watch, face.copy(on = on)); WhileRunner.changed(app, watch, "test"); settle() }

    @Test fun noRoutineCostsNothing() {
        start()
        assertCostsNothing()
    }

    @Test fun oneNotificationRoutineFollowsOnlyTheEvents() {
        RoutineStore.of(app).save(listOf(chats))
        start()
        assertRuns(setOf("routine events"))
        val before = listOf(queries.get(), conditions.get(), health.get())
        val reads = history.get()
        anHour()
        assertEquals("history reads", WORN_READS, history.get() - reads)
        // Its connection sends what waited for the watch, and the end of a notification is looked up; no conditions, no history.
        assertEquals(before.drop(1), listOf(conditions.get(), health.get()))
        assertRuns(setOf("routine events"))
        routines(chats.copy(on = false))
        assertCostsNothing()
        routines(chats)
        assertRuns(setOf("routine events"))
        routines()
        assertCostsNothing()
    }

    @Test fun theLastOneOffWithItsNotificationOnTheWatch() {
        mockkObject(WatchNotifications.Companion)
        RoutineStore.of(app).save(listOf(chats))
        start()
        LiveRoutines.submit(app, "notification posted") { LiveRoutines.fire(B.NOTIFICATION, note("n1", "org.example.chat")) }
        settle()
        assertEquals(OccState.FIRED, memory.occurrences().single().state)
        routines(chats.copy(on = false))
        assertRuns(emptySet())
        PhoneForward.gone(app, "n1", call = false)
        settle()
        verify { WatchNotifications.removedOnPhone("n1") }
        assertTrue("ended", memory.occurrences().single().end != null)
        assertCostsNothing()
    }

    /** A chat's next message 8 to 10 s after the last: the guard against two routines (10 s) does not swallow it. */
    @Test fun newsUnderTheSameKeyIsForwardedAgainAtOnce() {
        RoutineStore.of(app).save(listOf(chats))
        start()
        fun post(news: News, again: Boolean) = runBlocking {
            val n = org.avmedia.gshockapi.AppNotification(org.avmedia.gshockapi.NotificationType.MESSAGE, "20261201T090000", "Chat", "Anna", "Hi")
            val who = io.github.excusemi.pulsesquared.notifications.Who.NONE
            PhoneForward.post(app, "n1", n, who, io.github.excusemi.pulsesquared.notifications.DndWay.APP, 1L)
            PhoneForward.fire("n1", "org.example.chat", "Chat", n, who, 1L, update = NotificationUpdates.Verdict(news, "test", again))
        }
        assertEquals(PhoneMirror.Way.SENT, post(News.FIRST, false))
        assertEquals(PhoneMirror.Way.SENT, post(News.NEW, true))
        assertEquals("both forwarded, not held as already forwarded", listOf("forwarded", "forwarded"), memory.runs().flatMap { it.steps }.map { it.code })
        assertTrue("a new one, not an update", !PhoneMirror.silentUpdateOnly("n1"))
        post(News.QUIET, true)
        assertTrue(PhoneMirror.silentUpdateOnly("n1"))
        PhoneMirror.removed("n1")
    }

    /** One routine on a chat app, from its post to what the watch is asked: its messages by their choice, its calls by theirs; so the phone's own calls. */
    @Test fun aCallFollowsTheRoutinesChoiceForCalls() {
        fun steps(vararg a: Pair<String, String>) = listOf(StepCall("s1", Call(B.FORWARD, a.associate { (k, v) -> k to Arg.Scalar(v) })))
        fun asked(key: String, type: org.avmedia.gshockapi.NotificationType, own: Boolean): String = runBlocking {
            val n = org.avmedia.gshockapi.AppNotification(type, "20261201T090000", "Chat", "Anna", "Hi")
            val who = io.github.excusemi.pulsesquared.notifications.Who.NONE
            PhoneForward.post(app, key, n, who, io.github.excusemi.pulsesquared.notifications.DndWay.APP, 1L)
            assertEquals(PhoneMirror.Way.SENT, PhoneForward.fire(key, "org.example.chat", "Chat", n, who, 1L, call = own))
            val routed = org.avmedia.gshockapi.ProgressEvents.getPayload("AppNotification") as io.github.excusemi.pulsesquared.services.RoutedNotification
            assertEquals("the type the watch's side looks at", type, routed.shown!!.type)
            PhoneMirror.removed(key)
            routed.patterns.values.single().id
        }
        val rings = io.github.excusemi.pulsesquared.notifications.PhoneNotificationType.RINGING
        val message = org.avmedia.gshockapi.NotificationType.MESSAGE
        RoutineStore.of(app).save(listOf(chats))
        start()
        for (calls in listOf("ring", "normal", "list")) {
            routines(chats.copy(steps = steps(B.PATTERN to "normal", B.CALLS to calls)), Routine("r3", on = true, trigger = Call(B.CALL), steps = steps(B.CALLS to calls)))
            assertEquals(listOf("normal", calls, calls), listOf(asked("m-$calls", message, false), asked("c-$calls", rings, false), asked("p-$calls", rings, true)))
        }
    }

    @Test fun aRestartWithNoneOnClosesWhatWasOpen() {
        val at = System.currentTimeMillis() + 3_600_000
        memory.put(Occurrence("gone", Routine.ALL, B.TIME_AT, "t", at, 0, at, at + 60_000))
        start()
        assertEquals(OccState.CANCELLED, memory.occurrences().single().state)
        assertCostsNothing()
    }

    @Test fun oneFaceRoutineRunsTheFaceClockAndTheJobs() {
        val work = setOf("face clock", "setting routines", "setting routines clock")
        start()
        faceOn(true)
        // The 15-minute jobs make up for a sleep event that was missed.
        assertRuns(work, setOf("face", "setting routines"))
        assertEquals("its engine is another", null, RoutineWork.running().firstOrNull { it == "routine events" })
        faceOn(false)
        assertCostsNothing()
        faceOn(true)
        assertRuns(work, setOf("face", "setting routines"))
    }

    @Test fun oneFaceRoutineAtTheStart() {
        WhileRunner.store(app).put(watch, face)
        start()
        assertRuns(setOf("face clock", "setting routines", "setting routines clock"), setOf("face", "setting routines"))
    }

    /** A backup's routines run without a restart of the app. */
    @Test fun aRestoreStartsWhatItsRoutinesNeed() {
        start()
        WhileRunner.store(app).put(watch, face)
        RoutineStore.of(app).save(listOf(chats))
        WhileRunner.restored(app)
        settle()
        assertRuns(setOf("routine events", "face clock", "setting routines", "setting routines clock"), setOf("face", "setting routines"))
    }

    @Test fun aCalendarRoutineFollowsTheCalendarsWhileItIsOn() {
        start()
        routines(Routine("r3", on = true, trigger = Call(B.CAL_EVENT), steps = chats.steps))
        assertEquals(1, observers())
        assertEquals(setOf("routines"), jobs.toSet())
        routines()
        assertCostsNothing()
    }

    @Test fun aGoalReachedBeforeTheRoutineWasTurnedOnStaysSilent() {
        steps = day to 12_000
        start()
        HealthRunner.check(app, watch, "LifeLog read")
        settle()
        routines(goal)
        HealthRunner.check(app, watch, "LifeLog read")
        settle()
        assertEquals("reached before", emptyList<String>(), fired.toList())
        // The next day's is told, once.
        steps = day.plusDays(1) to 3_000
        HealthRunner.check(app, watch, "LifeLog read"); settle()
        steps = day.plusDays(1) to 10_500
        HealthRunner.check(app, watch, "LifeLog read"); settle()
        HealthRunner.check(app, watch, "LifeLog read"); settle()
        assertEquals(listOf(HealthSignalKind.STEP_GOAL.id), fired.toList())
        // Off for a day, on again: that day's goal is not told late.
        routines(goal.copy(on = false))
        steps = day.plusDays(2) to 11_000
        HealthRunner.check(app, watch, "LifeLog read"); settle()
        routines(goal)
        HealthRunner.check(app, watch, "LifeLog read"); settle()
        assertEquals(1, fired.size)
    }

    /** The app starts again with the routine on: what came meanwhile is told, it was on all along. */
    @Test fun aRestartLosesNoSignal() {
        start()
        routines(goal)
        reset()
        PerWatch.linkUp(address)
        steps = day to 12_000
        start()
        HealthRunner.check(app, watch, "LifeLog read")
        settle()
        assertEquals(listOf(HealthSignalKind.STEP_GOAL.id), fired.toList())
    }

    /** A calendar with [events], and what its fact tells. */
    private fun calendar(id: String): String {
        CalendarData.base = {
            object : SharedCalendars {
                override fun calendars() = listOf(CalendarInfo(id, "Work", CalendarSource.PHONE))
                override fun events(from: Long, to: Long, filter: Set<String>?) = events
            }
        }
        val key = CalendarFacts.key(id)
        io.github.excusemi.pulsesquared.providers.core.FactStore.app.onChange = { all -> all.filter { it.key == key }.forEach { told += it.value to it.edge } }
        return key
    }

    /** Review 01-01 routines 1: at a start the calendars open before the plugins run; a feed without theirs is not published. */
    @Test fun theCalendarFeedWaitsForThePlugins() {
        hubReady = CompletableDeferred()
        calendar("7")
        events = listOf(System.currentTimeMillis().let { CalEvent("e", "7", "Work", "Meeting", it + 3_600_000, it + 7_200_000, false, "", emptyList()) })
        RoutineStore.of(app).save(listOf(Routine("r3", on = true, trigger = Call(B.CAL_EVENT), steps = chats.steps)))
        start()
        assertEquals("no feed while the plugins start", null, memory.feeds()[B.CAL_EVENT])
        hubReady.complete(Unit)
        settle()
        assertEquals(1, io.github.excusemi.pulsesquared.routine.engine.RoutinePlanner.decodeFeed(memory.feeds()[B.CAL_EVENT]).size)
    }

    private fun running(id: String) = System.currentTimeMillis().let { CalEvent("e", id, "Work", "Meeting", it - 600_000, it + 3_000_000, false, "", emptyList()) }

    /** "In an event turns yes" turned on during an event: nothing turned. The rules hear the value; the next turn is one. */
    @Test fun anEventThatRunsAlreadyDoesNotTurnItsFact() {
        val key = calendar("t1")
        events = listOf(running("t1"))
        val turned = Routine("r4", on = true, trigger = Call(B.FACT, mapOf(B.FACT_PARAM to Arg.Scalar(key), B.TO to Arg.Scalar(B.ON))), steps = chats.steps)
        start()
        routines(turned)
        assertEquals(listOf<Pair<Boolean?, Boolean>>(true to false), told.toList())
        events = emptyList()
        CalendarRuntime.poke(app); settle()
        events = listOf(running("t1"))
        CalendarRuntime.poke(app); settle()
        assertEquals(listOf<Pair<Boolean?, Boolean>>(true to false, false to true, true to true), told.toList())
        // Off while the event ends, on again: no turn either.
        routines(turned.copy(on = false))
        events = emptyList()
        routines(turned)
        assertEquals(false to false, told.last())
        // The app starts again with it on: an event that began meanwhile is a turn.
        reset()
        events = listOf(running("t1"))
        start()
        assertEquals(true to true, told.last())
    }

    /** A settings routine alone uses a calendar: the 15-minute job fetches its link, and goes with it. */
    @Test fun aSettingsRoutineOnACalendarHasTheJob() {
        val key = calendar("t2")
        val light = WhileRoutine("w1", "Quiet", listOf("auto_light"), ValueRules(listOf(ValueRule(mapOf("auto_light" to "off"), Rule(listOf(Condition.Fact(key))))), mapOf("auto_light" to "on")), on = true)
        fun put(on: Boolean) { WhileRunner.store(app).put(watch, light.copy(on = on)); WhileRunner.changed(app, watch, "test"); settle() }
        start()
        put(true)
        assertTrue("routines" in jobs)
        put(false)
        assertCostsNothing()
    }

    /** Removed, the app started again, paired again: its kept routines run without a restart or an edit. */
    @Test fun aWatchPairedAgainBringsItsRoutinesBack() {
        WhileRunner.store(app).put(watch, face)
        runBlocking { LocalDataStorage.removeDeviceAddress(app, address) }
        start()
        assertRuns(emptySet())
        runBlocking { LocalDataStorage.addDeviceAddress(app, address) }
        WhileRunner.watchKnown(app)
        settle()
        assertRuns(setOf("face clock", "setting routines", "setting routines clock"), setOf("face", "setting routines"))
        // The next connections change nothing.
        jobs.clear()
        WhileRunner.watchKnown(app)
        settle()
        assertRuns(setOf("face clock", "setting routines", "setting routines clock"), emptySet())
    }

    /** A message that waits for its watch, its last routine off, and the app started again: it goes out at the next link. */
    @Test fun aMessageThatWaitsForItsWatchOutlivesARestart() {
        mockkObject(AppSteps)
        coEvery { AppSteps.sendQueued(any(), any(), any()) } returns Unit
        val now = System.currentTimeMillis()
        memory.addMessage(WatchMessageRecord(0, "m1", "r1", "run", "s1", watch, now, WatchMessageRecord.QUEUED, "Hi", "", now + 3_600_000))
        start()
        assertRuns(setOf("routine events"))
        Events.emit(EventKind.WATCH_CONNECTION_CHANGED, Actor.app(), mapOf(RoutineEvents.CONNECTED to EventField(true)), watch = watch)
        settle()
        coVerify(exactly = 1) { AppSteps.sendQueued(any(), watch, any()) }
    }
}
