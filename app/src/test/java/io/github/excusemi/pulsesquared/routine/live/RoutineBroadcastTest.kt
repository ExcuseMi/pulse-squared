package io.github.excusemi.pulsesquared.routine.live

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.telephony.SmsManager
import io.github.excusemi.pulsesquared.di.AppEntryPoint
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.messages.AndroidSmsPort
import io.github.excusemi.pulsesquared.messages.ChannelKind
import io.github.excusemi.pulsesquared.messages.MessageChannel
import io.github.excusemi.pulsesquared.messages.MessageChannels
import io.github.excusemi.pulsesquared.messages.MessageStep
import io.github.excusemi.pulsesquared.messages.MessagesRunner
import io.github.excusemi.pulsesquared.messages.OutMessage
import io.github.excusemi.pulsesquared.messages.SendResult
import io.github.excusemi.pulsesquared.messages.SmsChannel
import io.github.excusemi.pulsesquared.messages.SmsPort
import io.github.excusemi.pulsesquared.notifications.WatchNotifications
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.engine.MemoryRoutineState
import io.github.excusemi.pulsesquared.routine.engine.Moment
import io.github.excusemi.pulsesquared.routine.engine.OccState
import io.github.excusemi.pulsesquared.routine.engine.RunEnd
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import io.github.excusemi.pulsesquared.sleepleft.SleepLeftAlarmReceiver
import io.github.excusemi.pulsesquared.sleepleft.SleepLeftRunner
import io.github.excusemi.pulsesquared.wakeup.WakeUpReceiver
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import io.github.excusemi.pulsesquared.wakeup.WakeUpService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.casio.NotificationSender
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowPowerManager

/**
 * The routines' alarm as Android runs it: one broadcast at a time for the app, so what a step waits for (an SMS's "sent"
 * answer) and the wake-up alarm come only once the receiver ended. It ends at once; the steps run on, held awake.
 */
@RunWith(RobolectricTestRunner::class)
class RoutineBroadcastTest {
    private lateinit var app: Application
    private val memory = MemoryRoutineState()
    private val hub = mockk<PluginHub>(relaxed = true)
    private val jobs = AtomicInteger()

    /** A way to send that ends when the test says so. */
    private inner class Slow : MessageChannel {
        override val id = ChannelKind.WEB.id
        override val label = "Slow"
        override val logLabel = "slow"
        override val kind = ChannelKind.WEB
        val gate = CompletableDeferred<Unit>()
        val sent = CopyOnWriteArrayList<String>()
        override suspend fun send(message: OutMessage): SendResult { sent += message.text; if (message.text == "slow") gate.await(); return SendResult.Sent }
    }
    private val slow = Slow()

    @Before fun setUp() {
        app = RuntimeEnvironment.getApplication()
        LiveRoutines.resetForTest(); RoutineHold.resetForTest(); ShadowPowerManager.clearWakeLocks()
        RoutineHold.enqueue = { jobs.incrementAndGet() }
        every { hub.ready } returns CompletableDeferred(Unit)
        val entry = mockk<AppEntryPoint>(relaxed = true)
        every { entry.pluginHub() } returns hub
        mockkStatic("io.github.excusemi.pulsesquared.di.AppEntryPointKt")
        every { any<Context>().appEntry() } returns entry
        mockkObject(RoutineWorker.Companion)
        every { RoutineWorker.schedule(any(), any()) } returns Unit
        shadowOf(app).grantPermissions(Manifest.permission.SEND_SMS)
        LiveRoutines.openState = { memory }
    }

    @After fun tearDown() {
        slow.gate.complete(Unit)
        LiveRoutines.resetForTest(); RoutineHold.resetForTest()
        LiveRoutines.openState = { io.github.excusemi.pulsesquared.routine.engine.RoutineStateDb(it) }
        RoutineStore.of(app).save(emptyList())
        MessagesRunner.install(app)
        unmockkAll()
    }

    private fun until(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) {
            assertTrue(what, System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun send(id: String, way: ChannelKind, to: String, text: String) = Routine(id, on = true, trigger = Call(B.TIME_AT, mapOf(B.TIME to Arg.Scalar(later))),
        steps = listOf(StepCall("s1", Call(B.SEND, mapOf(MessageStep.CHANNEL to Arg.Ids(listOf(way.id)), MessageStep.TO to Arg.Scalar(to), MessageStep.TEXT to Arg.Scalar(text))))))

    /** The app's own SMS sending on Android's (Robolectric has no divideMessage). */
    private fun sms(waitMs: Long) = SmsChannel("SMS", object : SmsPort by AndroidSmsPort(app, waitMs) { override fun divide(text: String) = listOf(text) })

    /** Hours away, so only the occurrence a test puts is due. */
    private val later = LocalTime.now().plusHours(3).withSecond(0).withNano(0).toString()

    /** The engine runs with [routines]; then each is due now. */
    private fun due(sms: SmsChannel?, vararg routines: Routine) {
        MessageChannels.register(MessagesRunner.OWNER) { listOfNotNull(sms, slow) }
        RoutineStore.of(app).save(routines.toList())
        LiveRoutines.install(app)
        until("planned") { routines.all { r -> memory.occurrences(r.id, setOf(OccState.PENDING)).isNotEmpty() } }
        // The providers' start plans once more: after it the clock's feed is the test's, with a moment that comes now.
        runBlocking {
            assertTrue(LiveRoutines.awaitProviders(app, 10_000))
            LiveRoutines.engine!!.replan()
            val at = System.currentTimeMillis() + 300
            val day = B.DAY_IDS[LocalDate.now().dayOfWeek.ordinal]
            LiveRoutines.publish(B.TIME_AT, listOf(Moment("due", at, attrs = mapOf(B.TIME to listOf(later), B.DAYS to listOf(day)))))
            delay(at - System.currentTimeMillis())
        }
    }

    /** One broadcast at a time: [receiver] gets it; what it returns says whether the app's next one may come. */
    private fun deliver(receiver: BroadcastReceiver, intent: Intent): () -> Boolean {
        val filter = android.content.IntentFilter(intent.action)
        app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        app.sendBroadcast(Intent(intent).setComponent(null).setPackage(app.packageName))
        shadowOf(Looper.getMainLooper()).idle()
        app.unregisterReceiver(receiver)
        return { !shadowOf(receiver).wentAsync() }
    }
    private fun alarm() = deliver(RoutineAlarmReceiver(), Intent(RoutineAlarm.ACTION))

    private fun runOf(id: String) = memory.runs(id).filter { memory.occurrence(it.occurrence)?.source == "due" }
    private fun lock() = ShadowPowerManager.getLatestWakeLock()

    @Test fun theSmsAnswerComesAfterTheReceiverEndedAndTheStepIsSent() {
        due(sms(5_000), send("r1", ChannelKind.SMS, "+32470123456", "Hi"))
        val sms = shadowOf(app.getSystemService(SmsManager::class.java))
        val over = alarm()
        until("handed to Android") { sms.lastSentTextMessageParams != null }
        assertTrue("the alarm's broadcast ended before the step", over())
        assertEquals("the step still waits", emptyList<Any>(), runOf("r1"))
        sms.lastSentTextMessageParams.sentIntent.send(Activity.RESULT_OK)
        until("recorded") { runOf("r1").isNotEmpty() }
        assertEquals(RunEnd.FIRED to "done", runOf("r1").single().let { it.end to it.steps.single().code })
    }

    @Test fun noAnswerIsNotKnownAndNeitherFailedNorBuzzedNorSentAgain() {
        due(sms(200), send("r1", ChannelKind.SMS, "+32470123456", "Hi"))
        alarm()
        until("recorded") { runOf("r1").isNotEmpty() }
        assertEquals(RunEnd.FIRED to StepResult.SENT_UNKNOWN, runOf("r1").single().let { it.end to it.steps.single().code })
        coVerify(exactly = 0) { hub.buzzWatch(any(), any(), any(), any(), any()) }
        val sms = shadowOf(app.getSystemService(SmsManager::class.java))
        sms.clearLastSentTextMessageParams()
        alarm()
        until("idle") { lock()?.isHeld != true }
        assertEquals(null, sms.lastSentTextMessageParams)
        assertEquals(1, runOf("r1").size)
    }

    /** The order is the engine's own (the first of several alerts, the rest go in silently): the second waits, no broadcast does. */
    @Test fun twoDueTogetherRunOnceInOrderWhileTheBroadcastIsOver() {
        due(null, send("r1", ChannelKind.WEB, "https://example.org/a", "slow"), send("r2", ChannelKind.WEB, "https://example.org/b", "quick"))
        val over = alarm()
        until("the first one's step runs") { slow.sent.isNotEmpty() }
        assertTrue(over())
        assertTrue("the alarm again", alarm()())
        assertTrue("held awake", lock().isHeld)
        until("a job holds the process") { jobs.get() == 1 }
        slow.gate.complete(Unit)
        until("both recorded") { runOf("r1").isNotEmpty() && runOf("r2").isNotEmpty() }
        until("let go") { !lock().isHeld }
        assertEquals(listOf("slow", "quick"), slow.sent.toList())
        assertEquals(listOf(1, 1), listOf(runOf("r1").size, runOf("r2").size))
        assertEquals("one job for one run", 1, jobs.get())
    }

    /** The wake-up alarm's broadcast is the app's next one: with a routine's step still running its service starts as without. */
    @Test fun theWakeUpAlarmDoesNotWaitForAStep() {
        due(null, send("r1", ChannelKind.WEB, "https://example.org/a", "slow"))
        val over = alarm()
        until("the step runs") { slow.sent.isNotEmpty() }
        assertTrue("its broadcast can come", over())
        while (shadowOf(app).nextStartedService != null) Unit
        WakeUpReceiver().onReceive(app, Intent(WakeUpRuntime.ACTION_FIRE).putExtra(WakeUpRuntime.EXTRA_ALARM, System.currentTimeMillis()))
        assertEquals(WakeUpService::class.java.name, shadowOf(app).nextStartedService?.component?.className)
        assertTrue("the step still runs", runOf("r1").isEmpty())
    }

    /** A watch that takes no texts now: a message's send waits until [gate]. */
    private fun pausedWatch(gate: CompletableDeferred<Unit>): AtomicInteger {
        val asked = AtomicInteger()
        val w = mockk<WatchNotifications>(relaxed = true)
        coEvery { w.send(any(), any(), any(), any(), any(), any()) } coAnswers { asked.incrementAndGet(); gate.await(); NotificationSender.Outcome.SENT }
        every { hub.connectedWatches() } returns listOf(WatchId("w1") to "00:00:00:00:00:01")
        every { hub.linkedAddressOf(any()) } returns "00:00:00:00:00:01"
        mockkObject(WatchNotifications.Companion)
        every { WatchNotifications.forWatch(any()) } returns w
        return asked
    }
    private val message = StepCall("s1", Call(B.MESSAGE, mapOf(B.TITLE to Arg.Scalar("Hi"))))

    /** Not from the alarm (an event, the timer): a message that waits for the watch holds no lock and starts no job. */
    @Test fun aMessageThatWaitsForTheWatchHoldsNothing() {
        val gate = CompletableDeferred<Unit>()
        val asked = pausedWatch(gate)
        due(null, send("r1", ChannelKind.WEB, "", "").copy(steps = listOf(message)))
        val run = CoroutineScope(Dispatchers.Default).launch { LiveRoutines.engine!!.wake() }
        until("the message waits") { asked.get() == 1 }
        Thread.sleep(RoutineHold.JOB_AFTER_MS + 300)
        assertEquals("no lock was ever taken", null, lock())
        assertEquals(0, jobs.get())
        assertEquals("it still waits", emptyList<Any>(), runOf("r1"))
        gate.complete(Unit)
        until("recorded") { runOf("r1").isNotEmpty() }
        runBlocking { run.join() }
        assertEquals(RunEnd.FIRED, runOf("r1").single().end)
    }

    /** From the alarm: its hold is let go while only the watch is waited for, and is there again for the send after it. */
    @Test fun theAlarmsHoldEndsWhileOnlyTheWatchIsWaitedFor() {
        RoutineHold.watchMs = 300
        val gate = CompletableDeferred<Unit>()
        val asked = pausedWatch(gate)
        val web = send("r1", ChannelKind.WEB, "https://example.org/a", "slow")
        due(null, web.copy(steps = listOf(message, web.steps.single().copy(id = "s2"))))
        alarm()
        until("the message waits") { asked.get() == 1 }
        until("let go") { !lock().isHeld }
        Thread.sleep(RoutineHold.JOB_AFTER_MS + 300)
        assertFalse(lock().isHeld)
        assertEquals(0, jobs.get())
        assertEquals("it still waits", emptyList<Any>(), runOf("r1"))
        gate.complete(Unit)
        until("the send runs") { slow.sent.isNotEmpty() }
        assertTrue("held for the send", lock().isHeld)
        until("with its job") { jobs.get() == 1 }
        slow.gate.complete(Unit)
        until("recorded") { runOf("r1").isNotEmpty() }
        until("let go at the end") { !lock().isHeld }
    }

    /** The connection keeps the process: a slow send is held awake, without a job. */
    @Test fun noJobWhileTheConnectionKeepsTheProcess() {
        RoutineHold.kept = { true }
        due(null, send("r1", ChannelKind.WEB, "https://example.org/a", "slow"))
        alarm()
        until("the step runs") { slow.sent.isNotEmpty() }
        Thread.sleep(RoutineHold.JOB_AFTER_MS + 300)
        assertTrue(lock().isHeld)
        assertEquals(0, jobs.get())
    }

    /** The buzz after a send only waits for the watch: not held; what follows is. */
    @Test fun aWaitForTheWatchInsideWorkIsNotHeld() = runBlocking {
        RoutineHold.during(app) {
            assertTrue(lock().isHeld)
            RoutineHold.watch(app) { assertFalse(lock().isHeld); RoutineHold.watch(app) { assertFalse(lock().isHeld) } }
            assertTrue(lock().isHeld)
        }
        assertFalse(lock().isHeld)
    }

    /** With no routine on, a change of the clock leaves nothing held and asks for no job. */
    @Test fun withNoRoutineNothingIsHeld() {
        LiveRoutines.install(app)
        assertTrue(deliver(RoutineAlarmReceiver(), Intent(Intent.ACTION_TIME_CHANGED))())
        assertTrue(deliver(SleepLeftAlarmReceiver(), Intent(SleepLeftRunner.ACTION))())
        until("let go") { lock()?.isHeld != true }
        Thread.sleep(RoutineHold.JOB_AFTER_MS + 200)
        assertEquals(0, jobs.get())
        assertFalse(lock().isHeld)
    }
}
